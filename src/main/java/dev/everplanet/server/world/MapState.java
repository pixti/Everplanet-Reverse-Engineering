package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Numbers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * One map's world state built from game data (Python reference world_state.MapState): NPCs, rolled monsters, portals,
 * reactors and breakables with their instance ids, plus the position rules of the map.
 *
 * <p>Object slots: NPCs, then one slot per SPAWNED monster, then portals, then reactors, then breakables. The monster
 * slot count is the number of spawn points on a single-spawn map (CONFIRMED 5 maps); on a multi-spawn map it is the
 * real server's roll - the captured snapshot's count when there is one, else this server's roll (UNKNOWN for maps
 * without a capture).
 */
public final class MapState {

    /** the captured snapshot's roll of one monster: instance, id, level, position, rank. */
    public record CapturedMonster(long inst, long monster, int level, int x4, int y4, int rank) {
    }

    /** arrival rule of the captures (9/9 portal moves): 2 units from a portal towards the map interior, 45-degree snap. */
    public static final double ARRIVAL_OFFSET = 2.0;
    /** same-character NPC versions closer than this: only the first is sent (SUSPECTED rule, map 2049 only). */
    private static final double NPC_STACK_DIST = 1.5;

    private final long mapId;
    private final String key;
    private final String name;
    private final String rebirthKey;
    private final String mapBuffId;
    private final MapFile file;
    private final boolean singleSpawn;
    private final int monsterSlots;
    private final String monsterSlotsSource;
    private final Map<Long, Spawns.Npc> npcs = new LinkedHashMap<>();
    private final List<Spawns.Npc> eventNpcs = new ArrayList<>();
    private final Map<Long, Long> npcHidden = new LinkedHashMap<>();
    private final Map<Long, Spawns.Monster> monsters = new LinkedHashMap<>();
    private final Map<Long, Spawns.Portal> portals = new LinkedHashMap<>();
    private final Map<Long, Spawns.Reactor> reactors = new LinkedHashMap<>();
    private final List<double[]> portalPos = new ArrayList<>();
    private final double[] centroid;
    private List<Spawns.Breakable> breakables;

