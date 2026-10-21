package dev.everplanet.server.skill;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.Numbers;

/**
 * Korean BuffTable rules (Python reference world_state.buff_row / next_buff / buff_tick).
 * <pre>
 * b1  group (same-group buffs replace each other)   b4 name   b5 text   b8 level
 * b12 duration ms (absent = while the source lasts)  b13 tick ms
 * b18 nextBuffId / b19 nextBuffAttachAfter ms (CONFIRMED field names)   b21 periodic effect [?, 17 flat, stat, f32 value]
 * b25 [1, id]: a GuardianTable id in 20 rows 1060070..89 (암흑 구슬 / 신성한 태양 of skills 2020108 / 2020116); other
 *     tables elsewhere (1011001 -> 24000001)
 * </pre>
 */
public final class BuffData {

    /** periodic HP / MP effect of a buff. */
    public record Tick(String stat, int perTick, long tickMs, long durationMs) {
    }

    /** follow-up buff and its delay (0 = attached when the buff runs out by itself). */
    public record Next(long buff, long afterMs) {
    }

    /** what a debuff does to a monster: no move, no action (stun / sleep), move speed factor. */
    public record Control(boolean noMove, boolean noAct, double moveFactor) {
        public boolean any() {
            return noMove || noAct || moveFactor < 1.0;
        }
    }

    /** the guardian orb a buff brings: GuardianTable id, b2 [1, attack skill u64 (level << 32 | id), period ms]. */
    public record Guardian(long id, long skill64, long periodMs) {
    }

    private static final int STAT_MOVE_SPEED = 36;

    private final Lazy<DttbTable> table;
    private final Lazy<DttbTable> guardians;

    public BuffData(DataRoot root) {
        this.table = Lazy.of(() -> root.kTable("BuffTable"));
        this.guardians = Lazy.of(() -> root.kTable("GuardianTable"));
    }

    /*
     * b16 type flags [n, n values as u32 (packed in one integer for n <= 2, hex for more)], value = 1 << index of the
     * client's name table 0xe7edf8 (parser 0x4397d6, 17 names). Counts over the 4,636 rows match T3 #287 exactly
     * (brokenByLogout 1,305, brokenByDamage 353, brokenByMove 55, brokenOnIndun 160, brokenOnNormalZone 144,
     * brokenInRoom 825) - CONFIRMED.
     */
    public static final int DEBUFF = 1;
    public static final int DEATH_PERSIST = 2;
    public static final int BROKEN_BY_LOGOUT = 4;
    public static final int BROKEN_BY_DAMAGE = 8;
    public static final int BROKEN_BY_MOVE = 16;
    public static final int BROKEN_ON_INDUN = 32;
    public static final int TOGGLE = 64;
    public static final int NONOVERRIDABLE = 128;
    public static final int BROKEN_IN_SPECIAL_DUNGEON = 512;
    public static final int BROKEN_ON_NORMAL_ZONE = 1024;
    public static final int BROKEN_IN_ROOM = 4096;

    /** the b16 type flags of a buff (0 when none). */
    public int flags(long buff) {
        JsonNode r = row(buff);
        JsonNode b16 = r == null ? null : r.get("b16");
        if (Json.size(b16) < 2) {
            return 0;
        }
        int n = (int) Json.intOr(b16.get(0), 0);
        JsonNode v = b16.get(1);
        long[] words;
        if (v.isTextual()) {
            byte[] raw = java.util.HexFormat.of().parseHex(v.asText());
            words = new long[raw.length / 4];
            for (int i = 0; i < words.length; i++) {
                words[i] = (raw[4 * i] & 0xffL) | (raw[4 * i + 1] & 0xffL) << 8 | (raw[4 * i + 2] & 0xffL) << 16 | (raw[4 * i + 3] & 0xffL) << 24;
            }
        } else {
            long x = Json.asLong(v);
            words = new long[] {x & 0xffffffffL, x >>> 32};
        }
        int out = 0;
        for (int i = 0; i < Math.min(n, words.length); i++) {
            out |= (int) words[i];
        }
        return out;
    }

