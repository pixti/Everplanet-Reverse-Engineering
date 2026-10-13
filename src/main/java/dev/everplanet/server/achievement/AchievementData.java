package dev.everplanet.server.achievement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;

import java.util.ArrayList;
import java.util.List;

/**
 * Korean AchvTable (533 achievements): b5 = the achievement before this one in a chain, b9 = the mission
 * [n, flags, text, kind, count, (stat name, parameter, target, ..) | (target, ..)], b10 = reward items
 * [n, (kind, item, count) x n] (kind 1 = one item without a count, LIKELY from the rows).
 * <pre>
 * 16020001 '15레벨 달성'      b9 [1, 43, .., 1, 1, "level", 0, 15, 0]
 * 16050002 '백만장자'          b9 [1, 41, .., 18, 1000000, 0]
 * 16110006 '... 처치'          b9 [2, 59, .., 2, 1, "hunt", 3087007, 8, 1, 0]
 * </pre>
 */
public final class AchievementData {

    /** one reward item. */
    public record Reward(long item, int count) {
    }

    /** the mission of an achievement: stat name (or null), target value. */
    public record Mission(String stat, long target) {
    }

    private final Lazy<DttbTable> table;

    public AchievementData(DataRoot root) {
        this.table = Lazy.of(() -> root.kTable("AchvTable"));
    }

    public boolean known(long achv) {
        return table.get().row(achv) != null;
    }

    public Mission mission(long achv) {
        JsonNode b9 = row(achv).path("b9");
        if (!b9.isArray() || b9.size() < 5) {
            return new Mission(null, 0);
        }
        if (b9.size() > 7 && b9.get(5).isTextual()) {
            return new Mission(b9.get(5).asText(), Json.isInt(b9.get(7)) ? Json.asLong(b9.get(7)) : 0);
        }
        return new Mission(null, Json.isInt(b9.get(4)) ? Json.asLong(b9.get(4)) : 0);
    }

    public List<Reward> rewards(long achv) {
        JsonNode b10 = row(achv).path("b10");
        List<Reward> out = new ArrayList<>();
        if (!b10.isArray() || b10.size() < 1) {
            return out;
        }
        int n = b10.get(0).asInt();
        int p = 1;
        for (int i = 0; i < n && p + 1 < b10.size(); i++) {
            int kind = b10.get(p).asInt();
            JsonNode item = b10.get(p + 1);
            long id = item.isObject() ? item.path("id").asLong() : item.asLong();
            if (kind == 1) {
                out.add(new Reward(id, 1));
                p += 2;
            } else {
                out.add(new Reward(id, p + 2 < b10.size() ? Math.max(1, b10.get(p + 2).asInt()) : 1));
                p += 3;
            }
        }
        return out;
    }

    /** achievements whose b5 (previous in the chain) is {@code achv}. */
    public List<Long> next(long achv) {
        List<Long> out = new ArrayList<>();
        for (JsonNode r : table.get().rows()) {
            if (r.path("b5").asLong() == achv) {
                out.add(r.path("id").asLong());
            }
        }
        return out;
    }

    private JsonNode row(long achv) {
        JsonNode r = table.get().row(achv);
        return r == null ? MissingNode.getInstance() : r;
    }
}