    MapState(long mapId, JsonNode row, WorldData data, Integer capturedSlots, List<CapturedMonster> captured, RandomGenerator rng,
             SpawnRule rule) {
        this.mapId = mapId;
        this.key = row.path("key").asText(null);
        JsonNode ra = row.path("raw_attrs");
        this.name = ra.path("name").asText(null);
        this.rebirthKey = ra.hasNonNull("rebirthMapId") ? ra.get("rebirthMapId").asText() : null;
        this.mapBuffId = ra.hasNonNull("mapBuffId") ? ra.get("mapBuffId").asText() : null;
        this.file = data.catalog().file(row.path("sources").path("K_map_file").asText(null));
        JsonNode o = row.path("objects");
        for (JsonNode n : o.path("npcs")) {
            JsonNode a = n.path("other_attrs");
            double[] p = Numbers.floats(n.path("pos").asText(null));
            if (p.length < 2) {
                continue;
            }
            Spawns.Npc st = new Spawns.Npc(MapIds.objectInstance(mapId, n.path("index").asInt()), n.path("npc_id").asLong(), p,
                    Spawns.orient(Numbers.floats(a.path("orient").asText(null))), a.path("idleMoveType").asText(null),
                    a.path("idlePathId").asText(null));
            npcs.put(st.inst(), st);
        }
        // fun event NPCs (FunEventTableLocal Spawner, WORK.md 4.106): instances in a band of their own (slot 0xE00 + i)
        int ev = 0;
        for (FunEventData.Spawn fe : data.funEvents().spawnsOn(mapId, false)) {
            Spawns.Npc st = new Spawns.Npc(MapIds.objectInstance(mapId, EVENT_NPC_SLOT + ev++), fe.id(), fe.pos(), null, null, null);
            npcs.put(st.inst(), st);
            eventNpcs.add(st);
        }
        List<Spawns.Npc> list = new ArrayList<>(npcs.values());
        for (int i = 0; i < list.size(); i++) {
            Spawns.Npc a = list.get(i);
            if (npcHidden.containsKey(a.inst())) {
                continue;
            }
            String an = data.npcName(a.npcId());
            for (Spawns.Npc b : list.subList(i + 1, list.size())) {
                if (!npcHidden.containsKey(b.inst()) && an != null && an.equals(data.npcName(b.npcId()))
                        && Math.hypot(a.pos()[0] - b.pos()[0], a.pos()[1] - b.pos()[1]) < NPC_STACK_DIST) {
                    npcHidden.put(b.inst(), a.inst());
                }
            }
        }
        List<JsonNode> pts = Json.list(o.path("monster_points"));
        boolean single = true;
        for (JsonNode p : pts) {
            for (Iterator<String> it = p.path("raw_attrs").fieldNames(); it.hasNext(); ) {
                String k = it.next();
                if (k.startsWith("spawnNumber") && k.endsWith("Pb") && !k.equals("spawnNumber1Pb")) {
                    single = false;
                }
            }
        }
        this.singleSpawn = single;
        int nbase = Json.size(o.path("npcs"));
        if (captured != null) {
            for (CapturedMonster c : captured) {
                int slot = (int) (c.inst() & 0xfff) - nbase;
                JsonNode pt = single && slot >= 0 && slot < pts.size() ? pts.get(slot) : nearestPoint(pts, c.monster(), c.x4(), c.y4());
                monsters.put(c.inst(), new Spawns.Monster(c.inst(), c.monster(), c.level(), c.x4(), c.y4(), pt, c.rank(), "capture",
                        data.combat().monsterMaxHp(c.monster(), c.level(), c.rank())));
            }
            if (single) {
                // T1: one live monster per point on a single-spawn map; a slot absent from the snapshot (it was dead) is rolled
                for (int i = 0; i < pts.size(); i++) {
                    long inst = MapIds.objectInstance(mapId, nbase + i);
                    if (!monsters.containsKey(inst)) {
                        JsonNode p = pts.get(i);
                        double[] pp = Numbers.floats(p.path("pos").asText(null));
                        List<SpawnRoller.Roll> rolls = SpawnRoller.rollPoint(p, rng, SpawnRule.ROLL, data.combat());
                        if (!rolls.isEmpty()) {
                            SpawnRoller.Roll r = rolls.get(0);
                            int rank = SpawnRoller.rank(p, r.monster(), data.combat(), data.spawnRanks(), rng);
                            monsters.put(inst, new Spawns.Monster(inst, r.monster(), r.level(), pp[0] * 4, pp[1] * 4, p, rank,
                                    "world (slot absent from the snapshot)", data.combat().monsterMaxHp(r.monster(), r.level(), rank)));
                        }
                    }
                }
            }
        } else {
            int slot = nbase;
            for (JsonNode p : pts) {
                double[] pp = Numbers.floats(p.path("pos").asText(null));
                for (SpawnRoller.Roll r : SpawnRoller.rollPoint(p, rng, rule, data.combat())) {
                    int rank = SpawnRoller.rank(p, r.monster(), data.combat(), data.spawnRanks(), rng);
                    long inst = MapIds.objectInstance(mapId, slot);
                    monsters.put(inst, new Spawns.Monster(inst, r.monster(), r.level(), pp[0] * 4, pp[1] * 4, p, rank, "world",
                            data.combat().monsterMaxHp(r.monster(), r.level(), rank)));
                    slot++;
                }
            }
        }
        if (single) {
            monsterSlots = pts.size();
            monsterSlotsSource = "spawn points (single-spawn map)";
        } else if (capturedSlots != null) {
            monsterSlots = capturedSlots;
            monsterSlotsSource = "captured snapshot monster count";
        } else {
            monsterSlots = monsters.size();
            monsterSlotsSource = "world roll, rule " + rule;
        }
        int base = nbase + monsterSlots;
        for (JsonNode x : o.path("portals")) {
            double[] p = Numbers.floats(x.path("pos").asText(null));
            if (p.length < 3) {
                continue;
            }
            Spawns.Portal st = Spawns.Portal.of(MapIds.objectInstance(mapId, base + x.path("index").asInt()), x.path("index").asInt(), p,
                    attrs(x.path("raw_attrs")));
            portals.put(st.inst(), st);
        }
        base += Json.size(o.path("portals"));
        int rank = 0;
        for (JsonNode x : o.path("reactors")) {
            double[] p = Numbers.floats(x.path("pos").asText(null));
            if (p.length < 3) {
                continue;
            }
            long rid = x.path("reactor_id").asLong();
            int ordinal = 0;
            if (data.reactorStationary(rid)) {
                ordinal = ++rank;
            }
            Map<String, String> a = attrs(x.path("raw_attrs"));
            String sc = a.get("scale");
            Spawns.Reactor st = new Spawns.Reactor(MapIds.objectInstance(mapId, base + x.path("index").asInt()), x.path("index").asInt(),
                    rid, p, Spawns.orient(Numbers.floats(a.get("orient"))), sc == null || sc.isEmpty() ? 1f : (float) Double.parseDouble(sc),
                    ordinal, a);
            reactors.put(st.inst(), st);
        }
        for (JsonNode x : o.path("portals")) {
            if (x.hasNonNull("pos")) {
                portalPos.add(Numbers.floats(x.get("pos").asText()));
            }
        }
        double sx = 0;
        double sy = 0;
        int n = 0;
        for (String k : List.of("npcs", "monster_points", "portals", "reactors")) {
            for (JsonNode x : o.path(k)) {
                if (x.hasNonNull("pos")) {
                    double[] q = Numbers.floats(x.get("pos").asText());
                    sx += q[0];
                    sy += q[1];
                    n++;
                }
            }
        }
        this.centroid = n > 0 ? new double[] {sx / n, sy / n} : null;
    }

    static Map<String, String> attrs(JsonNode a) {
        Map<String, String> m = new LinkedHashMap<>();
        a.fields().forEachRemaining(e -> m.put(e.getKey(), e.getValue().asText()));
        return m;
    }

