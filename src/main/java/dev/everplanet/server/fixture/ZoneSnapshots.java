package dev.everplanet.server.fixture;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataException;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.WorldMessages;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Map-entry snapshots of the T1 real-server captures (fixtures/T1-*-zones.json, Python reference profile_t1 zones):
 * the appear packets the server sent after each PuChaMoveZoneAck, and the captured portal moves.
 *
 * <p>Base file T1-1 wins; T1-2, T1-4, T1-3 only add maps / portals the earlier files do not have (reference order).
 * What the snapshot still decides on the generated path: the monster roll of each map (ids, levels, positions, ranks =
 * the real server's random choices) and so the slot numbers of portals / reactors after the monsters.
 */
public final class ZoneSnapshots {

    private static final List<String> FILES = List.of("T1-1-zones.json", "T1-2-zones.json", "T1-4-zones.json", "T1-3-zones.json");

    /** one captured appear packet ({@code tableId} = NPC / monster / reactor table id of its kind, or null). */
    public record Entity(String kind, long inst, Long tableId, String cls, byte[] body, double[] pos) {
    }

    /** the packets of one map entry: appears, then the packets after them. */
    public record Snapshot(long mapId, List<Entity> entities, List<Entity> after, String fixture) {
    }

    /** a captured portal move: request instance, source / destination map, the server's PdChaMoveZone. */
    public record Portal(long inst, long fromMap, long toMap, byte[] moveZone, String fixture) {
    }

    private final Map<Long, Snapshot> zones;
    private final Map<Long, Portal> portals;

    private ZoneSnapshots(Map<Long, Snapshot> zones, Map<Long, Portal> portals) {
        this.zones = Collections.unmodifiableMap(zones);
        this.portals = Collections.unmodifiableMap(portals);
    }

    public static ZoneSnapshots load(DataRoot root) {
        Map<Long, Snapshot> zones = new LinkedHashMap<>();
        Map<Long, Portal> portals = new LinkedHashMap<>();
        HexFormat hex = HexFormat.of();
        for (String name : FILES) {
            Path f = root.resolve(DataRoot.FIXTURES + name);
            if (!Files.isRegularFile(f)) {
                if (name.equals(FILES.get(0))) {
                    throw new DataException("zone snapshots not found: " + f);
                }
                continue;
            }
            JsonNode d = Json.read(f);
            d.path("zones").fields().forEachRemaining(e -> {
                long m = Long.parseLong(e.getKey());
                if (!zones.containsKey(m)) {
                    zones.put(m, new Snapshot(m, entities(e.getValue().path("entities"), hex), entities(e.getValue().path("after_entities"), hex), name));
                }
            });
            for (JsonNode p : d.path("portals")) {
                long inst = p.path("inst").asLong();
                if (!portals.containsKey(inst)) {
                    portals.put(inst, new Portal(inst, p.path("from_map").asLong(), p.path("to_map").asLong(),
                            hex.parseHex(p.path("move_zone_hex").asText()), name));
                }
            }
        }
        return new ZoneSnapshots(zones, portals);
    }

    private static List<Entity> entities(JsonNode list, HexFormat hex) {
        List<Entity> out = new ArrayList<>();
        for (JsonNode x : list) {
            double[] pos = null;
            if (x.path("pos").isArray()) {
                pos = new double[x.path("pos").size()];
                for (int i = 0; i < pos.length; i++) {
                    pos[i] = x.path("pos").get(i).asDouble();
                }
            }
            out.add(new Entity(x.path("kind").asText(null), x.path("inst").asLong(), x.hasNonNull("table_id") ? x.get("table_id").asLong() : null,
                    x.path("cls").asText(), hex.parseHex(x.path("hex").asText()), pos));
        }
        return List.copyOf(out);
    }

    public Snapshot zone(long mapId) {
        return zones.get(mapId);
    }

    public boolean has(long mapId) {
        return zones.containsKey(mapId);
    }

    public Map<Long, Snapshot> zones() {
        return zones;
    }

    public Map<Long, Portal> portals() {
        return portals;
    }

    /** {map: captured spawned-monster count} - the real server's roll fixes the slots after the monsters. */
    public Map<Long, Integer> monsterSlots() {
        Map<Long, Integer> out = new LinkedHashMap<>();
        zones.forEach((m, z) -> out.put(m, (int) z.entities().stream().filter(e -> "monster".equals(e.kind())).count()));
        return out;
    }

    /** {map: the snapshot's monster roll}. */
    public Map<Long, List<MapState.CapturedMonster>> capturedMonsters() {
        Map<Long, List<MapState.CapturedMonster>> out = new LinkedHashMap<>();
        zones.forEach((m, z) -> {
            List<MapState.CapturedMonster> l = new ArrayList<>();
            for (Entity e : z.entities()) {
                if ("monster".equals(e.kind())) {
                    WorldMessages.MonsterAppear a = WorldMessages.parseMonsterAppear(e.body());
                    l.add(new MapState.CapturedMonster(a.inst(), a.monster(), a.level(), a.x(), a.y(), a.rank()));
                }
            }
            out.put(m, List.copyOf(l));
        });
        return out;
    }
}
