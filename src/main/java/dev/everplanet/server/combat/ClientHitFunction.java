package dev.everplanet.server.combat;

import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * Java port of the ORIGINAL client's physical hit function (T1 GameClient.exe 0xa030f0, the K dump has the same
 * module). The Python reference runs the machine code under Unicorn (tools/combat_emu.py); this class follows the same
 * instructions: float32 stores where the code stores to memory, the constants as the code loads them ((double) of a
 * float), x87 intermediate sums as double, truncating float -> int conversions (CRT 0xc69000).
 *
 * <pre>
 * hit    = f(physHit x 0.12 / f(5 L_A + 100)) + physHitChanceBonus
 * dodge  = f(physDodge x 0.15 / f(4.8 L_D + 120)) + physDodgeChanceBonus
 * crit   = f(physCrit x 0.15 / f(4.8 L_A + 120)) + physCritChanceBonus - physResileChanceBonus(D)
 * miss   = clamp(f(0.05 (melee) | 0.08 (range) + dodge - hit) + 0.03 (L_D - L_A), 0, 0.7)
 * block  = clamp(physBlockChance(D) + 0.005 (L_D - L_A), 0, 0.6)
 * crit   = clamp(crit - 0.02 (L_D - L_A), 0, resile < 0 ? 1 : 0.3)
 * roll r = keystream(seed) & 0xfffff / 2^20: r < miss -> 4 miss, < + block -> 3 block, < + crit -> 2 crit, else 1 hit
 * pre    = (sub + main + intAdd) x melee|range x 0.01 x slowness x skill mult x (1 +- var), var = keystream(seed + 1)
 *          x 2 + physCritDamageBonus (crit) | x max(0, 0.5 - physBlockAbsorbBonus(D)) (block)
 * reduce = clamp(0.25 x defense / (27 L_A + 150) + absorb(D) + 0.05 (L_D - L_A), -0.1, cap 1.0 | 0.7)
 * damage = trunc((1 - reduce) x pre)
 * </pre>
 * Not modelled (zero for monsters, as in the reference's emulation): level caps, level overrides, the global RNG chances
 * of entity +0x114 / +0x118, the post adjustment 0xa04190 (hooked to return its argument), skill-record bonus lists
 * (+0x34 .. +0x48).
 */
public final class ClientHitFunction {

    public static final int HIT = 1;
    public static final int CRIT = 2;
    public static final int BLOCK = 3;
    public static final int MISS = 4;

    private static final double D_0_12 = (double) 0.12f;
    private static final double D_0_15 = (double) 0.15f;
    private static final double D_4_8 = (double) 4.8f;
    private static final double D_0_03 = (double) 0.03f;
    private static final double D_0_7 = (double) 0.7f;
    private static final double D_0_005 = (double) 0.005f;
    private static final double D_0_6 = (double) 0.6f;
    private static final double D_M0_02 = (double) -0.02f;
    private static final double D_0_01 = (double) 0.01f;
    private static final double D_0_99 = (double) 0.99f;
    private static final double D_0_05 = (double) 0.05f;
    private static final double D_M0_1 = (double) -0.1f;
    private static final double ROLL = 9.5367431640625e-07;

    /** CombatStat block of an entity (CombatStatPresetDb order; the float fields are float on the client). */
    public record Stats(int maxHp, int physMeleeDamage, int physRangeDamage, int mainWeaponDps, float mainWeaponVar, float mainWeaponSlowness,
                        int subWeaponDps, int physHit, int physCrit, int physDodge, float physBlockChance, int physDefense,
                        float physHitChanceBonus, float physCritChanceBonus, float physDodgeChanceBonus, float physResileChanceBonus,
                        float physMeleeAbsorbBonus, float physRangeAbsorbBonus, float physCritDamageBonus, float physBlockAbsorbBonus) {

        /** from preset-style names; missing values are 0. */
        public static Stats of(Map<String, ? extends Number> v) {
            return new Stats(i(v, "maxHp"), i(v, "physMeleeDamage"), i(v, "physRangeDamage"), i(v, "mainWeaponDps"), f(v, "mainWeaponVar"),
                    f(v, "mainWeaponSlowness"), i(v, "subWeaponDps"), i(v, "physHit"), i(v, "physCrit"), i(v, "physDodge"), f(v, "physBlockChance"),
                    i(v, "physDefense"), f(v, "physHitChanceBonus"), f(v, "physCritChanceBonus"), f(v, "physDodgeChanceBonus"),
                    f(v, "physResileChanceBonus"), f(v, "physMeleeAbsorbBonus"), f(v, "physRangeAbsorbBonus"), f(v, "physCritDamageBonus"),
                    f(v, "physBlockAbsorbBonus"));
        }

        private static int i(Map<String, ? extends Number> v, String k) {
            Number n = v.get(k);
            return n == null ? 0 : n.intValue();
        }

        private static float f(Map<String, ? extends Number> v, String k) {
            Number n = v.get(k);
            return n == null ? 0f : n.floatValue();
        }
    }

    /**
     * the skill's damage record (skill +0x114 -> SrDamage values): +8 multiplier, +0xc multiplier per attacker level,
     * +0x10 / +0x14 extra damage (base / per level, used when +0x1c == -1), +0x18 percent of the defender's max HP,
     * +0x24 variance add, +0x28 crit chance add, +0x2c crit damage add, +0x30 no-crit flag.
     */
    public record DamageRecord(float mult, float multPerLevel, float extraBase, float extraPerLevel, int maxHpPercent, int statSelect,
                               float varAdd, float critAdd, float critDamageAdd, boolean noCrit) {

        public static DamageRecord multiplier(float mult) {
            return new DamageRecord(mult, 0, 0, 0, 0, 0, 0, 0, 0, false);
        }
    }

    /** result 1 hit / 2 crit / 3 block / 4 miss, pre-defence damage (out +0x10), final damage (out +0x14). */
    public record Result(int result, int pre, int damage) {
    }

    private final IntUnaryOperator keystream;

    /** @param keystream the client table keystream (identical to the file cipher's, {@code ChiFormats#keystream}) */
    public ClientHitFunction(IntUnaryOperator keystream) {
        this.keystream = keystream;
    }

    private static int ftol(double v) {
        return (int) v;                     // CRT __ftol2: truncation toward zero
    }

    private static float clampMin0(float v) {
        return 0f > v ? 0f : v;
    }

    /**
     * one physical hit. {@code kind} 0 melee / 1 range; {@code skillSlowness} = skill +0x90 (0 = the weapon's);
     * {@code seed} = the 11th argument (two keystream rolls: seed, seed + 1).
     */
    public Result hit(int attackerLevel, Stats a, int defenderLevel, Stats d, int kind, DamageRecord sr, float skillSlowness, int intAdd,
                      float fAdd, float fExtra, float fMul, boolean defenderCap, int seed) {
        int la = attackerLevel;
        int ld = defenderLevel;
        float laF = la;
        float diff = (float) (ld - la);

        float hitDen = (float) (5.0 * laF + 100.0);
        double hitTerm = hitDen != 0 ? a.physHit() * (D_0_12 / hitDen) : 0.0;
        float hit = (float) ((double) a.physHitChanceBonus() + (float) hitTerm);

        float dodgeDen = (float) (ld * D_4_8 + 120.0);
        double dodgeTerm = dodgeDen != 0 ? d.physDodge() * (D_0_15 / dodgeDen) : 0.0;
        float dodge = (float) ((double) d.physDodgeChanceBonus() + (float) dodgeTerm);

        float base = kind == 1 ? 0.08f : 0.05f;
        float missRaw = (float) ((double) base + dodge - hit);

        float critDen = (float) (laF * D_4_8 + 120.0);
        double critTerm = critDen != 0 ? (D_0_15 / critDen) * a.physCrit() : 0.0;
        float resile = d.physResileChanceBonus();
        float critRaw = (float) ((double) a.physCritChanceBonus() + (float) critTerm - resile);

        float miss = clampMin0((float) (diff * D_0_03 + missRaw));
        if (miss > D_0_7) {
            miss = 0.7f;
        }
        float block = clampMin0((float) (D_0_005 * diff + d.physBlockChance()));
        if (block > D_0_6) {
            block = 0.6f;
        }
        float critCap = 0f > resile ? 1.0f : 0.3f;
        float crit = clampMin0((float) (D_M0_02 * diff + critRaw));
        if (crit > critCap) {
            crit = critCap;
        }
        if (sr != null && sr.critAdd() != 0f) {
            crit = clampMin0((float) ((double) sr.critAdd() + crit));
            if (crit > 1.0) {
                crit = 1.0f;
            }
        }

        float r1 = (float) ((keystream.applyAsInt(seed) & 0xfffff) * ROLL);
        int result;
        if (miss > r1) {
            return new Result(MISS, 0, 0);
        } else if ((double) miss + block > r1) {
            result = BLOCK;
        } else if ((double) miss + block + crit > r1) {
            result = sr != null && sr.noCrit() ? HIT : CRIT;
        } else {
            result = HIT;
        }
        if (sr != null && sr.maxHpPercent() > 0) {
            return new Result(result, 0, ftol(sr.maxHpPercent() * D_0_01 * d.maxHp()));
        }

        float slow = skillSlowness != 0f ? skillSlowness : a.mainWeaponSlowness();
        float slowF = (float) ((double) slow * fMul);
        int dmgStat = kind == 1 ? a.physRangeDamage() : a.physMeleeDamage();
        int raw = (a.subWeaponDps() + a.mainWeaponDps() + intAdd) * dmgStat;
        float basePct = (float) (raw * D_0_01);
        float var = (float) ((double) (sr == null ? 0f : sr.varAdd()) + a.mainWeaponVar());
        if (var > D_0_99) {
            var = 0.99f;
        }
        float lo = (float) (1.0 - var);
        float r2 = (float) ((keystream.applyAsInt(seed + 1) & 0xfffff) * ROLL);
        float hi = (float) (var + 1.0);
        float varFactor = (float) (lo + r2 * ((double) hi - lo));
        float mult = sr == null ? 1f : (float) ((double) sr.multPerLevel() * la + sr.mult());
        float extra = sr == null || sr.statSelect() != -1 ? 0f : (float) (la * (double) sr.extraPerLevel() + sr.extraBase());
        float pre = (float) (((double) basePct * slowF * mult + extra + 0.0 + fAdd) * varFactor);

        float factor = 1.0f;
        if (result == BLOCK) {
            factor = clampMin0((float) (0.5 - d.physBlockAbsorbBonus()));
        } else if (result == CRIT) {
            factor = (float) ((double) a.physCritDamageBonus() + 2.0);
        }
        int d1 = ftol((double) factor * pre);
        int preOut = d1 + ftol(d1 * (double) fExtra);

        float def = clampMin0((float) d.physDefense());
        float den = (float) (la * 27 + 150);
        float r = den != 0f ? (float) ((0.25 / den) * def) : 0f;
        float absorb = kind == 1 ? d.physRangeAbsorbBonus() : d.physMeleeAbsorbBonus();
        float red2 = (float) ((double) absorb + r);
        float cap = defenderCap ? 0.7f : 1.0f;
        float red = (float) (diff * D_0_05 + red2);
        if (D_M0_1 > red) {
            red = -0.1f;
        }
        if (red > cap) {
            red = cap;
        }
        int dmg = ftol((1.0 - red) * preOut);
        if (result == CRIT && sr != null && sr.critDamageAdd() > 0f) {
            dmg = ftol((1.0 + sr.critDamageAdd()) * dmg);
        }
        return new Result(result, preOut, dmg);
    }
}