    /** spawn point of a captured monster on a multi-spawn map: the nearest point listing it (LIKELY). */
    private static JsonNode nearestPoint(List<JsonNode> pts, long mid, int x4, int y4) {
        JsonNode best = null;
        double bd = 0;
        for (JsonNode p : pts) {
            boolean lists = false;
            for (JsonNode c : p.path("candidates")) {
                lists |= c.path("monster_id").asLong() == mid;
            }
            if (!lists) {
                continue;
            }
            double[] pp = Numbers.floats(p.path("pos").asText(null));
            double d = Math.pow(pp[0] * 4 - x4, 2) + Math.pow(pp[1] * 4 - y4, 2);
            if (best == null || d < bd) {
                best = p;
                bd = d;
            }
        }
        return best;
    }

    // ---- position rules ------------------------------------------------------------------------------------------------

    /** the capture arrival rule (9/9 portal moves): 2 units from a point toward the map interior, 45-degree snap. */
    public double[] near(double[] pos) {
        double x = pos[0];
        double y = pos[1];
        double cx = centroid != null ? centroid[0] : x;
        double cy = centroid != null ? centroid[1] : y;
        double a = Math.rint(Math.atan2(cy - y, cx - x) / (Math.PI / 4)) * (Math.PI / 4);
        return new double[] {x + ARRIVAL_OFFSET * Math.cos(a), y + ARRIVAL_OFFSET * Math.sin(a), pos[2]};
    }

    /** a position with how it was found, or null with the reason. */
    public record Placement(double[] pos, String how) {
    }

    /** entry position without a captured / rule arrival: near() of the first portal (real server rule UNKNOWN). */
    public Placement entryPos() {
        if (portalPos.isEmpty()) {
            return new Placement(null, "map " + mapId + " has no portal in its map file");
        }
        return new Placement(near(portalPos.get(0)), "rule(first portal of the map file)");
    }

    /** the map file '#start' dummy (T1 town revive arrived exactly there, CONFIRMED 1/1). */
    public Placement startPos() {
        double[] p = file == null ? null : file.dummy("#start");
        return p != null ? new Placement(p, "map file #start dummy")
                : new Placement(null, "map " + mapId + ": no #start dummy in its map file");
    }

    public double[] dummyPos(String dummy) {
        if ("#start".equals(dummy)) {
            return startPos().pos();
        }
        return file == null ? null : file.dummy(dummy);
    }

    public Spawns.Portal hubPortal(String kind) {
        return portals.values().stream().filter(p -> kind.equals(p.portalType())).findFirst().orElse(null);
    }

    public synchronized List<Spawns.Breakable> breakables() {
        if (breakables == null) {
            List<Spawns.Breakable> out = new ArrayList<>();
            if (file != null) {
                long first;
                if (!reactors.isEmpty()) {
                    first = Collections.max(reactors.keySet()) + 1;
                } else {
                    first = MapIds.objectInstance(mapId, npcs.size() + monsterSlots + portals.size());
                }
                for (MapFile.Breakable b : file.breakables()) {
                    out.add(new Spawns.Breakable(first + b.index(), b.index(), b.breakableId(), b.pos(), b.regenMs(), b.orient(), b.scale()));
                }
            }
            breakables = List.copyOf(out);
        }
        return breakables;
    }

    public List<MapFile.Region> regions() {
        return file == null ? List.of() : file.regions();
    }

    // ---- accessors ----------------------------------------------------------------------------------------------------

    public long mapId() {
        return mapId;
    }

    public String key() {
        return key;
    }

    public String name() {
        return name;
    }

    public String rebirthKey() {
        return rebirthKey;
    }

    public String mapBuffId() {
        return mapBuffId;
    }

    public boolean hasFile() {
        return file != null;
    }

    /** first object slot of the fun event NPCs (map objects use the low slots). */
    static final int EVENT_NPC_SLOT = 0xE00;

    /** the fun event NPCs of this map (also in {@link #npcs()}). */
    public List<Spawns.Npc> eventNpcs() {
        return Collections.unmodifiableList(eventNpcs);
    }

    public Map<Long, Spawns.Npc> npcs() {
        return Collections.unmodifiableMap(npcs);
    }

    /** NPCs sent to the client (stacked duplicates hidden). */
    public List<Spawns.Npc> visibleNpcs() {
        return npcs.values().stream().filter(n -> !npcHidden.containsKey(n.inst())).toList();
    }

    public Map<Long, Spawns.Monster> monsters() {
        return Collections.unmodifiableMap(monsters);
    }

    public Map<Long, Spawns.Portal> portals() {
        return Collections.unmodifiableMap(portals);
    }

    public Map<Long, Spawns.Reactor> reactors() {
        return Collections.unmodifiableMap(reactors);
    }

    public int monsterSlots() {
        return monsterSlots;
    }

    public String monsterSlotsSource() {
        return monsterSlotsSource;
    }

    public double[] centroid() {
        return centroid == null ? null : centroid.clone();
    }
}
