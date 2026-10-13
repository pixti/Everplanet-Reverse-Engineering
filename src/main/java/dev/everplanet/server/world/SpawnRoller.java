package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.data.Numbers;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * Monster rolls of a map file spawn point (Python reference world_state.roll_point / roll_rank). Probabilities are
 * "P" values out of 2^20.
 */
public final class SpawnRoller {

    /** one rolled monster: id, level, the candidate's attributes. */
    record Roll(long monster, int level, Map<String, String> candidate) {
    }

    private SpawnRoller() {
    }

    /**
     * count by spawnNumberNPb (rule ROLL; ONE = one per point like the T2 server), each monster by the candidates' pb,
     * level uniform in minLevel..maxLevel. The _Dif2/_Dif3 difficulty variants are ignored.
     */
    static List<Roll> rollPoint(JsonNode point, RandomGenerator rng, SpawnRule rule, CombatData combat) {
        JsonNode a = point.path("raw_attrs");
        List<long[]> counts = new ArrayList<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = a.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            String k = e.getKey();
            if (k.startsWith("spawnNumber") && k.endsWith("Pb")) {
                String mid = k.substring("spawnNumber".length(), k.length() - 2);
                if (Numbers.isDigits(mid)) {
                    counts.add(new long[] {Long.parseLong(mid), Numbers.pb(e.getValue().asText())});
                }
            }
        }
        int n = 1;
        if (!counts.isEmpty() && rule == SpawnRule.ROLL) {
            double r = rng.nextDouble() * 1048576;
            double acc = 0;
            n = (int) counts.get(counts.size() - 1)[0];          // attribute order, like the reference
            List<long[]> sorted = new ArrayList<>(counts);
            sorted.sort((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
            for (long[] c : sorted) {
                acc += c[1];
                if (r < acc) {
                    n = (int) c[0];
                    break;
                }
            }
        }
        List<JsonNode> cands = new ArrayList<>();
        point.path("candidates").forEach(cands::add);
        List<Roll> out = new ArrayList<>();
        for (int i = 0; i < n && !cands.isEmpty(); i++) {
            double total = 0;
            for (JsonNode c : cands) {
                total += weight(c);
            }
            double r = rng.nextDouble() * total;
            double acc = 0;
            JsonNode pick = cands.get(cands.size() - 1);
            for (JsonNode c : cands) {
                acc += weight(c);
                if (r < acc) {
                    pick = c;
                    break;
                }
            }
            Map<String, String> ca = MapState.attrs(pick.path("raw_attrs"));
            long mid = pick.path("monster_id").asLong();
            int[] lv = combat.levelRange(mid, ca);
            int hi = Math.max(lv[0], lv[1]);
            out.add(new Roll(mid, lv[0] + rng.nextInt(hi - lv[0] + 1), ca));
        }
        return out;
    }

    private static long weight(JsonNode candidate) {
        long w = Numbers.pb(candidate.path("raw_attrs").path("pb").asText(null));
        return w == 0 ? 1 : w;
    }

    /** the rank of a new monster: its fixed kind rank (MonsterTable b5), else the spawn point roll when enabled, else 0. */
    public static int rank(JsonNode point, long monster, CombatData combat, boolean roll, RandomGenerator rng) {
        Integer fixed = combat.fixedRank(monster);
        if (fixed != null) {
            return fixed;
        }
        return roll ? rollRank(point, rng) : 0;
    }

    /**
     * rank: spawnChiefPb then spawnVeteranPb (independent roll per monster, chief first = localhost rule; the server's
     * order is UNKNOWN). 3 chief, 2 veteran, 0 normal.
     */
    public static int rollRank(JsonNode point, RandomGenerator rng) {
        JsonNode a = point == null ? null : point.path("raw_attrs");
        double r = rng.nextDouble() * 1048576;
        long ch = a == null ? 0 : Numbers.pb(a.path("spawnChiefPb").asText(null));
        long vt = a == null ? 0 : Numbers.pb(a.path("spawnVeteranPb").asText(null));
        if (r < ch) {
            return 3;
        }
        if (r < ch + vt) {
            return 2;
        }
        return 0;
    }
}
