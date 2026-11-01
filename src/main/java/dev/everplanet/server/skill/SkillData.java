package dev.everplanet.server.skill;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.Numbers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Interpretations of the Korean SkillTable (Python reference: world_state.py skill helpers).
 *
 * <pre>
 * b16 = base 'Skill' record {"@": "Skill", "v": [flags, ...]}
 * b17 = [max level, one 'Skill' entry per level]; entry v holds Sr* sub-records (SrDamage, SrHeal, SrBuff, SrWarp ...)
 * </pre>
 * Field positions are read from the record layouts the reference decoded; each method states its evidence level.
 */
public final class SkillData {

    /** heal of a potion / water skill level: SrHeal [flags, a, b] and the level's text. */
    public record Heal(long flags, long a, long b, String text) {
    }

    /** amounts of a heal for given maxima. */
    public record HealAmounts(long hp, long mp, long hpOverTime, long hpPerTick, long mpOverTime, long mpPerTick) {
    }

    /** area skill shape in WORLD units (SUSPECTED field meanings, two records decoded). */
    public record Area(int intervalMs, int ticks, double radius, double range, boolean skipFirst, boolean removeAfterHit) {
        public Area(int intervalMs, int ticks, double radius, double range) {
            this(intervalMs, ticks, radius, range, false, false);
        }

        public Area(int intervalMs, int ticks, double radius, double range, boolean skipFirst) {
            this(intervalMs, ticks, radius, range, skipFirst, false);
        }
    }

    /** damage coefficients d = dmgDamage, base = dmgAttrBonusBase, r = dmgAttrBonusRatio. */
    public record DamageCoef(double d, double base, double r) {
    }

    /** a monster skill: hit ms of its record, the SrDamage multiplier (null when absent), range and knockback in metres. */
    public record MonsterSkill(long skill, long hitMs, Double mult, double minRange, double maxRange, double knockback) {
    }

    public static final int COST_MP = 4;
    public static final int COST_FP = 16;

    private final Lazy<DttbTable> table;
    private final Lazy<Map<Long, Long>> buffSources;

    public SkillData(DataRoot root) {
        this.table = Lazy.of(() -> root.kTable("SkillTable"));
        this.buffSources = Lazy.of(this::indexBuffSources);
    }

    /** the skill u64 (level << 32 | id) whose own SrBuff names a buff (first one by id), or 0 - for hit records a buff causes. */
    public long sourceSkill(long buff) {
        return buffSources.get().getOrDefault(buff, 0L);
    }

    private Map<Long, Long> indexBuffSources() {
        Map<Long, Long> out = new HashMap<>();
        List<JsonNode> rows = new ArrayList<>(table.get().rows());
        rows.sort(java.util.Comparator.comparingLong(r -> r.path("id").asLong()));
        for (JsonNode r : rows) {
            long id = r.path("id").asLong();
            List<JsonNode> lv = levelEntries(r.get("b17"), true);
            for (int i = 0; i < lv.size(); i++) {
                for (JsonNode x : Json.values(lv.get(i))) {
                    JsonNode v = Json.values(x);
                    if ("SrBuff".equals(Json.action(x)) && Json.size(v) >= 4 && Json.isInt(v.get(3))) {
                        out.putIfAbsent(Json.asLong(v.get(3)), (long) (i + 1) << 32 | id);
                    }
                }
            }
        }
        return out;
    }

    private JsonNode row(long skill) {
        return table.get().row(skill);
    }

    /** the level entries of b17 that are dicts (Python: [x for x in b17[1:] if isinstance(x, dict)]). */
    private static List<JsonNode> levelEntries(JsonNode b17, boolean skillOnly) {
        List<JsonNode> out = new ArrayList<>();
        if (b17 == null || !b17.isArray()) {
            return out;
        }
        for (int i = 1; i < b17.size(); i++) {
            JsonNode x = b17.get(i);
            if (x.isObject() && (!skillOnly || "Skill".equals(Json.action(x)))) {
                out.add(x);
            }
        }
        return out;
    }

    /** entries[max(0, min(len, level) - 1)] (Python level clamp). */
    private static JsonNode pick(List<JsonNode> entries, int level) {
        if (entries.isEmpty()) {
            return null;
        }
        int lv = level <= 0 ? 1 : level;
        return entries.get(Math.max(0, Math.min(entries.size(), lv) - 1));
    }

    /** first sub-record named {@code name} in a list of values. */
    private static JsonNode sub(JsonNode values, String name) {
        for (JsonNode x : Json.list(values)) {
            if (name.equals(Json.action(x))) {
                return x;
            }
        }
        return null;
    }

    // ---- cooldowns ----------------------------------------------------------------------------------------------------

    /**
     * cooldown: b16 'Skill' record, the first int 100..600000 followed by 0 (2150002 5000, 2160003 2000 = the T1
     * cooldown archives; LIKELY - the record layout is flag-driven). Default 2000.
     */
    public long cooldownMs(long skill) {
        JsonNode r = row(skill);
        JsonNode b16 = r == null ? null : r.get("b16");
        JsonNode v = b16 != null && b16.isObject() ? b16.get("v") : null;
        int n = Json.size(v);
        for (int i = 3; i < n - 1; i++) {
            JsonNode x = v.get(i);
            if (Json.isInt(x) && Json.asLong(x) >= 100 && Json.asLong(x) <= 600000 && Json.isInt(v.get(i + 1)) && Json.asLong(v.get(i + 1)) == 0) {
                return Json.asLong(x);
            }
        }
        return 2000;
    }

    /**
     * level-entry cooldown: 'Skill' v = [flags 0x200040, cooldown ms, 4 (MP), MP, ...] (미끄러지기 2160010 L1..3
     * 6000 / 5000 / 4000 = tooltip), else the base rule. LIKELY.
     */
    public long levelCooldownMs(long skill, int level) {
        JsonNode r = row(skill);
        JsonNode e = r == null ? null : pick(levelEntries(r.get("b17"), true), level);
        JsonNode v = e == null ? null : e.get("v");
        if (Json.size(v) > 3 && Json.isInt(v.get(0)) && (Json.asLong(v.get(0)) & 0x40) != 0 && Json.isInt(v.get(1))
                && Json.asLong(v.get(1)) >= 100 && Json.asLong(v.get(1)) <= 600000 && Json.isInt(v.get(2)) && Json.asLong(v.get(2)) == 4) {
            return Json.asLong(v.get(1));
        }
        return cooldownMs(skill);
    }

