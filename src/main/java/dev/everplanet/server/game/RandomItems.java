package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * PiRandomItemGive draws (Python reference inventory._random_entries / random_item_gives).
 * <pre>
 * T1 form: ['', 0 x10, n, n x 9 values, ..]
 * K form : ['', 0, 1, 118, 10, 77, 0, 0, 0, 0, k, (draws, weight /2^20) x k, 0, n, n x 9 values, ..]
 *          (폴로의 낡은 장난감 203069120: 1 draw 50 % / 2 36 % / 3 12 % / 4 2 %)
 * entry  : [0, item, count, 0, 0, time, 0, 0, weight]; n = the first index >= 10 whose entries start with 0 and an
 *          item id (both layouts; the field between the distribution and n UNKNOWN)
 * </pre>
 */
final class RandomItems {

    /** the parsed list: entries {item, count, weight}, draw-count distribution {draws, weight}. */
    record Parsed(List<long[]> entries, List<long[]> draws) {
    }

    private RandomItems() {
    }

    static Parsed parse(JsonNode v) {
        List<long[]> ents = new ArrayList<>();
        List<long[]> dist = new ArrayList<>();
        int size = v.size();
        for (int i = 10; i < Math.min(size, 60); i++) {
            JsonNode nn = v.get(i);
            if (!Json.isInt(nn)) {
                continue;
            }
            long n = Json.asLong(nn);
            if (n >= 1 && i + 1 + 9 * n <= size && Json.isInt(v.get(i + 1)) && Json.asLong(v.get(i + 1)) == 0 && Json.isInt(v.get(i + 2))
                    && Json.asLong(v.get(i + 2)) >= 100000000) {
                for (int k = 0; k < n; k++) {
                    int st = i + 1 + 9 * k;
                    if (st + 9 <= size && Json.truthy(v.get(st + 1)) && Json.isInt(v.get(st + 8))) {
                        ents.add(new long[] {Json.asLong(v.get(st + 1)), Json.intOr(v.get(st + 2), 0), Json.asLong(v.get(st + 8))});
                    }
                }
                long kk = Json.isInt(v.get(10)) ? Json.asLong(v.get(10)) : 0;
                if (kk >= 1 && kk <= 10 && 11 + 2 * kk <= i) {
                    for (int j = 0; j < kk; j++) {
                        dist.add(new long[] {Json.asLong(v.get(11 + 2 * j)), Json.asLong(v.get(12 + 2 * j))});
                    }
                }
                break;
            }
        }
        return new Parsed(ents, dist);
    }

    /** {item, count} pairs of one use: the number of draws by the K distribution (default 1), each by weight. */
    static List<long[]> gives(JsonNode v, RandomGenerator rng) {
        Parsed p = parse(v);
        List<long[]> out = new ArrayList<>();
        long total = p.entries().stream().mapToLong(e -> e[2]).sum();
        if (total == 0) {
            return out;
        }
        long draws = 1;
        if (!p.draws().isEmpty()) {
            long sum = p.draws().stream().mapToLong(d -> d[1]).sum();
            double r = rng.nextDouble() * sum;
            for (long[] d : p.draws()) {
                r -= d[1];
                if (r < 0) {
                    draws = d[0];
                    break;
                }
            }
        }
        for (int k = 0; k < Math.max(1, draws); k++) {
            double r = rng.nextDouble() * total;
            long[] pick = p.entries().get(p.entries().size() - 1);
            for (long[] e : p.entries()) {
                r -= e[2];
                if (r < 0) {
                    pick = e;
                    break;
                }
            }
            out.add(new long[] {pick[0], pick[1] == 0 ? 1 : pick[1]});
        }
        return out;
    }
}