    /** gid (b2) and glevel (b3): within a gid a higher glevel blocks a lower one (T3 #288). */
    public long gid(long buff) {
        JsonNode r = row(buff);
        return r == null ? 0 : Json.intOr(r.get("b2"), 0);
    }

    public long glevel(long buff) {
        JsonNode r = row(buff);
        return r == null ? 0 : Json.intOr(r.get("b3"), 0);
    }

    /**
     * maxStackAmount (b11, CONFIRMED name: client XML loader offset 0x2c; 145 rows, 2..99): how many times the buff stacks
     * when it is attached again (T1 0x5efe95 tooltip 'maxStackAmount_d' when > 1). 1 = no stacking.
     */
    public int maxStack(long buff) {
        JsonNode r = row(buff);
        return r == null ? 1 : (int) Math.max(1, Json.intOr(r.get("b11"), 1));
    }

    /** a buff that acts when its holder hits: chance and the linked buff (b17 14, b23 [3, chance /2^20, buff]). */
    public record OnHit(double chance, long linkedBuff) {
    }

    /**
     * the on-hit part of a buff, or null: b17 = 14 in 64 rows (염화 1071501..30 / 뇌격 1071561..90 20 %..90 %, 정의 1060223,
     * 신궁 1060400, 천하명궁 1060508, 결전 1060546 100 %); texts '{baProb}%의 확률로 폭발을 일으킵니다', '적을 공격 할 경우 용감
     * 무쌍 상태가 중첩 됩니다'.
     */
    public OnHit onHit(long buff) {
        JsonNode r = row(buff);
        JsonNode b23 = r == null ? null : r.get("b23");
        if (Json.intOr(r == null ? null : r.get("b17"), 0) != 14 || Json.size(b23) < 3 || !Json.isInt(b23.get(2))) {
            return null;
        }
        return new OnHit(Json.intOr(b23.get(1), 0) / 1048576.0, Json.asLong(b23.get(2)));
    }

    /**
     * what a buff does when its holder is hit (b22 [flags, value per set bit in bit order], 109 rows): bit 3 = reflect
     * ratio (f32), bit 5 = the attribute the reflection is a share of (74 = 힘), bit 6 = chance /2^20, bit 7 = a buff put
     * on the holder. 번개 방패 1061161 [41, -1, 0.86, 74] '모든 피해를 {deRratioAttrStat}의 {deRratio}%로 반사' (T3 #156:
     * 현재 힘 × ratio, truncated), 피해 반사 [9, -1, 1.0] '모든 피해의 N% 반사', 극기 1060478 [193, -1, 1.0, 1060479]
     * '피해를 입을 때마다 … 중첩'. Bits 1 / 2 / 4 (쇼크 extra damage rows) are not read. null when none of 3 / 7 is set.
     */
    public record Taken(double reflect, int attr, double chance, long buff, int count, Delta hit, double reflectDamage) {
        public Taken(double reflect, int attr, double chance, long buff) {
            this(reflect, attr, chance, buff, 0, null, 0);
        }
    }

    /**
     * b22 by the client reader T1 0x434bd0: [mask][1: u32 count][2: HpDelta][4: MpDelta][8: f32 reflectRatio]
     * [0x10: f32 reflectDamage][0x20: u32 reflectStatType][0x40: u32 buffProb][0x80: u32 buffId]. The HpDelta is the
     * extra damage of 쇼크-like debuffs ('{deCount}회에 걸쳐 공격을 받을 때마다 {deHp}의 추가 피해', 88 rows). Null when the
     * buff has no b22.
     */
    public Taken taken(long buff) {
        JsonNode r = row(buff);
        JsonNode v = r == null ? null : r.get("b22");
        if (Json.size(v) < 2 || !Json.isInt(v.get(0))) {
            return null;
        }
        long f = Json.asLong(v.get(0));
        int[] p = {1};
        int count = (f & 1) != 0 ? (int) next(v, p) : 0;
        Delta hit = (f & 2) != 0 ? delta(v, p) : null;
        if ((f & 4) != 0) {
            delta(v, p);
        }
        double reflect = (f & 8) != 0 ? Numbers.f32Bits(next(v, p)) : 0;
        double reflectDamage = (f & 0x10) != 0 ? Numbers.f32Bits(next(v, p)) : 0;
        int attr = (f & 0x20) != 0 ? (int) next(v, p) : 0;
        double chance = (f & 0x40) != 0 ? next(v, p) / 1048576.0 : 1.0;
        long onBuff = (f & 0x80) != 0 ? next(v, p) : 0;
        return new Taken(reflect, attr, chance, onBuff, count, hit, reflectDamage);
    }

