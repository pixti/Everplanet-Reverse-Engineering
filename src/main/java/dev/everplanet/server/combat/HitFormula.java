package dev.everplanet.server.combat;

import java.util.random.RandomGenerator;

/**
 * Monster -> player damage (Python reference world_state.monster_hit; analysis/world/features/damage-formula.md).
 *
 * <p>The damage part is the ORIGINAL client hit function (T1 0xa030f0, read by running it in an emulator):
 * <pre>
 *   pre    = dps x attack x 0.01 x skill multiplier x (1 +- mainWeaponVar 0.15)
 *   reduce = 0.25 x defense / (27 x attacker level + 150) + absorb + 0.05 x (defender level - attacker level)
 *            clamped to [-0.1, 0.7]  (cap 0.7 with the defender flag, player defender LIKELY)
 *   damage = trunc(pre x (1 - reduce)), at least 1
 * </pre>
 * Dodge: 16.7 % (T1 66 / 395 hits, all levels together). The reference also runs the client function itself under
 * Unicorn for hit / crit / block chances; that path is not available in Java - see WORK.md ("피해 판정") for the
 * remaining difference (crit x2 / block outcomes are not generated here: SUSPECTED effect = fewer big hits).
 * {@code t1fit} = the earlier fitted model (X = 5.34 L + 28).
 */
public final class HitFormula {

    public static final double HIT_VAR = 0.15;
    public static final double DODGE_RATE = 0.167;
    public static final int DODGE_A = 4;
    public static final int DEFAULT_PDEF = 210;
    private static final double REDUCE_FLOOR = -0.1;
    private static final double REDUCE_CAP_PLAYER = 0.7;
    private static final double X_PER_LEVEL = 5.34;
    private static final double X_BASE = 28.0;

    /** kind 0x21 dodge (damage 0) or 0x22 hit. */
    public record Hit(int kind, int damage) {
    }

    private HitFormula() {
    }

    public static Hit monsterHit(double attack, Double skillMult, int monsterLevel, Integer pdef, RandomGenerator rng, Integer playerLevel,
                                 Integer dps, boolean original) {
        if (rng.nextDouble() < DODGE_RATE) {
            return new Hit(0x21, 0);
        }
        double mult = skillMult == null || skillMult == 0 ? 1.0 : skillMult;
        int def = pdef == null ? DEFAULT_PDEF : Math.max(0, pdef);
        if (original && playerLevel != null && playerLevel > 0 && dps != null && dps > 0) {
            double pre = dps * attack * 0.01 * mult * (1 - HIT_VAR + rng.nextDouble() * 2 * HIT_VAR);
            double red = 0.25 * def / (27.0 * monsterLevel + 150) + 0.05 * (playerLevel - monsterLevel);
            red = Math.min(Math.max(red, REDUCE_FLOOR), REDUCE_CAP_PLAYER);
            return new Hit(0x22, Math.max(1, (int) (pre * (1 - red))));
        }
        double x = X_PER_LEVEL * monsterLevel + X_BASE;
        double d = attack * mult * x / (def + x) * (1 - HIT_VAR + rng.nextDouble() * 2 * HIT_VAR);
        return new Hit(0x22, (int) Math.max(1, Math.rint(d)));
    }

    /** 1 - reduction of a player hit on a monster (area skills): [-0.1, 1.0]. */
    public static double defenceFactor(int playerLevel, int monsterLevel, double monsterDef, double absorb) {
        double red = 0.25 * monsterDef / (27.0 * playerLevel + 150) + absorb + 0.05 * (monsterLevel - playerLevel);
        return 1 - Math.min(Math.max(red, REDUCE_FLOOR), 1.0);
    }

    /** ItemStatCalcDb dps of an item of the player's level: 3.2 (< 66) / 3.9 x level + 28.8 (LIKELY). */
    public static double weaponAttackEstimate(int playerLevel) {
        return (playerLevel < 66 ? 3.2 : 3.9) * playerLevel + 28.8;
    }
}
