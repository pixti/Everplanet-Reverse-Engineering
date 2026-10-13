package dev.everplanet.server.world;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * Game data -> per-map state, created on first use (Python reference world_state.World). Maps live as long as the
 * server; an instance dungeon is rebuilt on every entry ({@link #newDungeon}).
 */
public final class World {

    /** result of a town revive lookup. */
    public record Destination(Long mapId, double[] pos, String how) {
    }

    private final WorldData data;
    private final RandomGenerator rng;
    private final SpawnRule spawnRule;
    private final Map<Long, Integer> capturedSlots;
    private final Map<Long, List<MapState.CapturedMonster>> capturedMonsters;
    private final Map<Long, MapState> maps = new HashMap<>();

    /**
     * @param capturedSlots    {map: spawned-monster count of its captured snapshot} (multi-spawn maps)
     * @param capturedMonsters {map: the snapshot's monster roll}
     */
    public World(WorldData data, RandomGenerator rng, SpawnRule spawnRule, Map<Long, Integer> capturedSlots,
                 Map<Long, List<MapState.CapturedMonster>> capturedMonsters) {
        this.data = data;
        this.rng = rng;
        this.spawnRule = spawnRule;
        this.capturedSlots = Map.copyOf(capturedSlots);
        this.capturedMonsters = Map.copyOf(capturedMonsters);
    }

    public WorldData data() {
        return data;
    }

    public boolean hasMap(long mapId) {
        return data.catalog().has(mapId);
    }

    public Long mapByKey(String key) {
        return data.catalog().byKey(key);
    }

    /** the map's state, or null for an unknown map id. */
    public synchronized MapState map(long mapId) {
        MapState m = maps.get(mapId);
        if (m == null && data.catalog().has(mapId)) {
            m = new MapState(mapId, data.catalog().row(mapId), data, capturedSlots.get(mapId), capturedMonsters.get(mapId), rng, spawnRule);
            maps.put(mapId, m);
        }
        return m;
    }

    /** a fresh instance of a dungeon map (T1 re-entry after a clear = new monsters / reactors). */
    public synchronized MapState newDungeon(long mapId) {
        if (!data.catalog().has(mapId)) {
            return null;
        }
        maps.remove(mapId);
        return map(mapId);
    }

    /** first map (lowest layer / variant) of MapDb group iN, or null. */
    public Long dungeonByGroup(int n) {
        List<Long> ids = data.catalog().dungeonMaps(n);
        return ids.isEmpty() ? null : ids.get(0);
    }

    public List<Long> dungeonMaps(int n, int layer) {
        return data.catalog().dungeonMaps(n).stream().filter(m -> MapIds.dungeonParts(m)[1] == layer).toList();
    }

    /**
     * town revive target (PuCharRebirth [1]): MapDb rebirthMapId of the map -> that map's '#start' dummy. T1 M-K2:
     * 260 (rebirthMapId n1:3) -> 259 (87.0, 60.0, 0.2421875) CONFIRMED 1/1.
     */
    public Destination townRebirth(long mapId) {
        MapState ms = map(mapId);
        if (ms == null || ms.rebirthKey() == null) {
            return new Destination(null, null, "map " + mapId + ": no MapDb rebirthMapId");
        }
        Long dest = mapByKey(ms.rebirthKey());
        if (dest == null || map(dest) == null) {
            return new Destination(null, null, "map " + mapId + ": rebirthMapId " + ms.rebirthKey() + " is not a known map");
        }
        MapState.Placement p = map(dest).startPos();
        if (p.pos() == null) {
            return new Destination(null, null, p.how());
        }
        return new Destination(dest, p.pos(), "MapDb rebirthMapId " + ms.rebirthKey() + " -> " + p.how());
    }

    private synchronized <T> T object(long inst, Function<MapState, Map<Long, T>> kind) {
        if (inst == 0 || (inst >>> 28) != 7) {
            return null;
        }
        for (Map.Entry<Long, MapState> e : maps.entrySet()) {     // dungeon instances: their band is not a field map id
            if (MapIds.isDungeon(e.getKey()) && kind.apply(e.getValue()).containsKey(inst)) {
                return kind.apply(e.getValue()).get(inst);
            }
        }
        long hi = (inst >>> 12) & 0xffff;
        MapState ms = (hi & 0xff) != 0 ? map(hi) : null;
        return ms == null ? null : kind.apply(ms).get(inst);
    }

    public Spawns.Npc npc(long inst) {
        return object(inst, MapState::npcs);
    }

    public Spawns.Portal portal(long inst) {
        return object(inst, MapState::portals);
    }

    public Spawns.Monster monster(long inst) {
        return object(inst, MapState::monsters);
    }

    public Spawns.Reactor reactor(long inst) {
        return object(inst, MapState::reactors);
    }
}