    /** the skill a buff runs every tick: b21 skId (mask 8), 0 when none (연결 버프 / 신경독 [12, ..] / 극독 [13, ..]). */
    public long linkedSkill(long buff) {
        Periodic p = periodic(buff);
        return p == null ? 0 : p.skill64();
    }

    /**
     * a per-tick HP / MP change (Periodic HpDelta / MpDelta, reader T1 0x671600): [flags][1: u32 stat 1 HP / 2 MP][2: u8]
     * [4: u32][8: u8 percent][0x10: f32 amount][0x20: f32][0x40: {flags, 1: u32 attribute, 2: f32 ratio, 4: f32}].
     * Texts: 0x10 = '{peHp}' (대지의 속박 -75 '피해', 은총 300 '체력 회복'), 0x40 = '{peHpAttrStat:type}의
     * {peHpAttrStat:ratio}%' (출혈 [74, 0.7]), 0x08 = percent of the maximum (생명의 부름 100 = '모든 HP를 회복').
     */
    public record Delta(boolean percent, double amount, int attr, double attrRatio) {
    }

    /** spreading (Periodic Infection, reader 0x79c130): [flags][1: u32 chance /2^20][2: f32 range m][4: u32 count]. */
    public record Infection(double chance, double range, int count) {
    }

    /** BuffTable b21 = Periodic (reader T1 0x4348d0): [u8 mask][1: HpDelta][2: MpDelta][4: Infection][8: u64 skId]. */
    public record Periodic(Delta hp, Delta mp, Infection infection, long skill64) {
    }

    public Periodic periodic(long buff) {
        JsonNode r = row(buff);
        JsonNode v = r == null ? null : r.get("b21");
        if (Json.size(v) < 2 || !Json.isInt(v.get(0))) {
            return null;
        }
        int[] p = {1};
        long mask = Json.asLong(v.get(0));
        Delta hp = (mask & 1) != 0 ? delta(v, p) : null;
        Delta mp = (mask & 2) != 0 ? delta(v, p) : null;
        Infection inf = null;
        if ((mask & 4) != 0) {
            double[] t = triple(v, p);
            inf = new Infection(t[0] / 1048576.0, t[1], (int) t[2]);
        }
        long skill = (mask & 8) != 0 && p[0] < v.size() && Json.isInt(v.get(p[0])) ? Json.asLong(v.get(p[0])) : 0;
        return new Periodic(hp, mp, inf, skill);
    }

    private static long next(JsonNode v, int[] p) {
        return p[0] < v.size() && Json.isInt(v.get(p[0])) ? Json.asLong(v.get(p[0]++)) : 0;
    }

    private static Delta delta(JsonNode v, int[] p) {
        long f = next(v, p);
        boolean pct = false;
        double amount = 0;
        int attr = 0;
        double ratio = 0;
        if ((f & 1) != 0) {
            next(v, p);
        }
        if ((f & 2) != 0) {
            next(v, p);
        }
        if ((f & 4) != 0) {
            next(v, p);
        }
        if ((f & 8) != 0) {
            pct = next(v, p) != 0;
        }
        if ((f & 0x10) != 0) {
            amount = Numbers.f32Bits(next(v, p));
        }
        if ((f & 0x20) != 0) {
            next(v, p);
        }
        if ((f & 0x40) != 0) {
            long sf = next(v, p);
            if ((sf & 1) != 0) {
                attr = (int) next(v, p);
            }
            if ((sf & 2) != 0) {
                ratio = Numbers.f32Bits(next(v, p));
            }
            if ((sf & 4) != 0) {
                next(v, p);
            }
        }
        return new Delta(pct, amount, attr, ratio);
    }

