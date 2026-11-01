package dev.everplanet.server.world;

import dev.everplanet.server.fixture.ZoneSnapshots;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.monster.MonsterCatalog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the server pushes after PuChaMoveZoneAck (Python reference profile_t1.entry_batch_src with every appear kind
 * generated, the default of the reference and of the run script).
 *
 * <ul>
 *   <li>map with a captured snapshot: the snapshot's packets in capture order, each NPC / portal / reactor / monster
 *       serialized from the world state (byte-identical to the captures except the reactor clock), then world monsters the
 *       snapshot lacked, then the snapshot's trailing packets. Kept as captured: NPCs not in the map file (server-side
 *       spawn, source UNKNOWN) and path NPCs (patrol state 3 fields UNKNOWN).</li>
 *   <li>map without a snapshot (uncaptured maps on): NPCs, portals, reactors, monsters, breakables of the world state.</li>
 * </ul>
 */
public final class MapEntry {

    /** captured monster appears this short lack the position / state tail; the client renders them grey (not spawned). */
    public static final int MIN_MONSTER_APPEAR = 90;

    /** one packet to send: class, body, where it came from (log). */
    public record Packet(String cls, byte[] body, String source) {
    }

    private final World world;
    private final ZoneSnapshots snapshots;
    private final MonsterCatalog monsters;
    private final boolean uncapturedMaps;
    private java.util.function.Supplier<java.util.Collection<Long>> hiddenNpcs = List::of;

    public MapEntry(World world, ZoneSnapshots snapshots, MonsterCatalog monsters, boolean uncapturedMaps) {
        this.world = world;
        this.snapshots = snapshots;
        this.monsters = monsters;
        this.uncapturedMaps = uncapturedMaps;
    }

    /** NPC ids the client's country hides (ContentDb kr hiddenNpc): never placed (T3 #13). */
    public void hideNpcs(java.util.function.Supplier<java.util.Collection<Long>> ids) {
        hiddenNpcs = ids;
    }

    /** the entry packets of a map without the country-hidden NPCs; {@code clock} = server tick written into reactor appears. */
    public List<Packet> packets(long mapId, long clock) {
        List<Packet> out = allPackets(mapId, clock);
        java.util.Collection<Long> hidden = hiddenNpcs.get();
        out.removeIf(p -> p.cls().equals("PdNpcAppear") && p.body().length >= 12 && hidden.contains(new dev.everplanet.server.protocol.PacketReader(p.body(), 8).u32()));
        return out;
    }

    private List<Packet> allPackets(long mapId, long clock) {
        ZoneSnapshots.Snapshot z = snapshots.zone(mapId);
        MapState ms = world.map(mapId);
        List<Packet> out = new ArrayList<>();
        if (z == null) {
            if (!uncapturedMaps || ms == null) {
                return out;
            }
            for (Spawns.Npc n : ms.visibleNpcs()) {
                out.add(new Packet("PdNpcAppear", n.appear(), "world(npc " + n.npcId() + ") [no snapshot]"));
            }
            for (Spawns.Portal p : ms.portals().values()) {
                out.add(new Packet("PdPortalAppear", p.appear(), "world(portal " + p.index() + " -> " + p.targetRaw() + ") [no snapshot]"));
            }
            for (Spawns.Reactor r : ms.reactors().values()) {
                if (!r.clearReward()) {        // the clear chests come at the clear (Dungeons.clear)
                    out.add(new Packet("PdReactorAppear", r.appear(clock), "world(reactor " + r.index() + " " + r.reactorId() + ") [no snapshot]"));
                }
            }
            for (Spawns.Monster m : ms.monsters().values()) {
                out.add(new Packet("PcMonsterAppear", m.appear(), String.format("world(monster %d L%d HP %s %s) [no snapshot]",
                        m.monsterId, m.level, m.maxHp(), m.source)));
            }
            for (Spawns.Breakable b : ms.breakables()) {
                out.add(new Packet("PdBreakableAppear", b.appear(), "world(breakable " + b.index() + " " + b.breakableId() + ") [no snapshot]"));
            }
            return out;
        }
        String cap = "capture(" + z.fixture() + ")";
        Set<Long> snap = new HashSet<>();
        z.entities().forEach(e -> snap.add(e.inst()));
        List<ZoneSnapshots.Entity> all = new ArrayList<>(z.entities());
        List<Spawns.Monster> extra = new ArrayList<>();
        if (ms != null) {
            ms.monsters().forEach((i, m) -> {
                if (!snap.contains(i)) {
                    extra.add(m);
                }
            });
        }
        for (ZoneSnapshots.Entity x : all) {
            out.add(entity(x, ms, cap, clock));
        }
        out.removeIf(p -> p == null);
        if (ms != null) {
            // fun event NPCs the capture did not have (WORK.md 4.106): an NPC id already captured on this map is not doubled
            Set<Long> shown = new HashSet<>();
            for (Packet p : out) {
                if (p.cls().equals("PdNpcAppear") && p.body().length >= 12) {
                    shown.add(new dev.everplanet.server.protocol.PacketReader(p.body(), 8).u32());
                }
            }
            for (Spawns.Npc n : ms.eventNpcs()) {
                if (!snap.contains(n.inst()) && !shown.contains(n.npcId())) {
                    out.add(new Packet("PdNpcAppear", n.appear(), "fun event(npc " + n.npcId() + ")"));
                }
            }
        }
        for (Spawns.Monster m : extra) {
            out.add(new Packet("PcMonsterAppear", m.appear(), String.format("world(monster %d L%d HP %s, %s)", m.monsterId, m.level, m.maxHp(), m.source)));
        }
        for (ZoneSnapshots.Entity x : z.after()) {
            out.add(new Packet(x.cls(), x.body(), cap));
        }
        return out;
    }

