package dev.everplanet.server.item;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Equipment enhancement and gem sockets: Korean GameConstDb {@code EnhanceConst} and {@code GemSocket}.
 * <pre>
 * EnhanceConst/GradeEntity[grade]/LevelEntity[level]  successProb, reduceLevel, destructionProb (20 levels per grade)
 * GemSocket/CountRange/ItemGrade[grade]/Entity[type]  socket count range given by identification
 * GemSocket/ProbOnAttach/Entity[existCount]           attach success probability by gems already attached
 * GemSocket/StarDustOnDetach/Entity[grade]            detach star dust ratio
 * </pre>
 * Item grade = ItemTable b46: 1 common, 2 uncommon, 3 rare, 4 epic, 5 artifact, 6 relic (LIKELY: same order as the
 * GameConstDb lists and the repair cost grades).
 */
public final class CraftData {

    public static final List<String> GRADES = List.of("common", "uncommon", "rare", "epic", "artifact", "relic");
    /** 별가루, the enhancement / socket material (T3: removed from the material bag by every enhance and identify). */
    public static final long STAR_DUST = 204890001L;

    public record EnhanceLevel(double successProb, int reduceLevel, double destructionProb) {
    }

    private record Db(Map<String, List<EnhanceLevel>> enhance, Map<String, Map<String, int[]>> socketRange,
                      Map<Integer, Double> attachProb, Map<String, Double> detachDust, double decomposeCritical, Map<String, int[]> safety) {
    }

    /** gem synthesis cost of a grade (gemSynthCostVector). */
    public record SynthCost(long money, int starDust) {
    }

    private record Synth(Map<Integer, List<double[]>> byDiff, List<double[]> top, Map<Integer, SynthCost> cost) {
    }

    /** gems of the Korean ItemTable (ItemClass b45 71): grade b47, family = hundreds digit of 2060801xx..2060805xx. */
    private record Gems(Map<Long, Integer> grade, Map<Integer, Map<Integer, List<Long>>> byFamilyGrade) {
    }

    private final Lazy<Db> db;
    private final Lazy<Synth> synth;
    private final Lazy<Gems> gems;

    public CraftData(DataRoot root) {
        this.db = Lazy.of(() -> load(root.kGameDb("GameConstDb")));
        this.synth = Lazy.of(() -> loadSynth(root.kGameDb("GameConstDb")));
        this.gems = Lazy.of(() -> loadGems(root.kTable("ItemTable")));
    }

    private static Synth loadSynth(XmlFile x) {
        Map<Integer, List<double[]>> byDiff = new HashMap<>();
        List<double[]> top = List.of();
        for (Element g : x.all("GemSynth")) {
            List<double[]> results = new ArrayList<>();
            for (Element r : XmlFile.all(g, "Result")) {
                results.add(new double[] {intAttr(r, "gradeChange"), prob(r, "pb")});
            }
            if (!g.getAttribute("gradeSpecified").isEmpty()) {
                top = List.copyOf(results);
            } else {
                byDiff.put(intAttr(g, "gradeDiff"), List.copyOf(results));
            }
        }
        Map<Integer, SynthCost> cost = new HashMap<>();
        for (Element c : x.all("Cost")) {
            if (!c.getAttribute("starDust").isEmpty()) {
                cost.put(intAttr(c, "grade"), new SynthCost(Long.parseLong(c.getAttribute("money")), intAttr(c, "starDust")));
            }
        }
        return new Synth(Map.copyOf(byDiff), top, Map.copyOf(cost));
    }

    private static Gems loadGems(DttbTable items) {
        Map<Long, Integer> grade = new HashMap<>();
        Map<Integer, Map<Integer, List<Long>>> fam = new HashMap<>();
        for (JsonNode r : items.rows()) {
            if (r.path("b45").asInt() != 71 || !r.path("b47").isInt() || r.path("b47").asInt() < 1) {
                continue;
            }
            long id = r.path("id").asLong();
            int g = r.path("b47").asInt();
            grade.put(id, g);
            if (id >= 206080100 && id < 206080600) {
                fam.computeIfAbsent((int) (id / 100 % 10), k -> new HashMap<>()).computeIfAbsent(g, k -> new ArrayList<>()).add(id);
            }
        }
        return new Gems(Map.copyOf(grade), fam);
    }

