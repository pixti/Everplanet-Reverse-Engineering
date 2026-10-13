package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.fixture.ZoneSnapshots;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which maps can be entered and where a player lands (Python reference profile_t1: enterable, arrival_pos,
 * build_move_zone, portal_dest).
 *
 * <pre>
 * arrival of a portal move A -> B : the captured position if that move was captured, else 2 units from B's portal that
 *                                   leads back to A, towards the map centroid, 45-degree snap (5/9 captures exact, rest
 *                                   45 degrees off - the exact direction is not derivable from static data)
 * map without such a portal       : near() of B's first portal (real server rule UNKNOWN)
 * </pre>
 */
public final class Navigation {

    /** a PdChaMoveZone and how its position was chosen. */
    public record Move(byte[] moveZone, String how) {
    }

    private final World world;
    private final ZoneSnapshots snapshots;
    private final boolean uncapturedMaps;
    private final Map<Long, List<double[]>> staticPortals = new HashMap<>();      // map -> [x, y, z, target]
    private final Map<Long, double[]> arrivals = new HashMap<>();                 // from << 32 | to -> pos
    private final Map<Long, Long[]> portalTable = new HashMap<>();                // inst -> {map, target}
    private final Map<Long, Long> portalLinks = new HashMap<>();
    /** position of the reference's move-zone template = the first captured portal move (T1-1 257 -> 258 arrival). */
    private final double[] templatePos;

    public Navigation(DataRoot root, World world, ZoneSnapshots snapshots, boolean uncapturedMaps) {
        this.world = world;
        this.snapshots = snapshots;
        this.uncapturedMaps = uncapturedMaps;
        world.data().catalog().rows().forEach((m, r) -> {
            if (MapIds.isDungeon(m)) {
                return;
            }
            List<double[]> ps = new ArrayList<>();
            for (JsonNode x : r.path("objects").path("portals")) {
                if (x.hasNonNull("pos")) {
                    double[] p = Numbers.floats(x.get("pos").asText());
                    ps.add(new double[] {p[0], p[1], p[2], x.hasNonNull("target_map_numeric") ? x.get("target_map_numeric").asDouble() : Double.NaN});
                }
            }
            staticPortals.put(m, ps);
        });
        snapshots.zones().forEach((m, z) -> {
            for (ZoneSnapshots.Entity e : z.entities()) {
                if (!"portal".equals(e.kind()) || e.pos() == null) {
                    continue;
                }
                for (double[] sp : staticPortals.getOrDefault(m, List.of())) {
                    if (Math.abs(sp[0] - e.pos()[0]) < 0.01 && Math.abs(sp[1] - e.pos()[1]) < 0.01 && !Double.isNaN(sp[3]) && sp[3] != 0) {
                        portalTable.put(e.inst(), new Long[] {m, (long) sp[3]});
                        break;
                    }
                }
            }
        });
        double[] first = null;
        for (ZoneSnapshots.Portal p : snapshots.portals().values()) {
            PacketReader r = new PacketReader(p.moveZone(), 36);
            double[] pos = {r.f32(), r.f32(), r.f32()};
            arrivals.putIfAbsent(p.fromMap() << 32 | p.toMap(), pos);
            if (first == null) {
                first = pos;
            }
        }
        this.templatePos = first;
        Path links = root.resolve(DataRoot.CATALOG + "map-portal-links.json");
        if (Files.isRegularFile(links)) {
            for (JsonNode l : Json.read(links).path("links")) {
                String inst = l.path("predicted_t1_instance").asText(null);
                if (inst != null && l.hasNonNull("target_map_id")) {
                    try {
                        portalLinks.put(Long.parseLong(inst.replace("0x", ""), 16), l.get("target_map_id").asLong());
                    } catch (NumberFormatException ignored) {
                        // a malformed id is skipped like the reference (ValueError)
                    }
                }
            }
        }
    }

    public World world() {
        return world;
    }

    public boolean hasSnapshot(long mapId) {
        return snapshots.has(mapId);
    }

