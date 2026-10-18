package dev.everplanet.server.quest;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Quest rules (Python reference profile_t1 quest_rules + missions), CONFIRMED on the captured answers (selftest part 6):
 * <pre>
 * T1 QuestTable  b7 [?, level]  b34 EXP units  b35 money  b37 reward items (b36 = 1: choose one)  b38 always-given items
 *                b26 items given on accept  b15 giver NPC  b32 reporter NPC
 * EXP = 2 x b34 x mobs(level, level)
 * quest catalog missions: kind 0 kill monster, 1 kill any monster in map, 2 item in bag
 * </pre>
 */
public final class QuestData {

    /** an item and count of a reward / accept list. */
    public record ItemCount(long item, int count) {
    }

    /** one quest's rules. */
    public record Rule(int level, long expUnits, long money, List<ItemCount> reward, boolean chooseOne, List<ItemCount> fixed,
                       List<ItemCount> acceptItems, long giver, long reporter, long next, int repeatType) {
    }

    /** a mission: kind (0 kill, 1 kill in map, 2 item), target, count. */
    public record Mission(int kind, long target, int count) {
    }

    private final Lazy<Map<Long, Rule>> rules;
    private final Lazy<Map<Long, List<Mission>>> missions;
    private final Lazy<Map<Long, List<Long>>> titles;

    public QuestData(DataRoot root) {
        this.rules = Lazy.of(() -> loadRules(root));
        this.titles = Lazy.of(() -> titleLists(root.t1Table("QuestTable").rows(), "b40"));
        this.missions = Lazy.of(() -> loadMissions(root.resolve(DataRoot.CATALOG + "quest-catalog.json")));
    }

    /**
     * QuestTable item list: [n] + n records [flags][item ref][fields]; the field count follows the flags, so records
     * are cut at the next [flags < 64][item ref] (every record of all 2,337 quests splits there), never by a fixed width.
     */
    static List<ItemCount> itemList(JsonNode v) {
        List<ItemCount> out = new ArrayList<>();
        if (Json.size(v) == 0 || !Json.isInt(v.get(0))) {
            return out;
        }
        List<Integer> starts = new ArrayList<>();
        for (int i = 1; i < v.size() - 1; i++) {
            JsonNode x = v.get(i);
            if (Json.isInt(x) && Json.asLong(x) > 0 && Json.asLong(x) < 64 && v.get(i + 1).isObject()) {
                starts.add(i);
            }
        }
        long n = Json.asLong(v.get(0));
        for (int k = 0; k < Math.min(n, starts.size()); k++) {
            int s = starts.get(k);
            long f = Json.asLong(v.get(s));
            JsonNode ref = v.get(s + 1);
            long item = ref.path("id").asLong();
            int c = (f & 2) != 0 && s + 2 < v.size() && Json.isInt(v.get(s + 2)) ? (int) Json.asLong(v.get(s + 2)) : 1;
            out.add(new ItemCount(item, c));
        }
        return out;
    }

    /** reward titles: [n, (title, 0) x n] (QuestTable b40 / AchvTable b11; T1 quests 44 and 59 -> PdTitleAcquired 2/2). */
    public static Map<Long, List<Long>> titleLists(Iterable<JsonNode> rows, String field) {
        Map<Long, List<Long>> out = new HashMap<>();
        for (JsonNode r : rows) {
            JsonNode v = r.get(field);
            if (Json.size(v) < 2 || !Json.isInt(v.get(0))) {
                continue;
            }
            List<Long> t = new ArrayList<>();
            for (int i = 1; i < v.size(); i += 2) {
                if (Json.isInt(v.get(i)) && Json.asLong(v.get(i)) >= 19000000L && Json.asLong(v.get(i)) < 20000000L) {
                    t.add(Json.asLong(v.get(i)));
                }
            }
            if (!t.isEmpty()) {
                out.put(Json.asLong(r.get("id")), List.copyOf(t));
            }
        }
        return out;
    }

    public List<Long> titles(long quest) {
        return titles.get().getOrDefault(quest, List.of());
    }

    private static Map<Long, Rule> loadRules(DataRoot root) {
        Map<Long, Rule> out = new HashMap<>();
        for (JsonNode r : root.t1Table("QuestTable").rows()) {
            JsonNode b7 = r.get("b7");
            int level = Json.size(b7) > 1 ? (int) Json.asLong(b7.get(1)) : 1;
            out.put(Json.asLong(r.get("id")), new Rule(level, Json.intOr(r.get("b34"), 0), Json.intOr(r.get("b35"), 0),
                    itemList(r.get("b37")), Json.intOr(r.get("b36"), 0) == 1, itemList(r.get("b38")), itemList(r.get("b26")),
                    Json.intOr(r.get("b15"), 0), Json.intOr(r.get("b32"), 0), Json.intOr(r.get("b14"), 0), (int) Json.intOr(r.get("b9"), 0)));
        }
        return out;
    }

    private static Map<Long, List<Mission>> loadMissions(Path f) {
        Map<Long, List<Mission>> out = new HashMap<>();
        if (!Files.isRegularFile(f)) {
            return out;
        }
        for (JsonNode r : Json.read(f).path("quests")) {
            List<Mission> ms = new ArrayList<>();
            for (JsonNode m : r.path("missions")) {
                ms.add(new Mission(m.path("kind").asInt(-1), m.path("target").asLong(0), m.path("count").asInt(0)));
            }
            if (!ms.isEmpty()) {
                out.put(r.path("quest_id").asLong(), List.copyOf(ms));
            }
        }
        return out;
    }

    public Rule rule(long quest) {
        return rules.get().get(quest);
    }

    public List<Mission> missions(long quest) {
        return missions.get().getOrDefault(quest, List.of());
    }
}
