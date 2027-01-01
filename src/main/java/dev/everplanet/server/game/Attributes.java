package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;

import java.util.Map;

/**
 * The player's five attributes (힘 지능 민첩 재빠름 체력) for what the server computes itself: area skills, periodic damage,
 * minions, guardians, reflection, heals (WORK.md 4.123).
 *
 * <p>The client sums equipment, titles, passives and buffs and reports the result (PuLeaveLog_LevelInfo str / itl / dex /
 * agi / sta, K 0x6e30ff). Every captured report (T1 / T3) is the AttrTable value of the level plus a whole number, and the
 * part of that number the buffs explain is known (BuffTable b20 kind 17). So: value = table value of the level now + the
 * reported rest + the buffs that are on now. The rest (equipment, titles, passives) is as old as the last report (each level
 * and about half way to the next). It is NOT computed from the ItemTable: the one capture with such equipment contradicts a
 * plain sum of b50 (L70: +30 for all five while the worn b50 add dex 11, itl 3).
 */
final class Attributes {

    /** report name = AttrTable column -> stat code (K stat name table 0xe62518, index + 1). */
    static final Map<String, Integer> CODES = Map.of("str", 74, "itl", 75, "dex", 76, "agi", 77, "sta", 78);
    private static final String KEPT = "plus_";

    private Attributes() {
    }

    /** the attribute with everything the client counts, as far as it is known now; never below 0. */
    static int value(GameSession s, String name) {
        PlayerCharacter pc = s.player();
        Double plus = pc.combatStat(KEPT + name);
        double v = s.data().progression().baseAttr(pc.job(), pc.level(), name) + (plus == null ? 0 : plus) + s.buffs().ratio(CODES.get(name));
        return (int) Math.max(0, Math.rint(v));
    }

    /** a client report made at {@code level}: keeps what the level and the running buffs do not explain. */
    static void reported(GameSession s, String name, int level, int value) {
        PlayerCharacter pc = s.player();
        int base = s.data().progression().baseAttr(pc.job(), level, name);
        if (base > 0 && value >= 0) {                     // no table row: nothing to compare with
            pc.setCombatStat(KEPT + name, value - base - s.buffs().ratio(CODES.get(name)));
        }
    }
}