    /** a PdChaMoveZone to this map may be sent: captured snapshot, or (uncaptured maps on) any map with a map file. */
    public boolean enterable(Long mapId) {
        if (mapId == null) {
            return false;
        }
        if (snapshots.has(mapId)) {
            return true;
        }
        MapState ms = uncapturedMaps ? world.map(mapId) : null;
        return ms != null && ms.hasFile();
    }

    /** where a portal move src -> dst lands: captured value, else the back-portal rule; null with the reason. */
    public MapState.Placement arrivalPos(long src, long dst) {
        double[] cap = arrivals.get(src << 32 | dst);
        if (cap != null) {
            return new MapState.Placement(cap.clone(), "captured");
        }
        double[] back = null;
        for (double[] p : staticPortals.getOrDefault(dst, List.of())) {
            if (p[3] == src) {
                back = p;
                break;
            }
        }
        if (back == null) {
            return new MapState.Placement(null, "no portal back to " + src + " in map " + dst);
        }
        MapState ms = world.map(dst);
        double[] c = ms != null ? ms.centroid() : null;
        double cx = c != null ? c[0] : back[0];
        double cy = c != null ? c[1] : back[1];
        double a = Math.rint(Math.atan2(cy - back[1], cx - back[0]) / (Math.PI / 4)) * (Math.PI / 4);
        return new MapState.Placement(new double[] {back[0] + MapState.ARRIVAL_OFFSET * Math.cos(a),
                back[1] + MapState.ARRIVAL_OFFSET * Math.sin(a), back[2]}, "rule(back-portal)");
    }

    public boolean hasCapturedArrival(long src, long dst) {
        return arrivals.containsKey(src << 32 | dst);
    }

    /**
     * PdChaMoveZone for dest (byte-identical to all 23 T1 captures given their field2 / player / position): position =
     * {@code pos}, else the arrival from {@code src}, else the map entry rule. entry = 62 B game-server entry form, else
     * the 73 B portal form. field2 = the zone creation tick.
     */
    public Move buildMoveZone(long dest, Long src, boolean entry, double[] pos, long playerId, long field2) {
        if (templatePos == null || !enterable(dest)) {
            return new Move(null, "no snapshot / template");
        }
        String how = "given position";
        if (pos == null) {
            pos = templatePos.clone();
            how = "template position";
            if (src != null) {
                MapState.Placement p = arrivalPos(src, dest);
                if (p.pos() != null) {
                    pos = p.pos();
                    how = p.how();
                } else if (!snapshots.has(dest)) {
                    MapState.Placement e = world.map(dest).entryPos();
                    if (e.pos() != null) {
                        pos = e.pos();
                        how = e.how();
                    }
                }
            } else if (!snapshots.has(dest)) {
                MapState.Placement e = world.map(dest).entryPos();
                if (e.pos() != null) {
                    pos = e.pos();
                    how = e.how();
                }
            }
        }
        return new Move(WorldMessages.moveZone(dest, playerId, pos, field2, entry ? WorldMessages.MZ_TAIL_ENTRY : WorldMessages.MZ_TAIL_PORTAL), how);
    }


    /** destination of a portal: the world state (map file targetMapId), else the snapshot table, else the link catalog. */
    public Long portalDest(long inst) {
        Spawns.Portal p = world.portal(inst);
        if (p != null) {
            return p.targetMap() == null ? null : p.targetMap().longValue();
        }
        Long[] t = portalTable.get(inst);
        return t != null ? t[1] : portalLinks.get(inst);
    }

    public Long portalSrc(long inst) {
        Long[] t = portalTable.get(inst);
        return t != null ? t[0] : (inst != 0 ? (inst >> 12) & 0xfff : null);
    }

    /** the captured PdChaMoveZone answer of a portal instance, or null (logging: does the generated answer equal it). */
    public byte[] capturedMove(long inst, long playerId) {
        ZoneSnapshots.Portal p = snapshots.portals().get(inst);
        if (p == null) {
            return null;
        }
        byte[] b = p.moveZone().clone();
        byte[] id = new PacketWriter(4).u32(playerId).toBytes();
        System.arraycopy(id, 0, b, 28, 4);
        return b;
    }
}