    private static Db load(XmlFile x) {
        Map<String, List<EnhanceLevel>> enhance = new HashMap<>();
        Map<String, int[]> safety = new HashMap<>();
        Element ec = x.first("EnhanceConst");
        if (ec != null) {
            for (Element g : XmlFile.all(ec, "GradeEntity")) {
                List<EnhanceLevel> levels = new ArrayList<>();
                for (Element l : XmlFile.all(g, "LevelEntity")) {
                    levels.add(new EnhanceLevel(prob(l, "successProb"), intAttr(l, "reduceLevel"), prob(l, "destructionProb")));
                }
                enhance.put(g.getAttribute("grade"), List.copyOf(levels));
                safety.put(g.getAttribute("grade"), new int[] {intAttr(g, "safetyMinCount"), intAttr(g, "safetyMaxCount")});
            }
        }
        Map<String, Map<String, int[]>> range = new HashMap<>();
        Map<Integer, Double> attach = new HashMap<>();
        Map<String, Double> detach = new HashMap<>();
        Element gs = x.first("GemSocket");
        if (gs != null) {
            for (Element g : XmlFile.all(gs, "ItemGrade")) {
                Map<String, int[]> byType = new HashMap<>();
                for (Element e : XmlFile.all(g, "Entity")) {
                    String[] r = e.getAttribute("range").trim().split("\\s+");
                    byType.put(e.getAttribute("type"), new int[] {Integer.parseInt(r[0]), Integer.parseInt(r[r.length - 1])});
                }
                range.put(g.getAttribute("grade"), byType);
            }
            Element pa = XmlFile.first(gs, "ProbOnAttach");
            if (pa != null) {
                XmlFile.all(pa, "Entity").forEach(e -> attach.put(intAttr(e, "existCount"), prob(e, "prob")));
            }
            Element sd = XmlFile.first(gs, "StarDustOnDetach");
            if (sd != null) {
                XmlFile.all(sd, "Entity").forEach(e -> detach.put(e.getAttribute("grade"), XmlFile.number(e.getAttribute("ratio"))));
            }
        }
        String crit = XmlFile.attributes(x.root()).get("decomposeCriticalProb");
        return new Db(Map.copyOf(enhance), Map.copyOf(range), Map.copyOf(attach), Map.copyOf(detach), crit == null ? 0 : XmlFile.number(crit),
                Map.copyOf(safety));
    }

    private static double prob(Element e, String name) {
        String v = e.getAttribute(name);
        return v.isEmpty() ? 0 : XmlFile.number(v);
    }

    private static int intAttr(Element e, String name) {
        String v = e.getAttribute(name);
        return v.isEmpty() ? 0 : Integer.parseInt(v);
    }

    /** gem grade (ItemTable b47), or null when the item is not a gem. */
    public Integer gemGrade(long item) {
        return gems.get().grade().get(item);
    }

    /** gems of a family (1..5, the hundreds digit) and grade; empty when none. */
    public List<Long> gemsOf(int family, int grade) {
        return gems.get().byFamilyGrade().getOrDefault(family, Map.of()).getOrDefault(grade, List.of());
    }

    public static int gemFamily(long gem) {
        return (int) (gem / 100 % 10);
    }

    /** {gradeChange, probability} outcomes of a synthesis (gradeSpecified table when a material has the top grade 13). */
    public List<double[]> synthOutcomes(int gradeA, int gradeB) {
        Synth sy = synth.get();
        if (Math.max(gradeA, gradeB) >= 13 && !sy.top().isEmpty()) {
            return sy.top();
        }
        int diff = Math.min(Math.abs(gradeA - gradeB), sy.byDiff().keySet().stream().max(Integer::compare).orElse(0));
        return sy.byDiff().getOrDefault(diff, List.of());
    }

    public SynthCost synthCost(int grade) {
        return synth.get().cost().get(grade);
    }

    public static String gradeName(int grade) {
        return GRADES.get(Math.max(1, Math.min(GRADES.size(), grade)) - 1);
    }

    /** the entity used to enhance from {@code level} to level + 1, or null at the top. */
    public EnhanceLevel enhance(int grade, int level) {
        List<EnhanceLevel> l = db.get().enhance().get(gradeName(grade));
        return l == null || level < 0 || level >= l.size() ? null : l.get(level);
    }

    /** EnhanceConst GradeEntity safetyMinCount / safetyMaxCount of an item grade ({0, 0} when missing). */
    public int[] safetyRange(int grade) {
        int[] r = db.get().safety().get(gradeName(grade));
        return r == null ? new int[] {0, 0} : r;
    }

    /** socket count range {min, max} for an item grade and equipment type; {0, 0} when not listed. */
    public int[] socketRange(int grade, String type) {
        Map<String, int[]> t = db.get().socketRange().get(gradeName(grade));
        int[] r = t == null || type == null ? null : t.get(type);
        return r == null ? new int[] {0, 0} : r;
    }

    public double attachProb(int existing) {
        return db.get().attachProb().getOrDefault(existing, 0.0);
    }

    /** GameConstDb decomposeCriticalProb (0.1). */
    public double decomposeCritical() {
        return db.get().decomposeCritical();
    }

    public double detachDustRatio(int grade) {
        return db.get().detachDust().getOrDefault(gradeName(grade), 1.0);
    }

    /**
     * GemSocket type of an equipment class (worn slot): cap, ear, upper, lower, glove, foot, onehandWeapon, subWeapon,
     * subArmor; null for slots without sockets. Main-hand weapons all count as one-handed (the two-handed classes are
     * not identified - GUESS, only the rare+ ranges differ).
     */
    public static String socketType(Integer itemClass) {
        int[] s = Equipment.classSlots(itemClass);
        if (s == null) {
            return null;
        }
        return switch (s[0]) {
            case 7 -> "cap";
            case 5 -> "ear";
            case 9 -> "upper";
            case 10 -> "lower";
            case 8 -> "glove";
            case 12 -> "foot";
            case 16 -> "onehandWeapon";
            case 17 -> itemClass == 57 ? "subWeapon" : "subArmor";
            default -> null;
        };
    }
}
