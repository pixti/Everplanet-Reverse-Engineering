package dev.everplanet.server.item;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * The world drop (K GameConstDbLocal + ItemTable b21 isWorldDrop + ItemStatPresetTable; analysis/reports/world-drop-catalog.md,
 * T3 notice 2026-10-09 '행성별 추가 드롭, 랜덤 장비 보상'): a layer apart from the monster's own drop list.
 * <pre>
 * count    WorldDropCountProb n0 [difficulty 0 field / 1..4 dungeon][rank normal / veteran / chief] -> 0 .. 5 items
 * kind     WorldItemDropTable of the map group (n1 에버그린 .. n8) x rankNormal / rankVeteran / rankChief: weaponGrade /
 *          armorGrade / ornamentGrade = equipment of that grade, itemClass potion / food (grade WorldItemDropNeGradeProb)
 * item     a b21 item of the kind whose item level (b44) is within WorldDropLevelRange of the monster level
 *          (weapons 5, the rest 3 - LIKELY: the monster level is the base) and <= ContentDb worldDropItemMaxLevel
 * grade    common = the plain item; uncommon .. relic = a random ItemStatPresetTable row of that grade (b3 2 .. 6) for the
 *          item's ItemClass (b7) and level (b5 last two) in the record (sub 0x01 [u32 preset]) - GUESS: the rule that ties
 *          the rolled grade to a preset (T3 '기본 장비 + 호환 옵션 프리셋 후보')
 * </pre>
 * Not observed in the T1 / T2 captures (96 drops, none from the pool - 1.8 % a normal monster).
 */
public final class WorldDropData {

    /** one selector of a drop table: 'weapon' / 'armor' / 'ornament' with a grade 1..6, or an ItemClass name. */
    public record Pick(String kind, int grade, String itemClass, double pb) {
    }

    /** a rolled drop: the item and its preset (null = plain). */
    public record Drop(long item, Long preset) {
    }

    private record Item(long id, int itemClass, String kind, int level, int grade) {
    }

    private record Preset(long id, int grade, int minLevel, int maxLevel, Set<Integer> classes) {
    }

    private record Db(Map<String, double[]> counts, Map<String, List<Pick>> tables, Map<String, int[]> ranges, double[] neGrade,
                      int maxLevel, List<Item> pool, List<Preset> presets) {
    }

    public static final List<String> GRADES = List.of("", "common", "uncommon", "rare", "epic", "artifact", "relic");
    private static final Set<Integer> WEAPONS = Set.of(16, 17, 18, 20, 21, 23, 24, 25, 26, 34, 35, 36, 37, 38);
    private static final Set<Integer> ORNAMENTS = Set.of(55, 56);
    private static final Map<String, Integer> NE_CLASSES = Map.of("food", 2, "potion", 3);

    private final Lazy<Db> db;

    public WorldDropData(DataRoot root) {
        this.db = Lazy.of(() -> load(root));
    }

