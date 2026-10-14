package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.world.MapFile;
import dev.everplanet.server.world.MapState;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Item use scripts (ItemTable b32) beyond item give / quest missions. Arguments start at {@link Reactors#argBase}.
 * <pre>
 * checks (one failing -> the use is refused, T3 form [0][slot][1][empty archive], the item stays):
 *   PiItemCheck     [item][count]                 the bags hold count of item
 *   PiRegionCheck   [region][1 inside / 0 outside] a circle of the region (MoRegion) around the player
 *   PiZoneFilter    [1][map]                      the current map
 *   PiMonsterRemove [monster][f32 radius]         one such monster within the radius (it is then removed)
 * effects after PrInvenUse:
 *   PiBuffAttach [kind][buff], PiBuffDetach [kind][buff], PiRandomBuffAttach [kind][picks][n]([buff][weight]) x n,
 *   PiRandomXpGive [1][min][max][?][percent flag][p / 2^20], PiMonsterRemove (PcZoRemove of the nearest one)
 * PiRandomMoneyGive [1][min][max][step][p / 2^20] goes into the PrInvenUse entries.
 * </pre>
 * PiQuestFilter / PiBuffCheck / PiLevelCheck / .. are not checked (their state encodings are UNKNOWN). Argument meanings
 * beyond the action names are read from the rows - LIKELY.
 */
final class ItemScripts {

    static final Set<String> CHECKS = Set.of("PiItemCheck", "PiRegionCheck", "PiZoneFilter", "PiQuestFilter", "PiBuffCheck", "PiLevelCheck",
            "PiJobClassCheck", "PiEquipCheck", "PiPlanetCheck", "PiCheckParty", "PiLimitedValueCheck");
    static final Set<String> AFTER = Set.of("PiBuffAttach", "PiBuffDetach", "PiRandomBuffAttach", "PiRandomXpGive", "PiMonsterRemove");
    private static final double P_ONE = 1048576.0;

    private ItemScripts() {
    }

    /** the first failing check, or null. */
    static String check(GameSession s, List<JsonNode> acts) {
        return check(s, acts, true);
    }

    /** ... monsterCheck false for reactor transitions (their PiMonsterRemove is centred on the reactor). */
    static String check(GameSession s, List<JsonNode> acts, boolean monsterCheck) {
        for (JsonNode a : acts) {
            String n = Json.action(a);
            JsonNode v = Json.values(a);
            int b = Reactors.argBase(v);
            switch (n) {
                case "PiItemCheck" -> {
                    if (v.size() > b + 1 && s.player().inventory().countOf(Json.asLong(v.get(b))) < Json.asLong(v.get(b + 1))) {
                        return "PiItemCheck " + v.get(b) + " x" + v.get(b + 1);
                    }
                }
                case "PiRegionCheck" -> {
                    if (v.size() > b + 1) {
                        boolean inside = inRegion(s, Json.asLong(v.get(b)));
                        boolean want = Json.asLong(v.get(b + 1)) != 0;
                        if (inside != want) {
                            return "PiRegionCheck " + v.get(b) + (want ? " (not inside)" : " (inside)");
                        }
                    }
                }
                case "PiPlanetCheck" -> {
                    if (v.size() > b && Json.asLong(v.get(b)) == 2 && !s.inPlanet()) {
                        return "PiPlanetCheck: not on the own planet";
                    }
                }
                case "PiZoneFilter" -> {
                    if (v.size() > b + 1 && s.curMap() != null && s.curMap() != Json.asLong(v.get(b + 1))) {
                        return "PiZoneFilter map " + v.get(b + 1);
                    }
                }
                case "PiMonsterRemove" -> {
                    if (monsterCheck && v.size() > b + 1 && nearest(s, Json.asLong(v.get(b)), Numbers.f32Bits(Json.asLong(v.get(b + 1)))) == null) {
                        return "PiMonsterRemove: no " + v.get(b) + " near";
                    }
                }
                default -> {
                }
            }
        }
        return null;
    }

    /** the player within a circle of the region; true when the position or the map's regions are unknown (no refusal). */
    static boolean inRegion(GameSession s, long region) {
        double[] p = s.playerPos();
        MapState ms = s.curMap() == null ? null : s.services().world().map(s.curMap());
        if (p == null || ms == null || ms.regions().isEmpty()) {
            return true;
        }
        for (MapFile.Region r : ms.regions()) {
            if (r.region() != region) {
                continue;
            }
            if (Math.hypot(r.pos()[0] * 4 - p[0], r.pos()[1] * 4 - p[1]) <= Math.max(1, r.radius()) * 4) {
                return true;
            }
        }
        return false;
    }

    static Map.Entry<Long, LiveMonster> nearest(GameSession s, long monster, double radius) {
        double[] p = s.playerPos();
        Map.Entry<Long, LiveMonster> best = null;
        double bd = Double.MAX_VALUE;
        for (Map.Entry<Long, LiveMonster> e : s.zoneMonsters().entrySet()) {
            LiveMonster m = e.getValue();
            if (m.monsterId != monster || m.hp <= 0) {
                continue;
            }
            double[] q = m.position(GameSession.now());
            double d = p == null ? 0 : Math.hypot(q[0] - p[0], q[1] - p[1]);
            if (d <= radius * 4 && d < bd) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    static long randomMoney(JsonNode v, RandomGenerator rng) {
        int b = Reactors.argBase(v);
        if (v.size() <= b + 3) {
            return 0;
        }
        long min = Json.asLong(v.get(b + 1));
        long max = Math.max(min, Json.asLong(v.get(b + 2)));
        long step = Math.max(1, Json.asLong(v.get(b + 3)));
        double p = v.size() > b + 4 ? Json.asLong(v.get(b + 4)) / P_ONE : 1;
        if (rng.nextDouble() >= p) {
            return 0;
        }
        return min + step * rng.nextLong((max - min) / step + 1);
    }

    static void apply(GameSession s, JsonNode a) {
        String n = Json.action(a);
        JsonNode v = Json.values(a);
        int b = Reactors.argBase(v);
        switch (n) {
            case "PiBuffAttach" -> {
                if (v.size() > b + 1) {
                    s.buffs().on(Json.asLong(v.get(b + 1)), "item script PiBuffAttach");
                }
            }
            case "PiBuffDetach" -> {
                if (v.size() > b + 1) {
                    s.buffs().off(Json.asLong(v.get(b + 1)), "item script PiBuffDetach");
                }
            }
            case "PiRandomBuffAttach" -> randomBuff(s, v, b);
            case "PiRandomXpGive" -> {
                if (v.size() > b + 2) {
                    long min = Json.asLong(v.get(b + 1));
                    long max = Math.max(min, Json.asLong(v.get(b + 2)));
                    long x = min + s.rng().nextLong(max - min + 1);
                    boolean percent = v.size() > b + 4 && Json.asLong(v.get(b + 4)) == 1;
                    new GameAdmin(s).addExp(percent ? null : x, percent ? (double) x : null);
                }
            }
            case "PiMonsterRemove" -> {
                if (v.size() > b + 1) {
                    Map.Entry<Long, LiveMonster> e = nearest(s, Json.asLong(v.get(b)), Numbers.f32Bits(Json.asLong(v.get(b + 1))));
                    if (e != null) {
                        s.zoneMonsters().remove(e.getKey());
                        e.getValue().hp = 0;
                        s.send("PcZoRemove", GameMessages.zoRemove(e.getKey()), String.format("gen(item took monster 0x%08X %d)", e.getKey(), e.getValue().monsterId));
                    }
                }
            }
            default -> {
            }
        }
    }

    private static void randomBuff(GameSession s, JsonNode v, int b) {
        if (v.size() <= b + 2) {
            return;
        }
        int cnt = (int) Json.asLong(v.get(b + 2));
        double total = 0;
        for (int i = 0; i < cnt && v.size() > b + 4 + 2 * i; i++) {
            total += Json.asLong(v.get(b + 4 + 2 * i));
        }
        double roll = s.rng().nextDouble() * total;
        for (int i = 0; i < cnt && v.size() > b + 4 + 2 * i; i++) {
            roll -= Json.asLong(v.get(b + 4 + 2 * i));
            if (roll < 0) {
                s.buffs().on(Json.asLong(v.get(b + 3 + 2 * i)), "item script PiRandomBuffAttach");
                return;
            }
        }
    }
}