    /** {u32, f32, u32} by the flags (Infection: chance, range, count). */
    private static double[] triple(JsonNode v, int[] p) {
        long sf = next(v, p);
        double[] out = new double[3];
        if ((sf & 1) != 0) {
            out[0] = next(v, p);
        }
        if ((sf & 2) != 0) {
            out[1] = Numbers.f32Bits(next(v, p));
        }
        if ((sf & 4) != 0) {
            out[2] = next(v, p);
        }
        return out;
    }

    /** b13 interval ms (0 when absent). */
    public long intervalMs(long buff) {
        JsonNode r = row(buff);
        return r == null ? 0 : Json.intOr(r.get("b13"), 0);
    }

    /** the guardian of a buff (BuffTable b25 naming a GuardianTable row), or null. */
    public Guardian guardian(long buff) {
        JsonNode r = row(buff);
        JsonNode b25 = r == null ? null : r.get("b25");
        if (Json.size(b25) < 2 || !Json.isInt(b25.get(1))) {
            return null;
        }
        long id = Json.asLong(b25.get(1));
        JsonNode g = guardians.get().row(id);
        if (g == null) {
            return null;
        }
        JsonNode b2 = g.get("b2");
        if (Json.size(b2) < 3 || !Json.isInt(b2.get(1))) {
            return new Guardian(id, 0, 0);
        }
        return new Guardian(id, Json.asLong(b2.get(1)), Json.intOr(b2.get(2), 0));
    }

    public JsonNode row(long buff) {
        return table.get().row(buff);
    }

    /** group of a buff: b1 or the id itself. */
    public long group(long buff) {
        JsonNode r = row(buff);
        long g = r == null ? 0 : Json.intOr(r.get("b1"), 0);
        return g != 0 ? g : buff;
    }

    /**
     * the ratio stats of a buff: b20 [n][(17, stat code, f32 ratio) | (25, code, op, f32) ...] - code = 1 + the index of the
     * K stat name table 0xe62518 (CONFIRMED by the buff texts: 40 xpBonus '사냥 경험치 2배' 1.0, 41 xpBonusPlusEvent, 42 couple,
     * 43 vitalityFree '기력 소모 없음', 53 marbleDropRateBonus, 54 itemDropRateBonus '아이템 드롭률 2배' 1.0, 55 cardDropRate).
     * Returns {code: value} of the kind 17 entries.
     */
    public java.util.Map<Integer, Double> ratioStats(long buff) {
        JsonNode r = row(buff);
        JsonNode b20 = r == null ? null : r.get("b20");
        java.util.Map<Integer, Double> out = new java.util.HashMap<>();
        if (b20 == null || Json.size(b20) < 1) {
            return out;
        }
        int n = (int) Json.intOr(b20.get(0), 0);
        int i = 1;
        for (int k = 0; k < n && i < Json.size(b20); k++) {
            long kind = Json.intOr(b20.get(i), 0);
            if (kind == 17 && i + 2 < Json.size(b20) && Json.isInt(b20.get(i + 2))) {
                out.merge((int) Json.intOr(b20.get(i + 1), 0), Numbers.f32Bits(Json.asLong(b20.get(i + 2)) & 0xffffffffL), Double::sum);
                i += 3;
            } else if (kind == 25) {
                i += 4;
            } else {
                break;                  // another entry form: the rest is not read
            }
        }
        return out;
    }

    public static final int STAT_XP_BONUS = 40;
    public static final int STAT_XP_BONUS_EVENT = 41;
    public static final int STAT_XP_BONUS_COUPLE = 42;
    public static final int STAT_VITALITY_FREE = 43;
    public static final int STAT_MARBLE_DROP = 53;
    public static final int STAT_ITEM_DROP = 54;
    public static final int STAT_CARD_DROP = 55;

