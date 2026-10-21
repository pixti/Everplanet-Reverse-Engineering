package dev.everplanet.server.game;

import dev.everplanet.server.combat.HitFormula;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.BuffData;
import dev.everplanet.server.skill.SkillData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The per-tick part of buffs (BuffTable b21 Periodic, WORK.md 4.71 / 4.72): every b13 ms for b12 ms.
 * <pre>
 * skId       the linked skill hits (46 job skills: 화상 / 출혈 / 점화, 폭탄 explosions, 칼날 폭풍 / 단도 돌리기 / 천둥 갑옷 ...) -
 *            T1 2070013 bleed ticks (219, ~0.5 s) = area hit records, attacker the player, level = the buff level
 * HpDelta    on a monster: damage = |amount| (or % of max HP) + the player's attribute x ratio, T1 DoT record 0x127 kind 9
 *            (70 + 37 ticks); on the player: a heal (은총 300 / 1 s, 신의 축복 1400 once, 생명의 부름 100 %)
 * MpDelta    on the player: MP back
 * Infection  on a monster: each tick, by its chance, the same buff on up to count other monsters within range that lack it
 *            (독화살 전염 100 % / 2.5 m / 2, T3 #293)
 * </pre>
 * Holder = a monster (an attack's attach list) or the player (a self buff). Ticks stop when the element is gone
 * (replaced / detached / expired), the holder dies or the zone changes. Damage numbers beyond the formula reading = GUESS.
 */
final class LinkedBuffs {

    private static final double VAR = 0.15;

    private final GameSession s;

    LinkedBuffs(GameSession s) {
        this.s = s;
    }

    /** a periodic buff landed on a monster; {@code alive} = its element is still the one put on. */
    void onMonster(LiveMonster holder, long buff, BooleanSupplier alive) {
        start(holder, buff, alive);
    }

    /** a periodic buff on the player (BuffCaster / self buff skill). */
    void onPlayer(long buff, long serial) {
        start(null, buff, () -> s.buffs().alive(serial));
    }

    private void start(LiveMonster holder, long buff, BooleanSupplier alive) {
        BuffData.Periodic p = s.data().buffs().periodic(buff);
        if (p == null || (p.hp() == null && p.mp() == null && p.infection() == null && p.skill64() == 0)) {
            return;
        }
        if (holder == null && p.hp() == null && p.mp() == null && p.skill64() == 0) {
            return;
        }
        long interval = Math.max(100, s.data().buffs().intervalMs(buff) > 0 ? s.data().buffs().intervalMs(buff) : 1000);
        long dur = s.data().buffs().durationMs(buff);
        int ticks = (int) Math.max(1, dur > 0 ? dur / interval : 1);
        // T1 2070013: 4 ticks per 2000 / 500 bleed (22 whole runs) - the last one at the expiry instant. Every tick is
        // booked against the start (no drift), 20 ms early, so the last comes before the element's OFF.
        int gen = s.zoneGen();
        boolean[] stopped = {false};
        for (int i = 1; i <= ticks; i++) {
            s.after(i * interval / 1000.0 - 0.02, () -> tick(holder, buff, p, alive, gen, stopped));
        }
    }

    private void tick(LiveMonster holder, long buff, BuffData.Periodic p, BooleanSupplier alive, int gen, boolean[] stopped) {
        if (stopped[0] || !s.atZone(gen) || s.player().isDead() || !alive.getAsBoolean()
                || (holder != null && (holder.hp <= 0 || s.zoneMonsters().get(holder.inst) != holder))) {
            stopped[0] = true;
            return;
        }
        if (holder != null) {
            if (p.hp() != null) {
                dot(holder, buff, p.hp());
            }
            if (p.infection() != null && holder.hp > 0) {
                spread(holder, buff, p.infection());
            }
        } else {
            heal(buff, p);
        }
        if (p.skill64() != 0) {
            linkedHit(holder, buff, p.skill64());
        }
    }

    private double attrPart(BuffData.Delta d) {
        String col = SkillData.attrColumn(d.attr());
        if (col == null) {
            return 0;
        }
        var pc = s.player();
        return s.data().progression().baseAttr(pc.job(), pc.level(), col) * d.attrRatio();
    }

    private void dot(LiveMonster m, long buff, BuffData.Delta d) {
        if (d.amount() > 0) {
            // a positive HpDelta heals (은총 +300 '체력 회복'): a monster's own 회복 1030008 (HP event) - no capture of a
            // monster heal record, nothing generated
            return;
        }
        double raw = (d.percent() ? m.maxHp * Math.abs(d.amount()) / 100.0 : Math.abs(d.amount())) + attrPart(d);
        if (raw <= 0) {
            return;
        }
        double var = 1 - VAR + s.rng().nextDouble() * 2 * VAR;
        int dmg = Math.min(m.hp, (int) Math.max(1, Math.rint(raw * var)));
        m.hp -= dmg;
        s.send("PdStatArchive", StatArchive.dotTickBy(m.inst, m.hp, dmg, s.playerId()),
                String.format("gen(buff %d DoT on 0x%08X -%d -> HP %d/%d, T1 0x127 form)", buff, m.inst, dmg, m.hp, m.maxHp));
        if (m.hp > 0) {
            s.monsters().alert(m);
        }
        s.monsters().afterDamage(m);
    }

    private void spread(LiveMonster holder, long buff, BuffData.Infection inf) {
        if (inf.count() <= 0 || (inf.chance() < 1.0 && s.rng().nextDouble() >= inf.chance())) {
            return;
        }
        double now = GameSession.now();
        double[] c = holder.position(now);
        long group = s.data().buffs().group(buff);
        List<LiveMonster> near = new ArrayList<>();
        for (LiveMonster m : s.zoneMonsters().values()) {
            double[] q = m.position(now);
            if (m != holder && m.hp > 0 && !m.debuffs.containsKey(group) && Math.hypot(q[0] - c[0], q[1] - c[1]) <= inf.range() * 4) {
                near.add(m);
            }
        }
        near.sort(Comparator.comparingDouble(m -> Math.hypot(m.position(now)[0] - c[0], m.position(now)[1] - c[1])));
        for (LiveMonster m : near.subList(0, Math.min(near.size(), inf.count()))) {
            SkillHandlers.debuffs(s, m, 0, List.of(new SkillData.HitBuff(buff, 1.0)));
        }
    }

    private void heal(long buff, BuffData.Periodic p) {
        var m = s.vitals().statMax();
        int hp = p.hp() == null ? 0 : healAmount(p.hp(), m.hp());
        int mp = p.mp() == null ? 0 : healAmount(p.mp(), m.mp());
        if (hp <= 0 && mp <= 0) {
            return;                                        // a damage delta on the player: never from the player's own skill
        }
        int[] now = s.vitals().restore(Math.max(0, hp), Math.max(0, mp));
        s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), hp > 0 ? now[0] : null, mp > 0 ? now[1] : null, null),
                String.format("gen(buff %d tick: HP +%d MP +%d -> %d / %d)", buff, Math.max(0, hp), Math.max(0, mp), now[0], now[1]));
    }

    private int healAmount(BuffData.Delta d, Integer max) {
        double v = (d.percent() ? (max == null ? 0 : max) * d.amount() / 100.0 : d.amount()) + attrPart(d);
        return (int) Math.rint(v);
    }

    private void linkedHit(LiveMonster holder, long buff, long s64) {
        long sk = s64 & 0xffffffffL;
        int lvl = (int) Math.max(1, s64 >>> 32);
        SkillData.DamageTerms t = s.data().skills().damageTerms(sk, lvl);
        if (t == null) {
            return;
        }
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
                double[] q = m.position(now);
                if (m != holder && m.hp > 0 && Math.hypot(q[0] - c[0], q[1] - c[1]) <= rad) {
                    near.add(m);
                }
            }
            near.sort(Comparator.comparingDouble(m -> Math.hypot(m.position(now)[0] - c[0], m.position(now)[1] - c[1])));
            int max = s.data().skills().maxTargets(sk);
            targets.addAll(near.subList(0, Math.min(near.size(), Math.max(0, max - targets.size()))));
        }
        double raw = SkillHandlers.termsDamage(s, t);
        long pid = s.playerId();
        for (LiveMonster m : targets) {
            if (m.hp <= 0) {
                continue;
            }
            int ml = m.level <= 0 ? 1 : m.level;
            double[] def = s.data().combat().monsterDefense(ml);
            double var = 1 - VAR + s.rng().nextDouble() * 2 * VAR;
            int dmg = Math.min(m.hp, (int) Math.max(1, raw * HitFormula.defenceFactor(s.player().level(), ml, def[0], def[1]) * var));
            m.hp -= dmg;
            s.send("PdStatArchive", StatArchive.areaHit(m.inst, m.hp, dmg, pid, sk, lvl),
                    String.format("gen(buff %d: linked skill %d L%d hit 0x%08X -%d -> HP %d/%d, T1 tick form)", buff, sk, lvl, m.inst, dmg, m.hp, m.maxHp));
            if (m.hp > 0) {
                s.monsters().alert(m);
            }
            s.monsters().afterDamage(m);       // not afterHit: a tick wears no weapon
        }
    }
}