    private Packet entity(ZoneSnapshots.Entity x, MapState ms, String cap, long clock) {
        String kind = x.kind() == null ? "" : x.kind();
        switch (kind) {
            case "monster" -> {
                Spawns.Monster m = ms == null ? null : ms.monsters().get(x.inst());
                if (m != null) {
                    return new Packet(x.cls(), m.appear(), String.format("world(monster %d L%d HP %s, captured roll%s)", m.monsterId, m.level,
                            m.maxHp(), x.body().length < MIN_MONSTER_APPEAR ? "; captured 73 B form" : ""));
                }
                return x.body().length < MIN_MONSTER_APPEAR ? null : new Packet(x.cls(), x.body(), cap);
            }
            case "reactor" -> {
                Spawns.Reactor r = ms == null ? null : ms.reactors().get(x.inst());
                return r == null ? new Packet(x.cls(), x.body(), cap + "; reactor not in the map file slots")
                        : new Packet(x.cls(), r.appear(clock), "world(reactor " + r.index() + " " + r.reactorId() + ", clock now)");
            }
            case "portal" -> {
                Spawns.Portal p = ms == null ? null : ms.portals().get(x.inst());
                return p == null ? new Packet(x.cls(), x.body(), cap + "; portal not in the map file slots")
                        : new Packet(x.cls(), p.appear(), "world(portal " + p.index() + " -> " + p.targetRaw() + ")");
            }
            case "npc" -> {
                Spawns.Npc n = ms == null ? null : ms.npcs().get(x.inst());
                if (n == null) {
                    return new Packet(x.cls(), x.body(), cap + "; NPC not in the map file");
                }
                if (n.walks()) {
                    return new Packet(x.cls(), n.appear(), "world(path npc " + n.npcId() + " " + n.pathId() + ", T1 state 3 form)");
                }
                return new Packet(x.cls(), n.appear(), "world(npc " + n.npcId() + ")");
            }
            default -> {
                return new Packet(x.cls(), x.body(), cap);
            }
        }
    }

    /** live monsters of a map (world state, any enterable map): full HP, spawn point home, speeds. */
    public Map<Long, LiveMonster> zoneMonsters(long mapId) {
        Map<Long, LiveMonster> out = new LinkedHashMap<>();
        MapState ms = world.map(mapId);
        if (ms == null || !(snapshots.has(mapId) || uncapturedMaps)) {
            return out;
        }
        ms.monsters().forEach((i, m) -> {
            Integer max = m.maxHp();
            out.put(i, new LiveMonster(i, m.monsterId, m.level, m, max == null ? 0 : max, m.regenMs, new double[] {m.x4, m.y4},
                    m.home, m.idleType, monsters.walk(m.monsterId), monsters.run(m.monsterId), monsters.aggressive(m.monsterId), false));
        });
        return out;
    }

    /** reactors of a map (world state). */
    public Map<Long, Spawns.Reactor> zoneReactors(long mapId) {
        MapState ms = world.map(mapId);
        if (ms == null || !(snapshots.has(mapId) || uncapturedMaps)) {
            return new LinkedHashMap<>();
        }
        Map<Long, Spawns.Reactor> out = new LinkedHashMap<>(ms.reactors());
        if (!snapshots.has(mapId)) {
            out.values().removeIf(Spawns.Reactor::clearReward);
        }
        return out;
    }
}
