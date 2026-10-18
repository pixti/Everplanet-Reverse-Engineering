package dev.everplanet.server.game;

import dev.everplanet.server.combat.HitFormula;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.SkillData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Buffs that run a linked skill (BuffTable b21 [8, skill u64], 46 job skills: 화상 / 출혈 / 점화 burns and bleeds, 폭탄
 * explosions, 칼날 폭풍 / 단도 돌리기 / 천둥 갑옷 around the caster, 덩굴 묶기 ...): every b13 ms for b12 ms the server hits
 * with the linked skill. T1 official captures: 2070013 '뱀파이어 출혈에 의한 공격' 219 ticks, ~0.5 s apart (b13 500), each an
 * area hit record [target][HP][0][103][2][-dmg][0][1][2][u16 dmg][attacker = player][0][skill][level = buff level][ff].
 * <pre>
 * holder   a monster (attach list of an attack) -> it is hit, plus the monsters within the linked skill's [6, radius]
 *          when it has one; the player (a self buff) -> the monsters within the radius around the player
 * damage   weapon x bit 0 + attribute x bit 4 + bonus of the linked skill (SkillHandlers.termsDamage) x the area defence
 *          factor x (1 +- 0.15); GUESS beyond the formula reading (T3 #327 '시전자 공식으로 보유자를 타격')
 * </pre>
 * Ticks stop when the element is gone (replaced / detached / expired), the holder dies or the zone changes.
 */
final class LinkedBuffs {

    private static final double VAR = 0.15;

    private final GameSession s;

    LinkedBuffs(GameSession s) {
        this.s = s;
    }

    /** a linked buff landed on a monster; {@code alive} = its element is still the one put on. */
    void onMonster(LiveMonster holder, long buff, BooleanSupplier alive) {
        start(holder, buff, alive);
    }

    /** a linked buff on the player (BuffCaster / self buff skill). */
    void onPlayer(long buff, long serial) {
        start(null, buff, () -> s.buffs().alive(serial));
    }

    private void start(LiveMonster holder, long buff, BooleanSupplier alive) {
        long s64 = s.data().buffs().linkedSkill(buff);
        if (s64 == 0 || s.data().skills().damageTerms(s64 & 0xffffffffL, (int) Math.max(1, s64 >>> 32)) == null) {
            return;
        }
        long interval = Math.max(100, s.data().buffs().row(buff).path("b13").asLong(1000));
        long dur = s.data().buffs().durationMs(buff);
        int ticks = (int) Math.max(1, dur > 0 ? dur / interval : 1);
        int gen = s.zoneGen();
        tick(holder, buff, s64, alive, interval, ticks, gen);
    }

    private void tick(LiveMonster holder, long buff, long s64, BooleanSupplier alive, long interval, int left, int gen) {
        s.after(interval / 1000.0, () -> {
            if (!s.atZone(gen) || s.player().isDead() || !alive.getAsBoolean() || (holder != null && (holder.hp <= 0 || s.zoneMonsters().get(holder.inst) != holder))) {
                return;
            }
            hit(holder, buff, s64);
            if (left > 1) {
                tick(holder, buff, s64, alive, interval, left - 1, gen);
            }
        });
    }

    private void hit(LiveMonster holder, long buff, long s64) {
        long sk = s64 & 0xffffffffL;
        int lvl = (int) Math.max(1, s64 >>> 32);
        double now = GameSession.now();
        double[] c = holder != null ? holder.position(now) : s.playerPos();
        if (c == null) {
            return;
        }
        double rad = s.data().skills().shapeRadius(sk);
        List<LiveMonster> targets = new ArrayList<>();
        if (holder != null) {
            targets.add(holder);
        }
        if (rad > 0) {
            List<LiveMonster> near = new ArrayList<>();
            for (LiveMonster m : s.zoneMonsters().values()) {
                double[] p = m.position(now);
                if (m != holder && m.hp > 0 && Math.hypot(p[0] - c[0], p[1] - c[1]) <= rad) {
                    near.add(m);
                }
            }
            near.sort(Comparator.comparingDouble(m -> Math.hypot(m.position(now)[0] - c[0], m.position(now)[1] - c[1])));
            int max = s.data().skills().maxTargets(sk);
            targets.addAll(near.subList(0, Math.min(near.size(), Math.max(0, max - targets.size()))));
        }
        SkillData.DamageTerms t = s.data().skills().damageTerms(sk, lvl);
        double raw = SkillHandlers.termsDamage(s, t);
        long pid = s.playerId();
        for (LiveMonster m : targets) {
            if (m.hp <= 0) {
                continue;
            }
            int ml = m.level <= 0 ? 1 : m.level;
            double[] def = s.data().combat().monsterDefense(ml);
            double var = 1 - VAR + s.rng().nextDouble() * 2 * VAR;
            int dmg = (int) Math.max(1, raw * HitFormula.defenceFactor(s.player().level(), ml, def[0], def[1]) * var);
            dmg = Math.min(m.hp, dmg);
            m.hp -= dmg;
            s.send("PdStatArchive", StatArchive.areaHit(m.inst, m.hp, dmg, pid, sk, lvl),
                    String.format("gen(linked buff %d: skill %d L%d hit 0x%08X -%d -> HP %d/%d, T1 tick form)", buff, sk, lvl, m.inst, dmg, m.hp, m.maxHp));
            if (m.hp > 0) {
                s.monsters().alert(m);
            }
            s.monsters().afterDamage(m);       // not afterHit: a tick wears no weapon
        }
    }
}
