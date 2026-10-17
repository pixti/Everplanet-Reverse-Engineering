package dev.everplanet.server.game;

import dev.everplanet.server.character.ActiveBuff;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.combat.HitFormula;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.BuffData;

/**
 * Guardian orbs of the mage buffs 암흑의 기운 2020108 (1060070..79) / 신성한 태양 2020116 (1060080..89): BuffTable b25
 * -> GuardianTable [model][b2: attack skill 2071001 / 2071002 of the buff level, 2000 ms]. Never captured.
 * <pre>
 * appear   buff ON -> PcGuardianAppear (owner = the player, the client's CzGuardian follows the owner itself, 0x6e80c0)
 * remove   buff OFF / expiry / owner death -> PcZoRemove; a new map -> PcGuardianAppear again with a new inst
 *          (T3 #17: "맵 이동 후 다시 등장"), also after a relog with the buff restored
 * attack   the owner's damaging hit on a monster -> the orb casts its skill on that monster, at most once per period
 *          (T3 #159: "주인 양수Dd 후속공격 ... 2초CD"; skill text '캐릭터가 공격한 적에게 ... 추가적인 피해')
 * </pre>
 * GUESSES (docs/java-server/WORK.md 4.51): the hit record = the pet's T3 form with the orb as attacker, damage =
 * SrDamage bonus (+ multiplier x preset ranged damage of the owner's level) x the area-skill defence factor, hit 0.5 s
 * after the cast, reach 8 m (the skill's 8.0) + 2 slack from the owner.
 */
public final class Guardians {

    private static final double HIT_DELAY_S = 0.5;
    private static final double REACH = 10.0;
    private static final double VAR = 0.15;

    private final GameSession s;
    private Active cur;

    private static final class Active {
        final long buff;
        final BuffData.Guardian g;
        long inst;
        double ready;

        Active(long buff, BuffData.Guardian g) {
            this.buff = buff;
            this.g = g;
        }
    }

    Guardians(GameSession s) {
        this.s = s;
    }

    /** a buff went on: a guardian buff brings its orb (an older orb goes first). */
    void buffOn(long buff) {
        BuffData.Guardian g = s.data().buffs().guardian(buff);
        if (g == null) {
            return;
        }
        remove("replaced by buff " + buff);
        Active a = new Active(buff, g);
        cur = a;
        appear(a, "buff " + buff + " ON");
    }

    /** a buff ended: its orb goes. */
    void buffOff(long buff, String why) {
        Active a = cur;
        if (a != null && a.buff == buff) {
            remove(why);
        }
    }

    /** the owner died: the orb goes (T3 #17); the buff itself is left to the buff rules. */
    void ownerDied() {
        remove("owner died");
    }

    /** a new map (or the first one after a login): the orb of a running guardian buff appears again with a new inst. */
    void zoneEntered() {
        Active a = cur;
        PlayerCharacter c = s.player();
        if (c.isDead()) {
            cur = null;
            return;
        }
        Long buff = null;
        synchronized (c) {
            for (ActiveBuff b : c.buffs().values()) {
                if (a != null ? b.buff == a.buff : s.data().buffs().guardian(b.buff) != null) {
                    buff = b.buff;
                    break;
                }
            }
        }
        if (buff == null) {
            cur = null;
            return;
        }
        Active n = a != null ? a : new Active(buff, s.data().buffs().guardian(buff));
        cur = n;
        appear(n, "map " + s.curMap());
    }

    private void appear(Active a, String why) {
        double[] pp = s.playerPos();
        if (pp == null) {
            return;
        }
        a.inst = s.minions().nextInst();
        int level = s.player().level();
        s.send("PcGuardianAppear", GameMessages.guardianAppear(a.inst, a.g.id(), s.playerId(), (int) Math.rint(pp[0]), (int) Math.rint(pp[1]), level),
                String.format("gen(guardian 0x%08X GuardianTable %d L%d: %s - T1 reader form, never captured)", a.inst, a.g.id(), level, why));
    }

    private void remove(String why) {
        Active a = cur;
        if (a == null) {
            return;
        }
        cur = null;
        if (a.inst != 0) {
            s.send("PcZoRemove", GameMessages.zoRemove(a.inst), String.format("gen(guardian 0x%08X removed: %s)", a.inst, why));
        }
    }

    /** the owner's damaging hit on a living monster: the orb's follow-up attack when its period is over. */
    void ownerHit(LiveMonster m) {
        Active a = cur;
        if (a == null || a.inst == 0 || a.g.skill64() == 0 || m.hp <= 0 || s.player().isDead()) {
            return;
        }
        double now = GameSession.now();
        double[] pp = s.playerPos();
        double[] mp = m.position(now);
        if (now < a.ready || pp == null || Math.hypot(mp[0] - pp[0], mp[1] - pp[1]) > REACH) {
            return;
        }
        a.ready = now + a.g.periodMs() / 1000.0;
        long sk = a.g.skill64() & 0xffffffffL;
        int lvl = (int) Math.max(1, a.g.skill64() >>> 32);
        s.quiet("PdSkillCast", GameMessages.skillCast(a.inst, a.g.skill64(), 0xff, new double[] {pp[0] / 4, pp[1] / 4, 0}));
        int gen = s.zoneGen();
        s.after(HIT_DELAY_S, () -> {
            if (s.atZone(gen) && cur == a && m.hp > 0) {
                strike(a, m, sk, lvl);
            }
        });
    }

    private void strike(Active a, LiveMonster m, long sk, int lvl) {
        double[] db = s.data().skills().damageAndBonus(sk, lvl);
        int level = s.player().level();
        double ranged = Double.parseDouble(s.data().combat().presetRow(level).getOrDefault("physRangeDamage", "0"));
        double raw = db == null ? 0 : db[0] * ranged + db[1];
        double f = HitFormula.defenceFactor(level, m.level, s.data().combat().monsterDefense(m.level)[0], 0);
        int dmg = Math.min(m.hp, (int) Math.max(1, Math.rint(raw * f * (1 - VAR + s.rng().nextDouble() * 2 * VAR))));
        m.hp -= dmg;
        s.send("PdStatArchive", StatArchive.hitT3(m.inst, m.hp, dmg, false, a.inst, sk, lvl),
                String.format("gen(guardian 0x%08X skill %d L%d hit 0x%08X -%d -> HP %d/%d, pet T3 form)", a.inst, sk, lvl, m.inst, dmg, m.hp, m.maxHp));
        if (m.hp > 0) {
            SkillHandlers.hitBuffs(s, m, sk, lvl);
        }
        s.monsters().afterDamage(m);
    }
}
