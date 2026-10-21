package dev.everplanet.server.character;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * Character progression rules recovered from the T1 client + GameDb and checked against T1 captures (Python reference:
 * progression.py).
 *
 * <pre>
 * need_xp(L)   = LevelDb[L].maxMobXp x mobs(L, L)                                   CONFIRMED (LevelDb loader 0x5699f7)
 * mob_xp(m, c) = mobs(m, c); the T1 server granted XP_RATE (2) x that              CONFIRMED 12/13 kills
 *                (the second half is the vitality bonus: K 0x79a43f shows the EXP block's last value as '기력 +N')
 * mobs(a, b)   = 0x569bb0: a == b: 10a + 90; a > b: 5(a + b + 18) (a - b >= 10: 10b + 140);
 *                a < b: trunc(TABLE[min(b - a, 10)] x (10a + 90)), TABLE float32[11] @0xe85884
 * money(m)     = round(LevelDb[m].ev x moneyDropEvMultiply 0.4) with chance moneyDropProb 0.7   LIKELY (24/24 drops)
 * max MP       = 15 x level + 5 x itl                                                CONFIRMED (T1 13 levels, K L48)
 * max HP       = round(maxHpFactor x (g(L) + sta)), g = 0.10237 L^2 + 2.04887 L + 10.1664   LIKELY (least squares fit)
 * </pre>
 */
public final class Progression {

    /** float32 values of the client table @0xe85884 (the reference widens them exactly like this). */
    private static final float[] TABLE = {1.0f, 0.9f, 0.8f, 0.7f, 0.6f, 0.45f, 0.27f, 0.16f, 0.1f, 0.06f, 0.05f};
    public static final int XP_RATE = 2;
    /** GameConstDb baseMaxVitality / refilledVitality (zeroVitalityXpRatio 0.33: use UNKNOWN - WORK.md 4.85). */
    public static final long MAX_VITALITY = 4_000_000;
    public static final long REFILLED_VITALITY = 2_000_000;

    /** a day's refill: + refilledVitality up to baseMaxVitality. */
    public static long refilledVitality(long vitality) {
        return Math.min(MAX_VITALITY, Math.max(vitality, vitality + REFILLED_VITALITY));
    }

    /**
     * vitality one EXP gain uses = ceil(gained x 500 / (10 L + 90)), L = the level before the gain, gained = the EXP given
     * (with every rate) - T1 2026-09-29 / 10-04: 30+ kills (field and dungeon, L3 .. 12) and 10 quest reports, all exact.
     */
    public static long vitalityCost(long gained, int level) {
        long d = mobs(level, level);
        return gained <= 0 ? 0 : (gained * 500 + d - 1) / d;
    }

    /** class order = PqChaCreate class choice 1..9. */
    public static final List<String> CLASSES = List.of("fighter", "magician", "archer", "rogue", "vampire", "guarder", "erif", "aron", "bomby");
    /** job bytes of each class (cadet first). CONFIRMED by the ItemTable b40 job lists of each class's starter gear. */
    public static final Map<String, int[]> CLASS_JOBS = Map.of(
            "fighter", new int[] {1, 5, 9, 10, 21, 22}, "magician", new int[] {2, 6, 11, 12, 23, 24},
            "archer", new int[] {3, 7, 13, 14, 25, 26}, "rogue", new int[] {4, 8, 15, 16, 27, 28},
            "vampire", new int[] {17, 18, 19, 20, 29, 30}, "guarder", new int[] {31, 32, 33, 34, 35, 36},
            "erif", new int[] {37, 38, 39, 40, 41, 42}, "aron", new int[] {43, 44, 45, 46, 47, 48},
            "bomby", new int[] {49, 50, 51, 52, 53, 54});
    /** job change quest (QuestTable b39 [1, 1701NNNN]) -> new job byte; 13 -> 18 CONFIRMED (T1 3557), others by names. */
    private static final Map<Long, Integer> JOB_CHANGE = Map.ofEntries(
            Map.entry(17010001L, 5), Map.entry(17010002L, 6), Map.entry(17010003L, 7), Map.entry(17010004L, 8),
            Map.entry(17010005L, 9), Map.entry(17010006L, 10), Map.entry(17010007L, 11), Map.entry(17010008L, 12),
            Map.entry(17010009L, 13), Map.entry(17010010L, 14), Map.entry(17010011L, 15), Map.entry(17010012L, 16),
            Map.entry(17010013L, 18), Map.entry(17010015L, 32), Map.entry(17010024L, 33), Map.entry(17010025L, 38),
            Map.entry(17010026L, 39));

    /** SkillTable rule of a skill: max level, required character level per level (LIKELY), learn cost. */
    public record SkillRule(int maxLevel, List<Integer> requiredLevels, int cost) {
    }

    /** max HP / MP from the formula, or the reason it is unknown. */
    public record MaxHpMp(Integer hp, Integer mp, String how) {
    }

    private record Attr(double factor, List<Map<String, Integer>> rows) {
    }

    private record Levels(Map<Integer, long[]> rows, double moneyDropProb, double moneyDropEvMultiply) {
    }

    private final Lazy<Levels> levels;
    private final Lazy<Map<Long, SkillRule>> skills;
    private final Lazy<Map<Long, Integer>> questJobs;
    private final Lazy<Map<String, Attr>> attrs;

    public Progression(DataRoot root) {
        this.levels = Lazy.of(() -> loadLevels(root));
        this.skills = Lazy.of(() -> loadSkills(root));
        this.questJobs = Lazy.of(() -> loadQuestJobs(root));
        this.attrs = Lazy.of(() -> loadAttrs(root));
    }

    private static Levels loadLevels(DataRoot root) {
        Map<Integer, long[]> rows = new HashMap<>();
        for (Element x : root.t1GameDb("LevelDb").all("xp")) {
            String mx = XmlFile.attr(x, "maxMobXp");
            String ev = XmlFile.attr(x, "ev");
            if (mx != null && ev != null) {
                rows.put(Integer.parseInt(x.getAttribute("level")), new long[] {Long.parseLong(mx), Long.parseLong(ev)});
            }
        }
        Element c = root.t1GameDb("GameConstDb").root();
        return new Levels(rows, XmlFile.number(c.getAttribute("moneyDropProb")), XmlFile.number(c.getAttribute("moneyDropEvMultiply")));
    }

    // ---- EXP ----------------------------------------------------------------------------------------------------------

    public static long mobs(int a, int b) {
        if (a == b) {
            return 10L * a + 90;
        }
        if (a > b) {
            return a - b >= 10 ? 10L * b + 140 : (long) ((a + b + 18) * 10 * 0.5);
        }
        return (long) ((double) TABLE[Math.min(b - a, 10)] * (10 * a + 90));
    }

    /** EXP needed for the next level, or null above the table. */
    public Long needXp(int level) {
        long[] r = levels.get().rows().get(level);
        return r == null || r[0] == 0 ? null : r[0] * mobs(level, level);
    }

    /** {granted, base} EXP for one kill. */
    public static long[] mobXp(int monsterLevel, int charLevel) {
        long base = mobs(monsterLevel, charLevel);
        return new long[] {XP_RATE * base, base};
    }

    /** new level, EXP within it and levels gained after adding EXP. */
    public record XpResult(int level, long exp, int levelsGained) {
    }

    public XpResult addXp(int level, long exp, long gained) {
        int up = 0;
        while (true) {
            Long need = needXp(level);
            if (need == null || exp + gained < need) {
                return new XpResult(level, exp + gained, up);
            }
            gained -= need - exp;
            exp = 0;
            level++;
            up++;
        }
    }

    // ---- money --------------------------------------------------------------------------------------------------------

    /** one monster money drop: 0 when the moneyDropProb roll fails. */
    public long moneyDrop(int monsterLevel, RandomGenerator rng) {
        if (rng.nextDouble() >= levels.get().moneyDropProb()) {
            return 0;
        }
        return moneyAmount(monsterLevel);
    }

    /** round(LevelDb ev x moneyDropEvMultiply), at least 1 (no chance roll). */
    public long moneyAmount(int level) {
        long[] r = levels.get().rows().get(level);
        long ev = r == null ? 0 : r[1];
        return Math.max(1, Numbers.pyRound(ev * levels.get().moneyDropEvMultiply()));
    }

    // ---- skills / jobs ------------------------------------------------------------------------------------------------

    private static Map<Long, SkillRule> loadSkills(DataRoot root) {
        Map<Long, SkillRule> out = new HashMap<>();
        for (JsonNode r : root.t1Table("SkillTable").rows()) {
            JsonNode b17 = r.get("b17");
            if (Json.size(b17) == 0 || !Json.isInt(b17.get(0))) {
                continue;
            }
            List<Integer> req = new ArrayList<>();
            for (int i = 1; i < b17.size(); i++) {
                JsonNode e = b17.get(i);
                JsonNode v = e.isObject() ? e.get("v") : null;
                req.add(Json.size(v) > 2 && Json.isInt(v.get(2)) ? (int) Json.asLong(v.get(2)) : null);
            }
            int cost = "1".equals(r.has("b15") ? r.get("b15").asText() : null) ? 0 : 1;
            out.put(Json.asLong(r.get("id")), new SkillRule((int) Json.asLong(b17.get(0)), req, cost));
        }
        return out;
    }

    public SkillRule skillRule(long skill) {
        return skills.get().get(skill);
    }

    private static Map<Long, Integer> loadQuestJobs(DataRoot root) {
        Map<Long, Integer> out = new HashMap<>();
        for (JsonNode r : root.kTable("QuestTable").rows()) {
            JsonNode b = r.get("b39");
            if (Json.size(b) > 1 && Json.isInt(b.get(1)) && JOB_CHANGE.containsKey(Json.asLong(b.get(1)))) {
                out.put(Json.asLong(r.get("id")), JOB_CHANGE.get(Json.asLong(b.get(1))));
            }
        }
        return out;
    }

    /** new job byte of a job change quest (QuestTable b39), else null. */
    public Integer questJobChange(long quest) {
        return questJobs.get().get(quest);
    }

    /** class name of a job byte, or null. */
    public static String jobClass(int job) {
        for (Map.Entry<String, int[]> e : CLASS_JOBS.entrySet()) {
            for (int j : e.getValue()) {
                if (j == job) {
                    return e.getKey();
                }
            }
        }
        return null;
    }

    /** position of a job in its class ladder (cadet 0), or -1. */
    public static int jobRank(int job) {
        String c = jobClass(job);
        if (c == null) {
            return -1;
        }
        int[] js = CLASS_JOBS.get(c);
        for (int i = 0; i < js.length; i++) {
            if (js[i] == job) {
                return i;
            }
        }
        return -1;
    }

    // ---- max HP / MP --------------------------------------------------------------------------------------------------

    private static Map<String, Attr> loadAttrs(DataRoot root) {
        Map<String, Attr> out = new HashMap<>();
        if (!root.exists(DataRoot.GAMEDB_K + "JobClassDb.bml.xml")) {
            return out;
        }
        XmlFile db = root.kGameDb("JobClassDb");
        for (Element e : XmlFile.all(db.root(), "*")) {
            String tag = e.getTagName();
            if (!tag.startsWith("AttrTable_") || !e.hasAttribute("maxHpFactor")) {
                continue;
            }
            List<Map<String, Integer>> rows = new ArrayList<>();
            for (Element row : XmlFile.all(e, "AttrTable")) {
                Map<String, Integer> m = new HashMap<>();
                XmlFile.attributes(row).forEach((k, v) -> {
                    if (Numbers.isDigits(v)) {
                        m.put(k, Integer.parseInt(v));
                    }
                });
                rows.add(m);
            }
            out.put(tag.substring("AttrTable_".length()), new Attr(XmlFile.number(e.getAttribute("maxHpFactor")), rows));
        }
        return out;
    }

    /** a base attribute (AttrTable str / itl / dex / agi / sta) of a job's class at a level, 0 when unknown. */
    public int baseAttr(int job, int level, String name) {
        String cls = jobClass(job);
        Attr a = attrs.get().get(cls == null ? "fighter" : cls);
        if (a == null || level < 1 || level > a.rows().size()) {
            return 0;
        }
        return a.rows().get(level - 1).getOrDefault(name, 0);
    }

    /**
     * max HP / MP from the base attributes of the job's AttrTable (equipment, buffs, titles NOT counted: the client's
     * own LevelInfo report wins when there is one).
     */
    public MaxHpMp playerMaxHpMp(int job, int level) {
        String cls = jobClass(job);
        String key = cls == null ? "fighter" : cls;
        Attr a = attrs.get().get(key);
        if (a == null || level < 1 || level > a.rows().size()) {
            return new MaxHpMp(null, null, "no AttrTable for job " + job + " level " + level);
        }
        Map<String, Integer> row = a.rows().get(level - 1);
        int sta = row.getOrDefault("sta", 0);
        int itl = row.getOrDefault("itl", 0);
        double g = 0.10237 * level * level + 2.04887 * level + 10.1664;
        int hp = (int) Numbers.pyRound(a.factor() * (g + sta));
        int mp = 15 * level + 5 * itl;
        return new MaxHpMp(hp, mp, String.format("formula(%s L%d sta %d itl %d%s; equipment/buffs not counted)", key, level, sta, itl,
                cls == null ? ", job " + job + " UNKNOWN -> fighter table" : ""));
    }
}