    private static Db load(DataRoot root) {
        Map<String, double[]> counts = new HashMap<>();
        Map<String, List<Pick>> tables = new HashMap<>();
        Map<String, int[]> ranges = new HashMap<>();
        double[] ne = new double[7];
        int maxLevel = 79;
        List<Item> pool = new ArrayList<>();
        List<Preset> presets = new ArrayList<>();
        if (!root.exists(DataRoot.GAMEDB_K + "GameConstDbLocal.bml.xml")) {
            return new Db(counts, tables, ranges, ne, maxLevel, pool, presets);
        }
        XmlFile x = root.kGameDb("GameConstDbLocal");
        for (Element cp : x.all("WorldDropCountProb")) {
            if (!"n0".equals(cp.getAttribute("mapGroupId"))) {
                continue;
            }
            for (Element p : XmlFile.all(cp, "Prob")) {
                String key = p.getAttribute("difficulty") + ":" + p.getAttribute("rank");
                int c = Integer.parseInt(p.getAttribute("count"));
                double[] row = counts.computeIfAbsent(key, k -> new double[6]);
                if (c >= 0 && c < 6) {
                    row[c] = XmlFile.number(p.getAttribute("value"));
                }
            }
        }
        for (Element t : x.all("WorldItemDropTable")) {
            String group = t.getAttribute("mapGroupId");
            for (Element ty : XmlFile.all(t, "WorldItemDropType")) {
                List<Pick> picks = new ArrayList<>();
                for (Element p : XmlFile.all(ty, "Prob")) {
                    double pb = XmlFile.number(p.getAttribute("pb"));
                    for (String kind : List.of("weapon", "armor", "ornament")) {
                        if (p.hasAttribute(kind + "Grade")) {
                            picks.add(new Pick(kind, GRADES.indexOf(p.getAttribute(kind + "Grade")), null, pb));
                        }
                    }
                    if (p.hasAttribute("itemClass")) {
                        picks.add(new Pick(null, 0, p.getAttribute("itemClass"), pb));
                    }
                }
                if (!picks.isEmpty()) {
                    tables.put(group + ":" + ty.getAttribute("type"), picks);       // a later complete element wins (T1 empty n7 first)
                }
            }
        }
        Element ng = x.first("WorldItemDropNeGradeProb");
        if (ng != null) {
            for (Element p : XmlFile.all(ng, "Prob")) {
                int g = GRADES.indexOf(p.getAttribute("grade"));
                if (g > 0) {
                    ne[g] = XmlFile.number(p.getAttribute("value"));
                }
            }
        }
        Element lr = x.first("WorldDropLevelRange");
        if (lr != null) {
            for (Element r : XmlFile.all(lr, "LevelRange")) {
                String[] v = r.getAttribute("levelRange").trim().split("\\s+");
                int[] range = {Integer.parseInt(v[0]), Integer.parseInt(v[v.length - 1])};
                for (String kind : List.of("weapon", "armor", "ornament")) {
                    if (r.hasAttribute(kind + "Grade")) {
                        ranges.put(kind, range);
                    }
                }
                if (r.hasAttribute("itemClass")) {
                    ranges.put(r.getAttribute("itemClass"), range);
                }
            }
        }
        if (root.exists(DataRoot.GAMEDB_K + "ContentDb.bml.xml")) {
            for (Element c : root.kGameDb("ContentDb").all("Content")) {
                if ("kr".equals(c.getAttribute("countryCode")) && c.hasAttribute("worldDropItemMaxLevel")) {
                    maxLevel = Integer.parseInt(c.getAttribute("worldDropItemMaxLevel"));
                }
            }
        }
        DttbTable items = root.kTable("ItemTable");
        for (JsonNode r : items.rows()) {
            if (!Json.truthy(r.get("b21"))) {
                continue;
            }
            int cls = (int) Json.intOr(r.get("b45"), 0);
            String kind = WEAPONS.contains(cls) ? "weapon" : ORNAMENTS.contains(cls) ? "ornament" : cls >= 16 && cls <= 57 ? "armor"
                    : NE_CLASSES.entrySet().stream().filter(e -> e.getValue() == cls).map(Map.Entry::getKey).findFirst().orElse(null);
            if (kind != null) {
                long g = Json.intOr(r.get("b46"), 0);
                pool.add(new Item(Json.asLong(r.get("id")), cls, kind, (int) Json.intOr(r.get("b44"), 0), g == 0 ? 1 : (int) g));
            }
        }
        DttbTable ps = root.kTable("ItemStatPresetTable");
        for (JsonNode r : ps.rows()) {
            JsonNode b5 = r.get("b5");
            JsonNode b7 = r.get("b7");
            int n5 = Json.size(b5);
            if (n5 < 2 || Json.size(b7) < 2) {
                continue;
            }
            Set<Integer> classes = new HashSet<>();
            JsonNode list = b7.get(1);
            if (list.isTextual()) {
                byte[] raw = java.util.HexFormat.of().parseHex(list.asText());
                for (int i = 0; i + 4 <= raw.length; i += 4) {
                    classes.add((raw[i] & 0xff) | (raw[i + 1] & 0xff) << 8);
                }
            } else if (Json.isInt(list)) {
                classes.add((int) Json.asLong(list));
            }
            presets.add(new Preset(Json.asLong(r.get("id")), (int) Json.intOr(r.get("b3"), 0), (int) Json.intOr(b5.get(n5 - 2), 1),
                    (int) Json.intOr(b5.get(n5 - 1), 200), classes));
        }
        return new Db(counts, tables, ranges, ne, maxLevel, pool, presets);
    }

    private static int roll(double[] pbs, RandomGenerator rng) {
        double u = rng.nextDouble();
        double acc = 0;
        for (int i = 0; i < pbs.length; i++) {
            acc += pbs[i];
            if (u < acc) {
                return i;
            }
        }
        return -1;
    }

    /** the number of world drop items for a kill (difficulty 0 = field), rank 'normal' / 'veteran' / 'chief'. */
    public int count(int difficulty, String rank, RandomGenerator rng) {
        double[] row = db.get().counts().get(difficulty + ":" + rank);
        return row == null ? 0 : Math.max(0, roll(row, rng));
    }

    /** one item of a map group's table type (rankNormal ..), around the monster level; null when nothing fits. */
    public Drop pick(String group, String type, int monsterLevel, RandomGenerator rng) {
        Db d = db.get();
        List<Pick> picks = d.tables().get(group + ":" + type);
        if (picks == null) {
            return null;
        }
        double[] pbs = picks.stream().mapToDouble(Pick::pb).toArray();
        int i = roll(pbs, rng);
        if (i < 0) {
            return null;
        }
        Pick p = picks.get(i);
        String kind = p.kind() != null ? p.kind() : p.itemClass();
        int[] range = d.ranges().getOrDefault(kind, new int[] {3, 3});
        int grade = p.kind() != null ? p.grade() : Math.max(1, roll(d.neGrade(), rng));
        List<Item> cands = new ArrayList<>();
        for (Item it : d.pool()) {
            if (kind.equals(it.kind()) && it.level() >= monsterLevel - range[0] && it.level() <= monsterLevel + range[1] && it.level() <= d.maxLevel()
                    && (p.kind() != null || it.grade() == grade)) {
                cands.add(it);
            }
        }
        if (cands.isEmpty() && p.kind() == null) {
            for (Item it : d.pool()) {
                if (kind.equals(it.kind()) && it.level() >= monsterLevel - range[0] && it.level() <= monsterLevel + range[1]) {
                    cands.add(it);
                }
            }
        }
        if (cands.isEmpty()) {
            return null;
        }
        Item it = cands.get(rng.nextInt(cands.size()));
        if (p.kind() == null || grade <= 1 || grade <= it.grade()) {
            return new Drop(it.id(), null);
        }
        List<Preset> ok = new ArrayList<>();
        for (Preset ps : d.presets()) {
            if (ps.grade() == grade && ps.classes().contains(it.itemClass()) && it.level() >= ps.minLevel() && it.level() <= ps.maxLevel()) {
                ok.add(ps);
            }
        }
        return new Drop(it.id(), ok.isEmpty() ? null : ok.get(rng.nextInt(ok.size())).id());
    }

    /** the size of the item pool (tests). */
    public int poolSize() {
        return db.get().pool().size();
    }
}
