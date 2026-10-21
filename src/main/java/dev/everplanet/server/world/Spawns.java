package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Numbers;

import java.util.Map;

/**
 * The static objects of a map, built from the K map file through the map catalog (Python reference world_state
 * NpcState / PortalState / ReactorState / MonsterState / BreakableState). Instances are immutable except a monster's
 * rank and max HP, which a respawn may roll again.
 */
public final class Spawns {

    private Spawns() {
    }

    static float[] orient(double[] o) {
        return o.length == 4 ? new float[] {(float) o[0], (float) o[1], (float) o[2], (float) o[3]} : null;
    }

    /** a map file NPC; a path NPC (idleMoveType=path) walks its MoPath idlePathId (NpcPaths). */
    public record Npc(long inst, long npcId, double[] pos, float[] orient, String idleMove, String pathId) {

        public boolean walks() {
            return "path".equals(idleMove) && pathId != null;
        }

        public int x4() {
            return (int) Numbers.pyRound(pos[0] * 4);
        }

        public int y4() {
            return (int) Numbers.pyRound(pos[1] * 4);
        }

        public byte[] appear() {
            return walks() ? WorldMessages.npcAppearPath(inst, npcId, x4(), y4(), orient) : WorldMessages.npcAppear(inst, npcId, x4(), y4(), orient);
        }
    }

    /**
     * a map file portal. portalType 'hubSave' (12 town portals -> n8:1) / 'hubLoad' (n8:1 only). Attributes no captured
     * portal had (orient, portalType, targetMapObjectId, ...) have an UNKNOWN effect.
     */
    public record Portal(long inst, int index, double[] pos, float[] orient, String targetRaw, Integer targetMap, int invisible,
                         String model, String portalType) {

        static Portal of(long inst, int index, double[] pos, Map<String, String> a) {
            String target = a.getOrDefault("targetMapId", "").replace(" ", "");
            return new Portal(inst, index, pos, Spawns.orient(Numbers.floats(a.get("orient"))), target, MapIds.targetMapNumeric(target),
                    "1".equals(a.get("isInvisible")) ? 1 : 0, a.getOrDefault("modelPath", ""), a.get("portalType"));
        }

        public byte[] appear() {
            return WorldMessages.portalAppear(inst, pos, orient, MapIds.portalTargetCode(targetRaw), invisible, model);
        }
    }

    /** a map file reactor; ordinal = 1-based rank among the map's ReactorTable b3 = 1 reactors (slot order), else 0. */
    public record Reactor(long inst, int index, long reactorId, double[] pos, float[] orient, float scale, int ordinal,
                          Map<String, String> attrs) {

        public byte[] appear(long clock) {
            return WorldMessages.reactorAppear(inst, reactorId, ordinal, pos, orient, scale, clock);
        }

        /** a dungeon's clear reward chest (map file tag="dungeonClearReward": one per party member, 5 placed) - shown at the clear. */
        public boolean clearReward() {
            return attrs != null && "dungeonClearReward".equals(attrs.get("tag"));
        }
    }

    /** a map file barrel / box. */
    public record Breakable(long inst, int index, long breakableId, double[] pos, Long regenMs, float[] orient, float scale) {

        public byte[] appear() {
            return WorldMessages.breakableAppear(inst, breakableId, pos, orient, scale, regenMs != null);
        }
    }

    /**
     * one spawned monster: 'capture' = the captured snapshot's roll (monster, level, position, rank kept), 'world' =
     * rolled from the map file spawn point.
     */
    public static final class Monster {
        public final long inst;
        public final long monsterId;
        public final int level;
        public final int x4;
        public final int y4;
        /** the spawn point record of the catalog, or null. */
        public final JsonNode point;
        public final double[] home;
        public final String idleType;
        public final Long regenMs;
        public final String source;
        private int rank;
        private Integer maxHp;

        Monster(long inst, long monsterId, int level, double x4, double y4, JsonNode point, int rank, String source, Integer maxHp) {
            this.inst = inst;
            this.monsterId = monsterId;
            this.level = level;
            this.x4 = (int) x4;
            this.y4 = (int) y4;
            this.point = point;
            this.rank = rank;
            this.source = source;
            this.maxHp = maxHp;
            JsonNode pa = point == null ? null : point.path("raw_attrs");
            double[] pp = pa == null ? new double[0] : Numbers.floats(pa.path("pos").asText(null));
            this.home = pp.length >= 2 ? new double[] {pp[0] * 4, pp[1] * 4} : new double[] {this.x4, this.y4};
            this.idleType = pa == null || pa.path("idleMoveType").isMissingNode() ? null : pa.path("idleMoveType").asText();
            String regen = pa == null ? null : pa.path("regenTime").asText(null);
            this.regenMs = Numbers.isDigits(regen) ? Long.parseLong(regen) : null;
        }

        public synchronized int rank() {
            return rank;
        }

        public synchronized Integer maxHp() {
            return maxHp;
        }

        /** a respawn rolls the rank again (localhost rule) and with it the max HP. */
        public synchronized void reroll(int newRank, Integer newMaxHp) {
            rank = newRank;
            if (newMaxHp != null) {
                maxHp = newMaxHp;
            }
        }

        public byte[] appear() {
            return appear(null, x4, y4);
        }

        public synchronized byte[] appear(Integer hp, double x, double y) {
            int h = hp != null ? hp : (maxHp != null ? maxHp : 0);
            return WorldMessages.monsterAppear(inst, monsterId, level, h, (int) Numbers.pyRound(x), (int) Numbers.pyRound(y), rank);
        }
    }
}