    public long durationMs(long buff) {
        JsonNode r = row(buff);
        return r == null ? 0 : Json.intOr(r.get("b12"), 0);
    }

    public String name(long buff) {
        JsonNode r = row(buff);
        return r != null && r.has("b4") ? r.get("b4").asText() : null;
    }

    /**
     * b17 control kind and the b20 move speed stat (LIKELY from the texts: b17 1 = '기절' / '수면' 18 rows, 2 / 16 =
     * '이동불가' 102 rows; b20 [n, 25, 36, 1, f32 %] = '이동속도 {statMod}%' - 1021001 빙결 -40 %, 1011001 +25 %).
     */
    public Control control(long buff) {
        JsonNode r = row(buff);
        if (r == null) {
            return new Control(false, false, 1.0);
        }
        long kind = Json.intOr(r.get("b17"), 0);
        double factor = 1.0;
        JsonNode b20 = r.get("b20");
        if (Json.size(b20) >= 5 && Json.intOr(b20.get(2), 0) == STAT_MOVE_SPEED && Json.isInt(b20.get(4))) {
            double pct = Numbers.f32Bits(Json.asLong(b20.get(4)) & 0xffffffffL);
            if (pct < 0) {
                factor = Math.max(0.1, 1.0 + pct / 100.0);
            }
        }
        return new Control(kind == 1 || kind == 2 || kind == 16, kind == 1, factor);
    }

    private int level(JsonNode r) {
        long l = r == null ? 0 : Json.intOr(r.get("b8"), 0);
        return l == 0 ? 1 : (int) l;
    }

    /**
     * b18 points at the FIRST row of the next group; the row of that group with the current buff's b8 level is used,
     * else the b18 row itself (LIKELY - data structure; the client has no code choosing it).
     */
    public Next next(long buff) {
        JsonNode r = row(buff);
        if (r == null) {
            return null;
        }
        long nxt = Json.intOr(r.get("b18"), 0);
        JsonNode nr = nxt == 0 ? null : row(nxt);
        if (nr == null) {
            return null;
        }
        int lvl = level(r);
        long grp = Json.intOr(nr.get("b1"), 0) != 0 ? Json.asLong(nr.get("b1")) : nxt;
        if (lvl != level(nr)) {
            long best = Long.MAX_VALUE;
            for (JsonNode x : table.get().rows()) {
                long id = Json.asLong(x.get("id"));
                long g = Json.intOr(x.get("b1"), 0) != 0 ? Json.asLong(x.get("b1")) : id;
                if (g == grp && level(x) == lvl) {
                    best = Math.min(best, id);
                }
            }
            if (best != Long.MAX_VALUE) {
                nxt = best;
            }
        }
        return new Next(nxt, Json.intOr(r.get("b19"), 0));
    }

    /**
     * periodic HP / MP effect: b21 = [?, 17 flat, stat (1 HP, 2 MP), f32 per tick], b13 tick ms, b12 duration
     * (1111000 food: 31 x 10 ticks of 3 s = '체력 310' CONFIRMED by text; 1040005 poison -3 / 2 s = T1 ticks).
     */
    public Tick tick(long buff) {
        JsonNode r = row(buff);
        JsonNode b21 = r == null ? null : r.get("b21");
        if (Json.size(b21) < 4 || Json.intOr(b21.get(1), -1) != 17) {
            return null;
        }
        long stat = Json.intOr(b21.get(2), 0);
        if ((stat != 1 && stat != 2) || !Json.truthy(r.get("b13")) || !Json.isInt(b21.get(3))) {
            return null;
        }
        int per = (int) Numbers.pyRound(Numbers.f32Bits(Json.asLong(b21.get(3))));
        return new Tick(stat == 1 ? "hp" : "mp", per, Json.asLong(r.get("b13")), Json.intOr(r.get("b12"), 0));
    }
}
