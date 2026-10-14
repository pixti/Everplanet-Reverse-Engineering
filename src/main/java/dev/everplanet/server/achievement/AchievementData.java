package dev.everplanet.server.achievement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

    /** one (stat name, parameter) of a mission. */
    public record Stat(String name, long param) {
    }

    /**
     * one mission of b9: [n] then per mission [u32 flags][text][u32 kind], flags 2 -> [count][(stat, param) x count],
     * 4 -> [u32 need], 8 -> [u32 target], 16 -> [u32], 32 -> [u32] (flag bits read from the rows, see WORK.md 4.29).
     */
    public record MissionDef(long achv, int index, int kind, List<Stat> stats, Long need, Long target) {
    }

    private final Lazy<DttbTable> table;
    private final Lazy<Map<Integer, List<MissionDef>>> byKind;
    private final Lazy<Map<Long, List<Long>>> titles;

    public AchievementData(DataRoot root) {
        this.table = Lazy.of(() -> root.kTable("AchvTable"));
        this.byKind = Lazy.of(this::indexKinds);
        this.titles = Lazy.of(() -> dev.everplanet.server.quest.QuestData.titleLists(table.get().rows(), "b11"));
    }

    /** the missions of an achievement row; empty when b9 does not parse. */
    static List<MissionDef> parseMissions(long achv, JsonNode b9) {
        List<MissionDef> out = new ArrayList<>();
        if (b9 == null || !b9.isArray() || b9.isEmpty()) {
            return out;
        }
        try {
            int n = b9.get(0).asInt();
            int p = 1;
            for (int i = 0; i < n; i++) {
                int fl = b9.get(p).asInt();
                int kind = b9.get(p + 2).asInt();
                p += 3;
                List<Stat> stats = new ArrayList<>();
                if ((fl & 2) != 0) {
                    int c = b9.get(p++).asInt();
                    for (int k = 0; k < c; k++, p += 2) {
                        if (!b9.get(p).isTextual()) {
                            return List.of();
                        }
                        stats.add(new Stat(b9.get(p).asText(), b9.get(p + 1).asLong()));
                    }
                }
                Long need = (fl & 4) != 0 ? b9.get(p++).asLong() : null;
                Long target = (fl & 8) != 0 ? b9.get(p++).asLong() : null;
                p += ((fl & 16) != 0 ? 1 : 0) + ((fl & 32) != 0 ? 1 : 0);
                out.add(new MissionDef(achv, i, kind, List.copyOf(stats), need, target));
            }
        } catch (RuntimeException e) {
            return List.of();
        }
        return out;
    }

    private Map<Integer, List<MissionDef>> indexKinds() {
        Map<Integer, List<MissionDef>> out = new HashMap<>();
        for (JsonNode r : table.get().rows()) {
            for (MissionDef m : parseMissions(r.path("id").asLong(), r.get("b9"))) {
                out.computeIfAbsent(m.kind(), k -> new ArrayList<>()).add(m);
            }
        }
        return out;
    }

    /** every mission of a kind (b9 kind number), all achievements of a chain included. */
    public List<MissionDef> missionsOfKind(int kind) {
        return byKind.get().getOrDefault(kind, List.of());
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

    /** achievements without a previous step (b5) having a mission of one of these kinds, in id order. */
    public List<Long> chainHeads(java.util.Set<Integer> kinds) {
        List<Long> out = new ArrayList<>();
        for (JsonNode r : table.get().rows()) {
            if (r.path("b5").asLong() != 0) {
                continue;
            }
            long id = r.path("id").asLong();
            if (parseMissions(id, r.get("b9")).stream().anyMatch(m -> kinds.contains(m.kind()))) {
                out.add(id);
            }
        }
        out.sort(null);
        return out;
    }

    /** reward titles of an achievement (b11 [n, (title, 0) x n], e.g. 16110009 -> 19001067). */
    public List<Long> titles(long achv) {
        return titles.get().getOrDefault(achv, List.of());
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