    // ---- costs ----------------------------------------------------------------------------------------------------------

    /**
     * MP cost of a skill level: 'Skill' v = [flags, ..]; flags & 0x100 with no bits 0x02..0x80 -> after the optional
     * description (flags & 1) [u32 cost type][u32 amount], type 4 = MP (T1: 2150004 L1 1, 2150003 L1..3 1/2/3).
     * [0x200140][cooldown][4][amount] form (미끄러지기 L1 11 MP) LIKELY.
     */
    public long mpCost(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null || Json.size(r.get("b17")) < 2) {
            return 0;
        }
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        if (e == null) {
            return 0;
        }
        JsonNode v = e.get("v");
        long f = Json.size(v) > 0 && Json.isInt(v.get(0)) ? Json.asLong(v.get(0)) : 0;
        if ((f & 0x40) != 0 && (f & 0xBE) == 0 && Json.size(v) > 3 && Json.isInt(v.get(2)) && Json.asLong(v.get(2)) == COST_MP && Json.isInt(v.get(3))) {
            return Json.asLong(v.get(3));
        }
        if ((f & 0x100) == 0 || (f & 0xFE) != 0) {
            return 0;
        }
        int p = (f & 1) != 0 ? 2 : 1;
        if (Json.size(v) > p + 1 && Json.isInt(v.get(p)) && Json.asLong(v.get(p)) == COST_MP && Json.isInt(v.get(p + 1))) {
            return Json.asLong(v.get(p + 1));
        }
        return 0;
    }

    /** [level entry 'Skill' v, base b16 'Skill' v] (either may be missing). */
    private List<JsonNode> levelBlocks(long skill, int level) {
        JsonNode r = row(skill);
        List<JsonNode> out = new ArrayList<>();
        if (r == null) {
            return out;
        }
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        if (e != null) {
            out.add(Json.values(e));
        }
        JsonNode b16 = r.get("b16");
        if (b16 != null && b16.isObject() && "Skill".equals(Json.action(b16))) {
            out.add(Json.values(b16));
        }
        return out;
    }

    /**
     * rogue bubble cost: cost pair [type 16][amount] after one value per flag bit 0..7 (flags & 0x100 = cost
     * present) - 18 rows, all rogue 2040xxx, amount 100 = one bubble. LIKELY.
     */
    public long fpCost(long skill, int level) {
        for (JsonNode v : levelBlocks(skill, level)) {
            long f = Json.size(v) > 0 && Json.isInt(v.get(0)) ? Json.asLong(v.get(0)) : 0;
            if ((f & 0x100) == 0) {
                continue;
            }
            int p = 1 + Long.bitCount(f & 0xff);
            if (Json.size(v) > p + 1 && Json.isInt(v.get(p)) && Json.asLong(v.get(p)) == COST_FP && Json.isInt(v.get(p + 1))) {
                return Json.asLong(v.get(p + 1));
            }
        }
        return 0;
    }

    /** SrDamage v = [mask hex (fields 0..23), values..] -> {field: raw value}. */
    private static Map<Integer, JsonNode> srFieldsWide(JsonNode sr) {
        JsonNode v = Json.values(sr);
        Map<Integer, JsonNode> out = new HashMap<>();
        if (Json.size(v) == 0 || !v.get(0).isTextual()) {
            return out;
        }
        String mask = v.get(0).asText();
        List<Integer> bits = new ArrayList<>();
        for (int k = 0; k < mask.length() / 2; k++) {
            int b = Integer.parseInt(mask.substring(2 * k, 2 * k + 2), 16);
            for (int i = 0; i < 8; i++) {
                if ((b >> i & 1) != 0) {
                    bits.add(8 * k + i);
                }
            }
        }
        for (int i = 0; i < bits.size() && i + 1 < v.size(); i++) {
            out.put(bits.get(i), v.get(i + 1));
        }
        return out;
    }

    /**
     * bubble gain {main weapon, sub weapon} in FP: SrDamage field 14 = u64 (low 32 main, high 32 sub), tooltip
     * '버블획득: 주무기 {dmgFpGain}% / 보조 무기 {dmgFpGainSub}%'. LIKELY. Level entry over the base record.
     */
    public long[] fpGain(long skill, int level) {
        JsonNode r = row(skill);
        Long raw = null;
        List<JsonNode> blocks = new ArrayList<>();
        if (r != null) {
            JsonNode b16 = r.get("b16");
            blocks.add(b16 != null && b16.isObject() ? b16.get("v") : b16);
        }
        List<JsonNode> lb = levelBlocks(skill, level);
        if (!lb.isEmpty()) {
            blocks.add(lb.get(0));
        }
        for (JsonNode vals : blocks) {
            for (JsonNode x : Json.list(vals)) {
                if ("SrDamage".equals(Json.action(x))) {
                    JsonNode f = srFieldsWide(x).get(14);
                    if (Json.isInt(f)) {
                        raw = Json.asLong(f);
                    }
                }
            }
        }
        return raw == null ? new long[] {0, 0} : new long[] {raw & 0xffffffffL, raw >>> 32};
    }

    // ---- effects ------------------------------------------------------------------------------------------------------

    /** SrHeal of a skill level: flags 0x01 HP flat, 0x02 HP %, 0x04 HP over time, 0x08 MP flat, 0x10 MP %, 0x20 MP over time. */
    public Heal heal(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null || Json.size(r.get("b17")) < 2) {
            return null;
        }
        JsonNode e = pick(levelEntries(r.get("b17"), false), level);
        if (e == null) {
            return null;
        }
        for (JsonNode x : Json.list(e.get("v"))) {
            if ("SrHeal".equals(Json.action(x)) && Json.size(Json.values(x)) >= 3) {
                JsonNode v = Json.values(x);
                String text = "";
                for (JsonNode y : Json.list(e.get("v"))) {
                    if (y.isTextual()) {
                        text = y.asText();
                        break;
                    }
                }
                return new Heal(Json.asLong(v.get(0)), Json.asLong(v.get(1)), Json.asLong(v.get(2)), text);
            }
        }
        return null;
    }

    /** SrPlayWith [1, n] of a 버디몬 play skill (PetDb PlayWith 2059824..8: '친밀도가 n 증가'), 0 when the skill has none. */
    public int playWithIntimacy(long skill, int level) {
        JsonNode r = row(skill);
        JsonNode e = r == null || Json.size(r.get("b17")) < 2 ? null : pick(levelEntries(r.get("b17"), false), level);
        for (JsonNode x : Json.list(e == null ? null : e.get("v"))) {
            JsonNode v = Json.values(x);
            if ("SrPlayWith".equals(Json.action(x)) && Json.size(v) >= 2 && Json.isInt(v.get(1))) {
                return (int) Json.asLong(v.get(1));
            }
        }
        return 0;
    }

    /**
     * the attribute bonus ratio of a skill heal: SrHeal [flags, value per set bit in bit order], bit 6 = the attribute
     * (75 in every job heal), bit 7 = f32 ratio - 2020122 평온 [193, 240, 75, 0.3] = '체력 회복량: {healHp}+지능의
     * {healAttrBonusRatio}%' (text CONFIRMED, attribute 75 = 지능 by the text). 0 when absent.
     */
    public double healAttrRatio(long skill, int level) {
        JsonNode r = row(skill);
        JsonNode e = r == null ? null : pick(levelEntries(r.get("b17"), false), level);
        for (JsonNode x : Json.list(e == null ? null : e.get("v"))) {
            JsonNode v = Json.values(x);
            if (!"SrHeal".equals(Json.action(x)) || Json.size(v) < 2 || !Json.isInt(v.get(0))) {
                continue;
            }
            long f = Json.asLong(v.get(0));
            if ((f & 0x80) == 0) {
                return 0;
            }
            int idx = 1 + Long.bitCount(f & 0x7f);
            return idx < v.size() && Json.isInt(v.get(idx)) ? Numbers.f32Bits(Json.asLong(v.get(idx))) : 0;
        }
        return 0;
    }

    /** instant / over-time amounts of a heal (Python world_state.heal_amounts). */
    public static HealAmounts healAmounts(Heal h, Integer maxHp, Integer maxMp) {
        long f = h.flags();
        long a = h.a();
        long b = h.b();
        long hp = 0;
        long mp = 0;
        long hot = 0;
        long hotT = 0;
        long mot = 0;
        long motT = 0;
        if ((f & 0x01) != 0 && (f & 0x04) == 0) {
            hp = a;
        }
        if ((f & 0x02) != 0 && (f & 0x04) == 0) {
            hp = percent(a, maxHp);
        }
        if ((f & 0x08) != 0 && (f & 0x20) == 0) {
            mp = (f & 0x07) != 0 ? b : a;                  // 9: HP a + MP b; 8 alone: MP a
        }
        if ((f & 0x10) != 0 && (f & 0x20) == 0) {
            mp = percent((f & 0x07) != 0 ? b : a, maxMp);
        }
        if ((f & 0x04) != 0) {
            hot = (f & 0x02) != 0 ? percent(a, maxHp) : a;
            hotT = (f & 0x02) != 0 ? Math.max(1, hot / 5) : Math.max(1, b);
        }
        if ((f & 0x20) != 0) {
            mot = (f & 0x10) != 0 ? percent(a, maxMp) : a;
            motT = (f & 0x10) != 0 ? Math.max(1, mot / 5) : Math.max(1, b);
        }
        return new HealAmounts(hp, mp, hot, hotT, mot, motT);
    }

    /** int(f32(bits) x max / 100) - Python pct(). */
    private static long percent(long bits, Integer max) {
        return (long) (Numbers.f32Bits(bits) * (max == null ? 0 : max) / 100.0);
    }

    /** SrWarp values of a warp skill level: [1, 1] saved travel point, [3, 2, map] fixed map; null when absent. */
    public List<Long> srWarp(long skill, int level) {
        JsonNode e = levelEntry(skill, level);
        JsonNode w = e == null ? null : sub(e.get("v"), "SrWarp");
        if (w == null) {
            return null;
        }
        List<Long> out = new ArrayList<>();
        for (JsonNode x : Json.values(w)) {
            out.add(Json.isInt(x) ? Json.asLong(x) : null);
        }
        return out;
    }

    /** SrBuff buff id of a skill level (SrBuff [.., .., .., buff id]), or null. */
    public Long srBuff(long skill, int level) {
        JsonNode e = levelEntry(skill, level);
        JsonNode b = e == null ? null : sub(e.get("v"), "SrBuff");
        if (b == null || Json.size(Json.values(b)) < 4) {
            return null;
        }
        JsonNode id = Json.values(b).get(3);
        return Json.isInt(id) ? Json.asLong(id) : null;
    }

    /** the skill's texts (b16 string values) joined, '' when none. */
    public String text(long skill) {
        JsonNode r = row(skill);
        JsonNode b16 = r == null ? null : r.get("b16");
        StringBuilder b = new StringBuilder();
        for (JsonNode x : Json.list(b16 == null ? null : b16.get("v"))) {
            if (x.isTextual()) {
                b.append(x.asText()).append(' ');
            }
        }
        return b.toString();
    }

    /** a summon: MonsterTable id, level, life in ms (-1 = until dismissed). */
    public record MinionSpawn(long monster, int level, long lifeMs) {
    }

    /**
     * PiMinionSpawn inside the level entry's SrSimpleHandler: ["", 0, 0, monster, level, 1, 1, 0, 0, life ms, 0]
     * (2030125 L7 -> 3000001, T3 PcMinionAppear monster 3000001; level / life meanings LIKELY from the texts '31레벨의
     * 황제 독수리' and the slime's 25000).
     */
    public MinionSpawn minionSpawn(long skill, int level) {
        JsonNode e = levelEntry(skill, level);
        JsonNode h = e == null ? null : sub(e.get("v"), "SrSimpleHandler");
        JsonNode p = h == null ? null : sub(Json.values(h), "PiMinionSpawn");
        JsonNode v = p == null ? null : Json.values(p);
        if (Json.size(v) < 10 || !Json.isInt(v.get(3)) || !Json.isInt(v.get(4))) {
            return null;
        }
        return new MinionSpawn(Json.asLong(v.get(3)), (int) Json.asLong(v.get(4)), Json.isInt(v.get(9)) ? Json.asLong(v.get(9)) : -1);
    }

    /** an order to the pet: {@code order} 1 attack, 2 stop, 3 mode, 4 dismiss, 5 cast {@code cast64}. */
    public record MinionCommand(int order, long cast64) {
    }

    /**
     * SrMinionCommand: [1, order] (2050004 집중 공격 1, 2050005 전투 중지 2, 2050002 / 3 모드 3, 2050006 소환 취소 4 - names) or
     * [3, 5, skill64] / [2, skill64] = the pet casts skill64 (T3: 2030103 L3 -> the pet cast 2072001 L3).
     */
    public MinionCommand minionCommand(long skill, int level) {
        JsonNode e = levelEntry(skill, level);
        JsonNode c = e == null ? null : sub(e.get("v"), "SrMinionCommand");
        JsonNode v = c == null ? null : Json.values(c);
        int n = Json.size(v);
        if (n >= 2 && Json.isInt(v.get(n - 1)) && Json.asLong(v.get(n - 1)) > 0xffffffffL) {
            return new MinionCommand(5, Json.asLong(v.get(n - 1)));
        }
        if (n >= 2 && Json.isInt(v.get(1))) {
            return new MinionCommand((int) Json.asLong(v.get(1)), 0);
        }
        return null;
    }

    /** SrDecoy [1, decoy level] (2040004 L1 -> 4, T3 PdDecoyAppear level 4), or null. */
    public Integer decoyLevel(long skill, int level) {
        JsonNode e = levelEntry(skill, level);
        JsonNode d = e == null ? null : sub(e.get("v"), "SrDecoy");
        JsonNode v = d == null ? null : Json.values(d);
        return Json.size(v) >= 2 && Json.isInt(v.get(1)) ? (int) Json.asLong(v.get(1)) : null;
    }

    /**
     * radius of a pet skill in packet units: the first float 1..30 m among the level entry's plain values (2072001 L1-4:
     * 3 / 4 / 5 / 5 m = '반경 {mtRangeFar}m'), else the skill record's [6, radius], else 4 m.
     */
    public double castRadius(long skill, int level) {
        JsonNode e = levelEntry(skill, level);
        for (JsonNode x : Json.list(e == null ? null : e.get("v"))) {
            if (Json.isInt(x)) {
                long b = Json.asLong(x);
                if (b >= 0x3f800000L && b <= 0x41f00000L) {
                    return 4 * Numbers.f32Bits(b);
                }
            }
        }
        JsonNode r = row(skill);
        double rec = recordRadius(r == null ? null : r.get("b16"));
        return 4 * (rec > 0 ? rec : 4.0);
    }

    /** item and count of an item creating skill (화살 소환), or null. */
    public record CreateItem(long item, int count) {
    }

    /**
     * SrCreateItem: the level entry's [1, item] names the item, the skill row b16 [2, n] the count - T3 2/2: 2030110 L1 ->
     * 600 x 203040050, 2030003 L2 -> 600 x 203040002 (b16 [2, 600]). The meaning of the leading 1 / 2 is UNKNOWN.
     */
    public CreateItem createItem(long skill, int level) {
        JsonNode e = levelEntry(skill, level);
        JsonNode lv = e == null ? null : sub(e.get("v"), "SrCreateItem");
        JsonNode r = row(skill);
        JsonNode b16 = r == null ? null : r.get("b16");
        JsonNode n = b16 == null ? null : sub(Json.values(b16), "SrCreateItem");
        if (lv == null || Json.size(Json.values(lv)) < 2 || !Json.isInt(Json.values(lv).get(1))) {
            return null;
        }
        int count = n != null && Json.size(Json.values(n)) >= 2 && Json.isInt(Json.values(n).get(1)) ? (int) Json.asLong(Json.values(n).get(1)) : 1;
        return new CreateItem(Json.asLong(Json.values(lv).get(1)), Math.max(1, count));
    }

    private JsonNode levelEntry(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null || !r.has("b17") || !r.get("b17").isArray()) {
            return null;
        }
        return pick(levelEntries(r.get("b17"), false), level);
    }

    /**
     * precast ms of a monster skill: in the b17 'Skill' values the 0 after the hit ms (or right after the mask when there
     * is none) is followed by a flag word; flag 1 -> the next value = precast ms. T1: 2061088 / 2061453 1,550 and
     * 2061112 3,000 are the only cast skills with it and the only ones sent with PdUnitActivity_SkillPrecast (3 / 3; 13
     * skills without it never were). 0 = none.
     */
    public long precastMs(long skill) {
        JsonNode r = row(skill);
        JsonNode b17 = r == null ? null : r.get("b17");
        if (Json.size(b17) < 2 || !b17.get(1).isObject()) {
            return 0;
        }
        JsonNode v = Json.values(b17.get(1));
        if (Json.size(v) < 5 || !Json.isInt(v.get(1))) {
            return 0;
        }
        int i = Json.asLong(v.get(1)) == 0 ? 1 : 2;
        if (!Json.isInt(v.get(i)) || Json.asLong(v.get(i)) != 0 || !Json.isInt(v.get(i + 1)) || !Json.isInt(v.get(i + 2))) {
            return 0;
        }
        return (Json.asLong(v.get(i + 1)) & 1) != 0 ? Json.asLong(v.get(i + 2)) : 0;
    }

    /**
     * SkillTable b17 'Skill' of a monster skill: hit ms = the first integer after the first field (CONFIRMED 400/400
     * T1 hit records), projectile flag 0x4 [flag][f32 speed][cast ms] -> cast ms; mult = SrDamage float (a 64-bit value
     * = two f32 [low][high]: HIGH is the multiplier - low 24 DISPROVEN, high 2.0 LIKELY).
     */
    public MonsterSkill monsterSkill(long skill) {
        JsonNode r = row(skill);
        JsonNode b17 = r == null ? null : r.get("b17");
        if (Json.size(b17) < 2 || !b17.get(1).isObject()) {
            return null;
        }
        JsonNode v = Json.values(b17.get(1));
        boolean proj = Json.size(v) > 2 && Json.isInt(v.get(0)) && (Json.asLong(v.get(0)) & 4) != 0
                && Json.isInt(v.get(1)) && Json.isInt(v.get(2));
        long hitMs = 0;
        if (proj) {
            hitMs = Json.asLong(v.get(2));
        } else {
            for (int i = 1; i < v.size(); i++) {
                if (Json.isInt(v.get(i))) {
                    hitMs = Json.asLong(v.get(i));
                    break;
                }
            }
        }
        Double mult = null;
        double knockback = 0;
        for (JsonNode x : v) {
            if ("SrDamage".equals(Json.action(x)) && Json.size(Json.values(x)) > 1) {
                JsonNode raw = Json.values(x).get(1);
                if (Json.isInt(raw)) {
                    long bits = Json.asLong(raw);
                    boolean wide = raw.isBigInteger() || bits > 0xffffffffL || bits < 0;
                    mult = Numbers.f32Bits(wide ? bits >>> 32 : bits);
                }
                knockback = forceMove(Json.values(x));
            }
        }
        double[] range = targetRange(v);
        return new MonsterSkill(skill, hitMs, mult, range[0], range[1], knockback);
    }

    /** a monster skill's SrSimpleHandler: its Pi actions, its script (or null), and whether the skill hurts by itself. */
    public record MonsterHandler(List<JsonNode> actions, String script, boolean damaging) {
    }

    /**
     * the SrSimpleHandler of a monster skill (level 1 'Skill'): Pi actions (트럼프 킹의 병사 소환 2062623: PiMonsterSpawn
     * 3030221) and / or a script calling the server's native intelSkillCast_&lt;skill&gt; (선장 크로우의 폭탄 소환 - not in
     * the data). damaging = an SrDamage / SrAreaEvent / SrDrain anywhere in the record. Null without a handler.
     */
    public MonsterHandler monsterHandler(long skill) {
        JsonNode r = row(skill);
        JsonNode b17 = r == null ? null : r.get("b17");
        if (Json.size(b17) < 2 || !b17.get(1).isObject()) {
            return null;
        }
        List<JsonNode> acts = new ArrayList<>();
        String[] script = {null};
        boolean[] handler = {false};
        boolean[] dmg = {false};
        walkHandler(Json.values(b17.get(1)), false, acts, script, handler, dmg);
        return handler[0] ? new MonsterHandler(acts, script[0], dmg[0]) : null;
    }

    private static void walkHandler(JsonNode n, boolean inHandler, List<JsonNode> acts, String[] script, boolean[] handler, boolean[] dmg) {
        if (n == null) {
            return;
        }
        if (n.isArray()) {
            for (JsonNode x : n) {
                walkHandler(x, inHandler, acts, script, handler, dmg);
            }
            return;
        }
        if (inHandler && n.isTextual() && n.asText().contains("function")) {
            script[0] = n.asText();
            return;
        }
        String a = Json.action(n);
        if (a == null) {
            return;
        }
        if (a.equals("SrDamage") || a.equals("SrAreaEvent") || a.equals("SrDrain")) {
            dmg[0] = true;
        }
        if (inHandler && a.startsWith("Pi")) {
            acts.add(n);
            return;
        }
        boolean h = a.equals("SrSimpleHandler");
        handler[0] |= h;
        walkHandler(Json.values(n), inHandler || h, acts, script, handler, dmg);
    }

    /**
     * SrForceMove [1, f32 metres] inside an SrDamage (mask byte 1 0x20, "012000"): the knockback distance, 0 when absent
     * (CONFIRMED: the T1 hit records of 2061085 / 2061112 / 2061304 carry the same 3.0 / 2.0 / 3.0). Only the first
     * value 1 pushes: T1 kind 1 pushed 5/5 hits, kind 3 [3, 2.0, 629145] (2150003) 0/20 (meaning of 2 / 3 / 33 UNKNOWN).
     */
    private static double forceMove(JsonNode srValues) {
        for (JsonNode y : srValues) {
            if ("SrForceMove".equals(Json.action(y))) {
                JsonNode fv = Json.values(y);
                if (Json.size(fv) > 1 && Json.isInt(fv.get(0)) && Json.asLong(fv.get(0)) == 1 && isFloatBits(fv.get(1))) {
                    return Numbers.f32Bits(Json.asLong(fv.get(1)));
                }
            }
        }
        return 0;
    }

    /**
     * the target block of a monster skill entry: [10, n, flags, (f32 min if flags & 1), (f32 max if flags & 2)] in metres
     * (LIKELY: 2,520 of 2,999 monster skills; flags 2 '2.0' = 1,162 melee hits, flags 3 '3.0..8.0' = 380 bombs / arrows).
     * flags 4 adds [u32 shape] and 8 [f32 size] after them (all 2,868 blocks parse; shape by names LIKELY 0 single, 1 circle,
     * 2 line). Not modelled: T1 decides an area hit at the cast like a single one, so only the max range matters here.
     * {0, 0} when absent.
     */
    private static double[] targetRange(JsonNode v) {
        for (int i = 0; i + 3 < Json.size(v); i++) {
            JsonNode a = v.get(i);
            JsonNode n = v.get(i + 1);
            JsonNode k = v.get(i + 2);
            if (Json.isInt(a) && Json.asLong(a) == 10 && Json.isInt(n) && Json.asLong(n) < 64 && Json.isInt(k) && Json.asLong(k) < 16
                    && isFloatBits(v.get(i + 3))) {
                long flags = Json.asLong(k);
                int p = i + 3;
                double min = 0;
                double max = 0;
                if ((flags & 1) != 0 && isFloatBits(v.get(p))) {
                    min = Numbers.f32Bits(Json.asLong(v.get(p++)));
                }
                if ((flags & 2) != 0 && p < v.size() && isFloatBits(v.get(p))) {
                    max = Numbers.f32Bits(Json.asLong(v.get(p)));
                }
                return new double[] {min, max};
            }
        }
        return new double[] {0, 0};
    }

    private static boolean isFloatBits(JsonNode x) {
        return Json.isInt(x) && Json.asLong(x) > 0x3c000000L && Json.asLong(x) < 0x48000000L;
    }

    /** SrDamage fields of byte 0 of the mask; field 3 kept as an int, others as float32. */
    private static Map<Integer, Double> srFields(JsonNode sr) {
        JsonNode v = Json.values(sr);
        Map<Integer, Double> out = new HashMap<>();
        if (Json.size(v) == 0 || !v.get(0).isTextual()) {
            return out;
        }
        int mask = Integer.parseInt(v.get(0).asText().substring(0, 2), 16);
        int k = 1;
        for (int i = 0; i < 8; i++) {
            if ((mask >> i & 1) != 0 && k < v.size()) {
                JsonNode x = v.get(k);
                if (i == 3) {
                    out.put(i, x.asDouble());
                } else {
                    out.put(i, Json.isInt(x) ? Numbers.f32Bits(Json.asLong(x)) : x.asDouble());
                }
                k++;
            }
        }
        return out;
    }

    /** a buff an attack puts on its target, with its chance (1 = always). */
    public record HitBuff(long buff, double chance) {
    }

    /**
     * one SrBuff record: [list mask][1: BuffAttach][2: BuffDetach][4: BuffCaster], each list [n][(flags, buff, chance
     * /2^20 if flags & 2, value if flags & 4) x n] - the client reader T1 0x8df9a0 reads the three lists by the mask bits
     * and its writer names them 'BuffAttach' / 'BuffDetach' / 'BuffCaster' (0x8dfca0). Every SrBuff of the SkillTable
     * parses to its last value (attach 4,113 entries, detach 71, caster 201). The flags & 4 value (5 / 6, 48 entries)
     * is UNKNOWN (T3 #334 reads it as a levelOffset for status resistance).
     */
    public record BuffSet(List<HitBuff> attach, List<Long> detach, List<HitBuff> caster) {
        public static final BuffSet EMPTY = new BuffSet(List.of(), List.of(), List.of());

        public boolean isEmpty() {
            return attach.isEmpty() && detach.isEmpty() && caster.isEmpty();
        }

        BuffSet plus(BuffSet o) {
            List<HitBuff> a = new ArrayList<>(attach);
            a.addAll(o.attach);
            List<Long> d = new ArrayList<>(detach);
            d.addAll(o.detach);
            List<HitBuff> c = new ArrayList<>(caster);
            c.addAll(o.caster);
            return new BuffSet(a, d, c);
        }
    }

    static BuffSet parseSrBuff(JsonNode v) {
        List<HitBuff> attach = new ArrayList<>();
        List<Long> detach = new ArrayList<>();
        List<HitBuff> caster = new ArrayList<>();
        if (Json.size(v) < 2 || !Json.isInt(v.get(0))) {
            return BuffSet.EMPTY;
        }
        long mask = Json.asLong(v.get(0));
        int p = 1;
        for (int bit : new int[] {1, 2, 4}) {
            if ((mask & bit) == 0 || p >= v.size()) {
                continue;
            }
            int n = (int) Json.intOr(v.get(p++), 0);
            for (int i = 0; i < n && p + 1 < v.size(); i++) {
                long flags = Json.intOr(v.get(p), 1);
                long buff = Json.intOr(v.get(p + 1), 0);
                p += 2;
                double chance = 1.0;
                if ((flags & 2) != 0 && p < v.size()) {
                    chance = Json.intOr(v.get(p++), 1048576) / 1048576.0;
                }
                if ((flags & 4) != 0 && p < v.size()) {
                    p++;
                }
                switch (bit) {
                    case 1 -> attach.add(new HitBuff(buff, chance));
                    case 2 -> detach.add(buff);
                    default -> caster.add(new HitBuff(buff, chance));
                }
            }
        }
        return new BuffSet(List.copyOf(attach), List.copyOf(detach), List.copyOf(caster));
    }

    /** the SrBuff records inside the skill's SrDamage records (b16 and the level entry together). */
    public BuffSet hitBuffSet(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null) {
            return BuffSet.EMPTY;
        }
        BuffSet out = BuffSet.EMPTY;
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        for (JsonNode scope : new JsonNode[] {r.get("b16"), e}) {
            for (JsonNode x : Json.values(scope == null || !scope.isObject() ? null : scope)) {
                if (!"SrDamage".equals(Json.action(x))) {
                    continue;
                }
                for (JsonNode y : Json.values(x)) {
                    if ("SrBuff".equals(Json.action(y))) {
                        out = out.plus(parseSrBuff(Json.values(y)));
                    }
                }
            }
        }
        return out;
    }

    /** the attach list of hitBuffSet (what lands on the hit target). */
    public List<HitBuff> hitBuffs(long skill, int level) {
        return hitBuffSet(skill, level).attach();
    }

    /**
     * the skill's own SrBuff records (direct children, not inside an SrDamage) of the level entry, else of b16 (the
     * level object takes the base's sub-records it lacks, copy 0x8f3a80).
     */
    public BuffSet skillBuffSet(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null) {
            return BuffSet.EMPTY;
        }
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        for (JsonNode scope : new JsonNode[] {e, r.get("b16")}) {
            BuffSet out = BuffSet.EMPTY;
            for (JsonNode x : Json.values(scope == null || !scope.isObject() ? null : scope)) {
                if ("SrBuff".equals(Json.action(x))) {
                    out = out.plus(parseSrBuff(Json.values(x)));
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        return BuffSet.EMPTY;
    }

    /**
     * a pull skill (PuCharUseSkill_ForceMove): top-level SrForceMove [12, stop m, ?] of the level entry or b16 -
     * 2010134 매의 발톱 [12, 1.0, 30.0], 2040012 당겨 베기 [12, 1.0, 30.0], 2160005 끌어내기 [12, 2.0, 10.0], 2020119 검은 회오리
     * [12, 8.0, 10.0]. Returns {stop distance, third value} or null. Reading the first float as the distance from the
     * caster where the pulled monster stops is a GUESS (texts '끌어와', '앞 쪽으로 끌어 모읍니다').
     */
    public double[] pull(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null) {
            return null;
        }
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        for (JsonNode scope : new JsonNode[] {e, r.get("b16")}) {
            if (scope == null || !scope.isObject()) {
                continue;
            }
            for (JsonNode x : Json.values(scope)) {
                JsonNode v = Json.values(x);
                if ("SrForceMove".equals(Json.action(x)) && Json.size(v) >= 3 && Json.intOr(v.get(0), 0) == 12) {
                    return new double[] {Numbers.f32Bits(Json.asLong(v.get(1))), Numbers.f32Bits(Json.asLong(v.get(2)))};
                }
            }
        }
        return null;
    }

    /** the first BuffCaster buff of a skill's own SrBuff (용감무쌍 연결 스킬 2070020 [4, 1, 1, 1060225]), or null. */
    public Long casterBuff(long skill, int level) {
        List<HitBuff> c = skillBuffSet(skill, level).caster();
        return c.isEmpty() ? null : c.get(0).buff();
    }

    /** the BuffAttach list of the skill's own SrBuff (2010134 [1, 3, 1, 1021012, 1, 1071171, 1, 1071172]). */
    public List<HitBuff> skillBuffs(long skill, int level) {
        return skillBuffSet(skill, level).attach();
    }

    /**
     * knockback distance (world units) of a player skill level: SrForceMove [1, f32] inside the SrDamage of b16 or the
     * level entry (2030010 휘둘러 치기 3.0 etc.), 0 = none. The level entry wins.
     */
    public double hitKnockback(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null) {
            return 0;
        }
        double out = 0;
        List<JsonNode> scopes = new ArrayList<>();
        JsonNode b16 = r.get("b16");
        if (b16 != null && b16.isObject()) {
            scopes.add(b16);
        }
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        if (e != null) {
            scopes.add(e);
        }
        for (JsonNode scope : scopes) {
            for (JsonNode x : Json.values(scope)) {
                if ("SrDamage".equals(Json.action(x))) {
                    double d = forceMove(Json.values(x));
                    if (d > 0) {
                        out = d;
                    }
                }
            }
        }
        return out;
    }

    /** dmgDamage / dmgAttrBonusBase / dmgAttrBonusRatio of a skill level (level entry over the base record), or null. */
    public DamageCoef damageCoef(long skill, int level) {
        Map<Integer, Double> f = damageFields(skill, level);
        if (f.isEmpty()) {
            return null;
        }
        return new DamageCoef(f.getOrDefault(0, 1.0), f.getOrDefault(3, 0.0), f.getOrDefault(4, 0.0));
    }

    /**
     * the damage terms of SrDamage (base record + level entry, the level wins): bit 0 = weapon attack multiplier, bit 1 =
     * flat bonus, bit 3 = the ATTRIBUTE the bonus scales with (74 힘 · 75 지능 · 76 민첩 · 77 재빠름 · 78 체력 - not a number:
     * texts '무기 공격력 {dmgDamage:x100}%+{dmgAttrBonusBase} {dmgAttrBonusRatio}%', '추가피해: 0.5초당 강인함의 125%'), bit 4
     * = that attribute's ratio. T1 bleed ticks (2070013 '380000' [74, 0.05, 0.1]) dealt 1 - 2 at low levels = 힘 x 0.05..0.07.
     * Null when the skill has no SrDamage.
     */
    public record DamageTerms(double weapon, double bonus, int attr, double attrRatio) {
    }

    public DamageTerms damageTerms(long skill, int level) {
        Map<Integer, Double> f = damageFields(skill, level);
        if (f.isEmpty()) {
            return null;
        }
        return new DamageTerms(f.getOrDefault(0, 0.0), f.getOrDefault(1, 0.0), (int) Math.rint(f.getOrDefault(3, 0.0)), f.getOrDefault(4, 0.0));
    }

    /** AttrTable column of a damage / heal / reflect attribute id (74..78), null for others. */
    public static String attrColumn(int attr) {
        return switch (attr) {
            case 74 -> "str";
            case 75 -> "itl";
            case 76 -> "dex";
            case 77 -> "agi";
            case 78 -> "sta";
            default -> null;
        };
    }

    /**
     * {multiplier, bonus damage} of SrDamage bit 0 / bit 1, or null: the guardian attacks 2071001 ['020000', 180.0] =
     * '180의 원거리 속성 공격' / 2071002 ['030000', 1.0, 507.0] - tooltip '{dmgBonusDamage}의 추가적인 피해' (LIKELY).
     * The level record's SrDamage stands alone when it has one (2020108 text '180의 원거리 공격', not 1.0 x attack + 180),
     * else the base record's. The multiplier is 0 when bit 0 is absent.
     */
    public double[] damageAndBonus(long skill, int level) {
        JsonNode r = row(skill);
        if (r == null) {
            return null;
        }
        Map<Integer, Double> f = new HashMap<>();
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        for (JsonNode rec : new JsonNode[] {e, r.get("b16")}) {
            if (rec != null && rec.isObject() && f.isEmpty()) {
                for (JsonNode x : Json.values(rec)) {
                    if ("SrDamage".equals(Json.action(x))) {
                        f.putAll(srFields(x));
                    }
                }
            }
        }
        return f.isEmpty() ? null : new double[] {f.getOrDefault(0, 0.0), f.getOrDefault(1, 0.0)};
    }

    private Map<Integer, Double> damageFields(long skill, int level) {
        JsonNode r = row(skill);
        Map<Integer, Double> f = new HashMap<>();
        if (r == null) {
            return f;
        }
        JsonNode b16 = r.get("b16");
        if (b16 != null && b16.isObject()) {
            for (JsonNode x : Json.values(b16)) {
                if ("SrDamage".equals(Json.action(x))) {
                    f.putAll(srFields(x));
                }
            }
        }
        JsonNode e = pick(levelEntries(r.get("b17"), true), level);
        if (e != null) {
            for (JsonNode x : Json.values(e)) {
                if ("SrDamage".equals(Json.action(x))) {
                    f.putAll(srFields(x));
                }
            }
        }
        return f;
    }

    /**
     * SrAreaEvent [mask 1][n entities][entity] with the entity read by the client reader T1 0x8dd7f0 (names from its XML
     * writer 0x8de510): [u16 flags][0 lastingTime][1 interval][2 eventCount][3 isMarkHide u8][4 ignoreFirstEvent u8]
     * [5 moveType][6 moveInterval][7 moveSpeed][8 Range {flags, 1 / 2 radius / 4 / 8} (reader 0x8d83e0)][9 moveDistance]
     * [10 isRemoveAfterAction u8]. Events = eventCount, else lastingTime / interval + 1 (the first at once), one fewer with
     * ignoreFirstEvent - the skill texts agree: 폭설 1600 / 400 '5회', 검은 폭우 3584 / 512 '8회', 타오르는 불꽃 6000 / 1000
     * ignoring the first '6회', 회전 폭발 2400 / 600 '5회'. Before 4.74 bit 5 (moveType) was read as the hit count and the
     * +1 was missing. A projectile (moveDistance) is judged once along its line. isRemoveAfterAction (불꽃 지뢰 10 s /
     * 256 ms) = a trap: it stays where it was cast and goes off once, on the first event that finds a target.
     */
    public Area area(long skill) {
        JsonNode r = row(skill);
        JsonNode b16 = r == null ? null : r.get("b16");
        JsonNode v = null;
        if (b16 != null && b16.isObject()) {
            for (JsonNode x : Json.values(b16)) {
                if ("SrAreaEvent".equals(Json.action(x))) {
                    v = Json.values(x);
                }
            }
        }
        if (v == null) {
            // 2010217 / 2020213 carry it in the level entries: the first level's record
            JsonNode e = levelEntry(skill, 1);
            JsonNode a = e == null ? null : sub(e.get("v"), "SrAreaEvent");
            v = a == null ? null : Json.values(a);
        }
        if (v == null || v.size() < 3 || !Json.isInt(v.get(2))) {
            return null;
        }
        long flags = Json.asLong(v.get(2));
        int p = 3;
        long[] ints = new long[11];
        double radius = 0;
        for (int bit = 0; bit <= 10 && p < v.size(); bit++) {
            if ((flags & (1L << bit)) == 0) {
                continue;
            }
            if (bit == 8) {
                long rf = Json.intOr(v.get(p++), 0);
                for (int k = 0; k < 4 && p < v.size(); k++) {
                    if ((rf >> k & 1) != 0) {
                        JsonNode x = v.get(p++);
                        if (k == 1) {
                            radius = floatOf(x);
                        }
                    }
                }
                continue;
            }
            JsonNode x = v.get(p++);
            ints[bit] = Json.isInt(x) ? Json.asLong(x) : 0;
        }
        if (radius <= 0) {
            radius = recordRadius(b16);
        }
        double range = ints[9] != 0 ? floatOf(longNode(ints[9])) : 0;
        long dur = ints[0];
        long interval = ints[1];
        boolean skipFirst = ints[4] != 0;
        int ticks;
        if (range > 0) {
            ticks = 1;
        } else if (ints[2] >= 1 && ints[2] <= 60) {
            ticks = (int) ints[2];
        } else if (dur > 0 && interval > 0) {
            ticks = (int) Math.max(1, Math.min(60, dur / interval + 1 - (skipFirst ? 1 : 0)));
        } else {
            ticks = 1;
        }
        return new Area(interval > 0 ? (int) interval : 300, ticks, radius > 0 ? radius : 2.0, range, skipFirst && range <= 0, ints[10] != 0 && range <= 0);
    }

    private static JsonNode longNode(long v) {
        return com.fasterxml.jackson.databind.node.LongNode.valueOf(v);
    }

    private static long intField(Map<Integer, List<JsonNode>> f, int bit, long dflt) {
        List<JsonNode> l = f.get(bit);
        return l != null && !l.isEmpty() && Json.isInt(l.get(0)) ? Json.asLong(l.get(0)) : dflt;
    }

    /** a field written as float bits (0.1 .. 100) or a plain small integer. */
    private static double floatOf(JsonNode x) {
        if (!Json.isInt(x)) {
            return x != null && x.isNumber() ? x.asDouble() : 0;
        }
        long b = Json.asLong(x);
        if (b > 0x3d000000L && b < 0x43000000L) {
            return Numbers.f32Bits(b);
        }
        return b < 1000 ? b : 0;
    }

    /** the [6, f32 radius] of a skill's base record in packet units (x 4), 0 when it has none (a single-target skill). */
    public double shapeRadius(long skill) {
        JsonNode r = row(skill);
        return 4 * recordRadius(r == null ? null : r.get("b16"));
    }

    /** the skill record's target circle: the last [6, radius] pair with a float radius 0.5 .. 50 (stRangeFar, LIKELY). */
    private static double recordRadius(JsonNode b16) {
        JsonNode v = b16 == null ? null : b16.get("v");
        double out = 0;
        for (int i = 0; v != null && i + 1 < v.size(); i++) {
            if (Json.isInt(v.get(i)) && Json.asLong(v.get(i)) == 6 && Json.isInt(v.get(i + 1))) {
                long b = Json.asLong(v.get(i + 1));
                if (b > 0x3f000000L && b < 0x42480000L) {
                    out = Numbers.f32Bits(b);
                }
            }
        }
        return out;
    }

    /** '대상: {stMaxCount}명': base record ... 25|27, N ... (SUSPECTED); default 5. */
    public int maxTargets(long skill) {
        JsonNode r = row(skill);
        JsonNode b16 = r == null ? null : r.get("b16");
        JsonNode v = b16 != null && b16.isObject() ? b16.get("v") : null;
        int n = Json.size(v);
        for (int i = 4; i < n - 1; i++) {
            JsonNode x = v.get(i);
            if (Json.isInt(x) && (Json.asLong(x) == 25 || Json.asLong(x) == 27) && Json.isInt(v.get(i + 1))
                    && Json.asLong(v.get(i + 1)) >= 1 && Json.asLong(v.get(i + 1)) <= 20) {
                return (int) Json.asLong(v.get(i + 1));
            }
        }
        return 5;
    }

    public boolean exists(long skill) {
        return row(skill) != null;
    }
}
