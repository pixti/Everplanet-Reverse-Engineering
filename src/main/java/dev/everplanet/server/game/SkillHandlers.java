package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.combat.HitFormula;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.protocol.StatArchiveParser;
import dev.everplanet.server.skill.BuffData;
import dev.everplanet.server.skill.SkillData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Skills (Python reference ep_server.Conn: on_PuCharUseSkill_Dd / AreaEvent / Teleport / Buff / BuffDetach / Heal,
 * on_PuCharDetachBuff, _skill_mp, _fp_gain, _area_hits).
 *
 * <pre>
 * Dd        the client computes the damage; per target archive [15 B mask][0][target][u32][u32][u8][vint HP delta]...
 *           -> PdStatArchive [mask byte0 |= 2][..][vint new HP][rest of the archive] (T1 18 byte-identical);
 *           death -> PdIntelChangeState 8, PcZoRemove 1.5-2.8 s later, respawn after the point's regenTime
 * AreaEvent the SERVER judges the hit (T1 +32 ms, 51 B record): cooldown archive + PdSkillCast + PdAreaEventCreate /
 *           Move, area removed after 1.66 s
 * MP        SkillTable level entry cost type 4 (T1: 2150004 L1 1, 2150003 L1..3 1/2/3)
 * </pre>
 */
public final class SkillHandlers {

    private static final double AREA_EVENT_LIFE_S = 1.66;
    private static final int AREA_EVENT_N = 3;
    private static final double AREA_VAR = 0.15;
    /** server area damage calibration until the first client Dd hit (L48 hammer swing 2160002 L15: 292..433 observed). */
    private static final double DD_CALIB_DEFAULT = 0.35;
    private static final double HOT_TICK_S = 1.0;
    private static final int MAIN_WEAPON_SLOT = 16;
    private static final int SUB_WEAPON_SLOT = 17;
    private static final int FP_MAX = 800;

    public void register(MessageDispatcher d) {
        d.register("PuCharUseSkill_Dd", (c, b) -> dd(c.game(), b))
                .register("PuCharUseSkill_AreaEvent", (c, b) -> areaEvent(c.game(), b))
                .register("PuCharUseSkill_Teleport", (c, b) -> teleport(c.game(), b))
                .register("PuCharUseSkill_Buff", (c, b) -> buff(c.game(), b))
                .register("PuCharUseSkill_BuffDetach", (c, b) -> buffDetach(c.game(), b))
                .register("PuCharUseSkill_ForceMove", (c, b) -> forceMove(c.game(), b))
                .register("PuCharUseSkill_Drain", (c, b) -> acknowledge(c.game(), b, "Drain"))
                .register("PuCharUseSkill_PlayWith", (c, b) -> {
                    acknowledge(c.game(), b, "PlayWith");
                    PetHandlers.playWith(c.game(), b);
                })
                .register("PuCharUseSkill_SimpleHandler", (c, b) -> c.game().minions().summon(b))
                .register("PuCharUseSkill_MinionCommand", (c, b) -> c.game().minions().command(b))
                .register("PuCharUseSkill_Decoy", (c, b) -> c.game().minions().decoy(b))
                .register("PuCharUseSkill_Heal", (c, b) -> heal(c.game(), b))
                .register("PuCharUseSkill_CreateItem", (c, b) -> createItem(c.game(), b))
                .register("PuCharDetachBuff", (c, b) -> {
                    if (b.length >= 8) {
                        c.game().buffs().detachRequest(new PacketReader(b, 4).u32());
                    }
                });
    }

    // ---- Dd hits (client-computed damage) ---------------------------------------------------------------------------------

    /** Dd 0x611b90 / ForceMove 0x611a70 / Buff 0x6114c0 (K writers): the offset of the u32 target archive count. */
    static final int DD_COUNT_AT = 38;
    static final int FORCE_MOVE_COUNT_AT = 21;
    static final int BUFF_COUNT_AT = 20;

    /**
     * one target archive of a skill request: its bytes and their parse (offsets relative to {@code arc}). {@link #id} =
     * the entity id (bit 81, null = no target), {@link #delta} = the hit element's flags-2 vint (the HP change the
     * client computed; 0 when the element or the value is absent, e.g. Buff flags 0x41).
     */
    record Target(byte[] arc, StatArchiveParser.Parsed p) {
        Long id() {
            return p.entityId();
        }

        int delta() {
            return p.hit() == null || p.hit().v2() == null ? 0 : p.hit().v2();
        }
    }

    /**
     * the per-target archives of a skill request (Dd {@link #DD_COUNT_AT}, ForceMove {@link #FORCE_MOVE_COUNT_AT}, Buff
     * {@link #BUFF_COUNT_AT}): [u32 n] (K list 0x61d4f0 / 0x61d360), n archives parsed by the K grammar (reader 0x57ce80),
     * then the request's last u8; [] for a swing without a target. Throws {@link StatArchiveParser.FormatException}.
     */
    static List<Target> archives(byte[] req, int countAt) {
        List<Target> out = new ArrayList<>();
        for (StatArchiveParser.Parsed p : StatArchiveParser.parseList(req, countAt, 1)) {
            byte[] arc = p.slice(req);
            out.add(new Target(arc, StatArchiveParser.parse(arc, 0)));
        }
        return out;
    }

    /** {@link #archives}, or null after a log line when the request's archives are not in the K layout (nothing guessed). */
    private static List<Target> archives(GameSession s, byte[] req, int countAt, String kind) {
        try {
            return archives(req, countAt);
        } catch (StatArchiveParser.FormatException e) {
            s.log(kind + " request (" + req.length + " B): target archives not in the K layout - " + e.getMessage() + "; targets not processed");
            return null;
        }
    }

    void dd(GameSession s, byte[] body) {
        s.buffs().autoDismount("attack (PuCharUseSkill_Dd)");
        List<Target> parsed = archives(s, body, DD_COUNT_AT, "Dd");
        List<Target> arcs = parsed == null ? List.of() : parsed;      // malformed: handled as a swing without a target
        if (!arcs.isEmpty()) {
            if (s.player().isDead()) {           // T1: a dead player's client sent no attack (2/2)
                s.vitals().deadDesync("attack");
            } else {
                for (Target t : arcs) {
                    hit(s, body, t);
                }
            }
        }
        skillMp(s, body, "Dd");
        if (!arcs.isEmpty() && !s.player().isDead() && body.length >= 8) {
            long sk = new PacketReader(body, 4).u32();
            int lv = s.player().skillLevel(sk);
            fpGain(s, sk, lv == 0 ? 1 : lv, "Dd hit");
        }
    }

    private void hit(GameSession s, byte[] body, Target t) {
        if (t.id() == null) {
            s.log("Dd archive without a target id (mask bit 81) - not answered");
            return;
        }
        long tgt = t.id();
        byte[] arc = t.arc();
        if (s.breakables().containsKey(tgt)) {
            calibrate(s, body, null, -t.delta());
            s.reactors().breakableHit(tgt, arc);
            return;
        }
        LiveMonster m = s.zoneMonsters().get(tgt);
        if (m == null) {
            s.log(String.format("Dd target 0x%08X: not a monster of the current zone - not answered", tgt));
            return;
        }
        if (m.hp <= 0) {
            s.log(String.format("Dd target 0x%08X already dead - not answered", tgt));
            return;
        }
        int dlt = t.delta();
        calibrate(s, body, m, -dlt);
        m.hp = Math.max(0, m.hp + dlt);
        double[] from = null;
        if (body.length >= 26) {
            PacketReader r = new PacketReader(body, 22);                 // Dd: the attacker position at the hit
            from = new double[] {r.u16(), r.u16()};
        }
        if (from != null && s.options().monsterMove()) {
            s.setPlayerPos(from);
            snapToHit(s, m, from, new PacketReader(body, 4).u32());
        }
        // a pushing skill (SrForceMove 1 in its SrDamage) moves a monster it hurt and that survives (4.50)
        double push = m.hp > 0 && dlt < 0 && body.length >= 12 && s.options().monsterMove() && !s.data().combat().ponderous(m.monsterId)
                ? s.data().skills().hitKnockback(new PacketReader(body, 4).u32(), (int) Math.max(1, new PacketReader(body, 8).u32())) : 0;
        if (push > 0) {
            int[] k = s.monsters().knockback(m, from, push);
            s.send("PdStatArchive", StatArchive.ddHit(arc, m.hp, k[0], push, k[1]), String.format(
                    "gen(combat hit 0x%08X %d delta %d -> HP %d/%d, knockback %.1f dir %d seq %d)", tgt, m.monsterId, dlt, m.hp, m.maxHp, push, k[0], k[1]));
        } else {
            s.send("PdStatArchive", StatArchive.ddHit(arc, m.hp), String.format("gen(combat hit 0x%08X %d delta %d -> HP %d/%d, field[10] echoed)",
                    tgt, m.monsterId, dlt, m.hp, m.maxHp));
        }
        if (dlt < 0) {
            shockHits(s, m);                 // debuffs already on count this hit; the ones it puts on count from the next
        }
        if (m.hp > 0 && body.length >= 12) {
            long sk64 = new PacketReader(body, 4).u64();
            hitBuffs(s, m, sk64 & 0xffffffffL, (int) Math.max(1, sk64 >>> 32));
        }
        if (dlt < 0) {
            hitProcs(s, m);
        }
        s.monsters().afterHit(m);
    }

    /**
     * client evidence for the monster's position: the K client hit it from {@code from} (Dd attacker position) with a skill of
     * target range R (SkillTable b17 [10, n, flags, min, max], metres; 3 m when absent), so it stood within ~R of the player
     * on screen. A server position farther than R + 1.5 m is drift (K 2026-11-02: deaths at 20~60 packet units, drops away
     * from the body, the next chase starting from the server spot = visible teleport) -> the server monster is placed on the
     * player -> server-position line at distance R. No message: the client already draws it there.
     */
    private static void snapToHit(GameSession s, LiveMonster m, double[] from, long skill) {
        var ms = s.data().skills().monsterSkill(skill);
        double reach = (ms != null && ms.maxRange() > 0 ? ms.maxRange() : 3.0) * 4;
        double now = GameSession.now();
        double[] p = m.position(now);
        double dx = p[0] - from[0];
        double dy = p[1] - from[1];
        double d = Math.hypot(dx, dy);
        if (d <= reach + 6 || m.homing != null) {        // a homing chase already follows the player's live position
            return;
        }
        m.settle(now);
        m.pos = new double[] {Math.rint(from[0] + dx / d * reach), Math.rint(from[1] + dy / d * reach)};
        s.log(String.format("SNAP 0x%08X server pos (%.0f,%.0f) was %.1f from the attacker (%.0f,%.0f), skill %d reach %.1f -> (%.0f,%.0f)",
                m.inst, p[0], p[1], d, from[0], from[1], skill, reach, m.pos[0], m.pos[1]));
    }

    /**
     * the player's on-hit buffs (BuffData.onHit) after a damaging hit: chance rolled per buff, the linked buff's skill
     * runs - a caster buff (SrBuff first value 4: 정의 -> 용감무쌍, 신궁, 천하명궁, 결전) goes on the player when it is not on
     * already (stacks are not modelled), a damage skill (염화 2070005 / 뇌격 2070006 '자신과 주변의 최대 N명에게 피해')
     * hits the struck monster and the ones around it with the server area model. Never captured - T3 #325 / #339
     * describe the same rules (WORK.md 4.56).
     */
    static void hitProcs(GameSession s, LiveMonster m) {
        PlayerCharacter pc = s.player();
        List<Long> active = new ArrayList<>();
        synchronized (pc) {
            pc.buffs().values().forEach(b -> active.add(b.buff));
        }
        for (long buff : active) {
            BuffData.OnHit oh = s.data().buffs().onHit(buff);
            if (oh == null || (oh.chance() < 1.0 && s.rng().nextDouble() >= oh.chance())) {
                continue;
            }
            long s64 = s.data().buffs().linkedSkill(oh.linkedBuff());
            if (s64 == 0) {
                continue;
            }
            long ls = s64 & 0xffffffffL;
            int lv = (int) Math.max(1, s64 >>> 32);
            Long cb = s.data().skills().casterBuff(ls, lv);
            if (cb != null) {
                if (s.buffs().ofGroup(s.data().buffs().group(cb)) == null) {
                    s.buffs().on(cb, "on-hit buff " + buff + " -> linked skill " + ls);
                }
                continue;
            }
            procDamage(s, m, buff, ls, lv);
        }
    }

    /** attribute ids of buff / heal records: 74 = 힘 (번개 방패 text), 75 = 지능 (평온 text). */
    private static String attrName(int attr) {
        return switch (attr) {
            case 74 -> "str";
            case 75 -> "itl";
            default -> null;
        };
    }

    /**
     * a monster's damaging hit landed on the player: buffs with a taken-hit part (BuffData.taken) - reflection back
     * onto the monster (base attribute x ratio, truncated, T3 #156; or the damage x ratio) as a hit record of the buff's
     * source skill, and a buff put on the player by chance (극기 -> 1060479, when not on already). Never captured;
     * WORK.md 4.57.
     */
    static void takenHit(GameSession s, LiveMonster m, int dmg) {
        PlayerCharacter pc = s.player();
        if (dmg <= 0 || pc.isDead()) {
            return;
        }
        List<Long> active = new ArrayList<>();
        synchronized (pc) {
            pc.buffs().values().forEach(b -> active.add(b.buff));
        }
        for (long buff : active) {
            BuffData.Taken t = s.data().buffs().taken(buff);
            if (t == null) {
                continue;
            }
            if ((t.reflect() > 0 || t.reflectDamage() != 0) && m.hp > 0) {
                String an = attrName(t.attr());
                int amount = t.reflectDamage() != 0 ? (int) Math.abs(t.reflectDamage())
                        : (int) Math.floor(an != null ? Attributes.value(s, an) * t.reflect() : dmg * t.reflect());
                if (amount > 0) {
                    amount = Math.min(m.hp, amount);
                    m.hp -= amount;
                    long src = s.data().skills().sourceSkill(buff);
                    s.send("PdStatArchive", StatArchive.areaHit(m.inst, m.hp, amount, s.playerId(), src & 0xffffffffL, (int) Math.max(1, src >>> 32)),
                            String.format("gen(buff %d reflects %d onto 0x%08X -> HP %d/%d (%s x %.2f) - GUESS)", buff, amount, m.inst, m.hp, m.maxHp,
                                    an != null ? an : "damage " + dmg, t.reflect()));
                    s.monsters().afterHit(m);
                }
            }
            if (t.buff() != 0 && (t.chance() >= 1.0 || s.rng().nextDouble() < t.chance())
                    && s.buffs().ofGroup(s.data().buffs().group(t.buff())) == null) {
                s.buffs().on(t.buff(), "taken-hit buff of " + buff);
            }
        }
    }

    private static void procDamage(GameSession s, LiveMonster center, long buff, long sk, int lvl) {
        Double base0 = skillBase(s, sk, lvl);
        if (base0 == null) {
            return;
        }
        double now = GameSession.now();
        double[] c = center.position(now);
        double rad = s.data().skills().castRadius(sk, lvl);
        List<LiveMonster> near = new ArrayList<>();
        for (LiveMonster m : s.zoneMonsters().values()) {
            double[] p = m.position(now);
            if ((m == center || m.hp > 0) && Math.hypot(p[0] - c[0], p[1] - c[1]) <= rad) {
                near.add(m);
            }
        }
        near.sort(Comparator.comparingDouble(m -> Math.hypot(m.position(now)[0] - c[0], m.position(now)[1] - c[1])));
        double k = calib(s);
        long pid = s.playerId();
        for (LiveMonster m : near.subList(0, Math.min(near.size(), s.data().skills().maxTargets(sk)))) {
            if (m.hp <= 0) {
                continue;
            }
            int ml = m.level <= 0 ? 1 : m.level;
            double[] def = s.data().combat().monsterDefense(ml);
            double var = 1 - AREA_VAR + s.rng().nextDouble() * 2 * AREA_VAR;
            int dmg = (int) Math.max(1, base0 * k * HitFormula.defenceFactor(s.player().level(), ml, def[0], def[1]) * var);
            m.hp = Math.max(0, m.hp - dmg);
            s.send("PdStatArchive", StatArchive.areaHit(m.inst, m.hp, dmg, pid, sk, lvl),
                    String.format("gen(on-hit buff %d: linked skill %d L%d hit 0x%08X -%d -> HP %d/%d - GUESS)", buff, sk, lvl, m.inst, dmg, m.hp, m.maxHp));
            if (m != center) {
                s.monsters().afterHit(m);
            }
        }
    }

    /**
     * the attack's SrBuff (SrDamage nested) lands on the hit monster: buff element ON on the monster, OFF after the
     * BuffTable duration (T3: 2030004 '1021011' element on the monster after the hit record). The buff's effect on the
     * monster AI (stun, slow) is not modelled.
     */
    static void hitBuffs(GameSession s, LiveMonster m, long skill, int level) {
        applyBuffSet(s, m, skill, s.data().skills().hitBuffSet(skill, level));
    }

    /**
     * an SrBuff record on one target (WORK.md 4.70): BuffAttach -> the monster (chance rolled), BuffDetach -> those buffs
     * leave the monster, BuffCaster -> the player (검기 1060226 '치명타율 1% 증가', 방패 치기 '방어력 증가', 휘둘러 치기 '숨 고르기').
     * Before 4.70 every SrBuff of an attack landed on the monster, the caster buffs included.
     */
    static void applyBuffSet(GameSession s, LiveMonster m, long skill, SkillData.BuffSet set) {
        if (m != null && m.hp > 0) {
            debuffs(s, m, skill, set.attach());
            for (long d : set.detach()) {
                undebuff(s, m, d, "skill " + skill + " BuffDetach");
            }
        }
        casterBuffs(s, skill, set.caster());
    }

    /** BuffCaster entries: on the player (chance rolled). */
    static void casterBuffs(GameSession s, long skill, List<SkillData.HitBuff> list) {
        for (SkillData.HitBuff hb : list) {
            if (hb.chance() < 1.0 && s.rng().nextDouble() >= hb.chance()) {
                continue;
            }
            s.buffs().on(hb.buff(), "skill " + skill + " BuffCaster");
        }
    }

    /**
     * buff elements ON on a monster (chance rolled), their AI effect, OFF after the BuffTable duration. A buff of a group
     * the monster already carries replaces it (element OFF first, like the player's buffs - no duplicate icons).
     */
    static void debuffs(GameSession s, LiveMonster m, long skill, List<SkillData.HitBuff> list) {
        for (SkillData.HitBuff hb : list) {
            if (hb.chance() < 1.0 && s.rng().nextDouble() >= hb.chance()) {
                continue;
            }
            long group = s.data().buffs().group(hb.buff());
            long[] old = m.debuffs.get(group);
            if (old != null) {
                s.send("PdStatArchive", StatArchive.buff(m.inst, old[0], old[1], false, 0),
                        String.format("gen(debuff %d OFF on monster 0x%08X: replaced by %d)", old[1], m.inst, hb.buff()));
            }
            long serial = s.player().nextBuffSerial();
            m.debuffs.put(group, new long[] {serial, hb.buff()});
            BuffData.Taken shock = s.data().buffs().taken(hb.buff());
            if (shock != null && shock.hit() != null) {
                m.shockLeft.put(group, shock.count() > 0 ? shock.count() : Integer.MAX_VALUE);
            } else {
                m.shockLeft.remove(group);
            }
            s.send("PdStatArchive", StatArchive.buff(m.inst, serial, hb.buff(), true, s.ctx().clock().tickMs()),
                    String.format("gen(skill %d debuff %d ON on monster 0x%08X, chance %.2f, T3 form)", skill, hb.buff(), m.inst, hb.chance()));
            long dur = s.data().buffs().durationMs(hb.buff());
            s.monsters().debuff(m, hb.buff(), dur);
            s.linkedBuffs().onMonster(m, hb.buff(), () -> {
                long[] cur = m.debuffs.get(group);
                return cur != null && cur[0] == serial;
            });
            int gen = s.zoneGen();
            if (dur > 0) {
                s.after(dur / 1000.0, () -> {
                    long[] cur = m.debuffs.get(group);
                    if (cur == null || cur[0] != serial) {
                        return;
                    }
                    m.debuffs.remove(group);
                    if (s.atZone(gen) && m.hp > 0 && s.zoneMonsters().get(m.inst) == m) {
                        s.send("PdStatArchive", StatArchive.buff(m.inst, serial, hb.buff(), false, 0),
                                String.format("gen(debuff %d OFF on monster 0x%08X: %d ms over)", hb.buff(), m.inst, dur));
                    }
                });
            }
        }
    }

    /**
     * the player hit a monster carrying 쇼크-like debuffs (BuffTable b22 HpDelta, 88 rows: '{deCount}회에 걸쳐 공격을 받을
     * 때마다 {deHp}의 추가 피해'): each takes its extra damage (|amount| + the player's attribute x ratio) as a T1 0x127
     * DoT record and counts one hit; the last hit takes the element off. WORK.md 4.73.
     */
    static void shockHits(GameSession s, LiveMonster m) {
        if (m.shockLeft.isEmpty() || m.hp <= 0) {
            return;
        }
        var pc = s.player();
        for (Long group : new ArrayList<>(m.shockLeft.keySet())) {
            long[] cur = m.debuffs.get(group);
            if (cur == null) {
                m.shockLeft.remove(group);
                continue;
            }
            BuffData.Taken t = s.data().buffs().taken(cur[1]);
            if (t == null || t.hit() == null) {
                continue;
            }
            String col = SkillData.attrColumn(t.hit().attr());
            double raw = (t.hit().percent() ? m.maxHp * Math.abs(t.hit().amount()) / 100.0 : Math.abs(t.hit().amount()))
                    + (col == null ? 0 : Attributes.value(s, col) * t.hit().attrRatio());
            int dmg = Math.min(m.hp, (int) Math.max(1, Math.rint(raw)));
            m.hp -= dmg;
            s.send("PdStatArchive", StatArchive.dotTickBy(m.inst, m.hp, dmg, s.playerId()),
                    String.format("gen(debuff %d extra hit damage on 0x%08X -%d -> HP %d/%d)", cur[1], m.inst, dmg, m.hp, m.maxHp));
            int left = m.shockLeft.get(group) - 1;
            if (left <= 0) {
                undebuff(s, m, cur[1], "hits used up");
                m.shockLeft.remove(group);
            } else {
                m.shockLeft.put(group, left);
            }
            if (m.hp <= 0) {
                break;
            }
        }
    }

    /** BuffDetach: the monster's element of that buff (its group) goes OFF and its stun / hold / slow ends. */
    static void undebuff(GameSession s, LiveMonster m, long buff, String why) {
        long group = s.data().buffs().group(buff);
        long[] cur = m.debuffs.remove(group);
        if (cur == null) {
            return;
        }
        s.send("PdStatArchive", StatArchive.buff(m.inst, cur[0], cur[1], false, 0), String.format("gen(debuff %d OFF on monster 0x%08X: %s)", cur[1], m.inst, why));
        BuffData.Control c = s.data().buffs().control(cur[1]);
        if (c.any()) {
            double now = GameSession.now();
            if (c.noMove()) {
                m.holdUntil = Math.min(m.holdUntil, now);
            }
            if (c.noAct()) {
                m.stunUntil = Math.min(m.stunUntil, now);
            }
            if (c.moveFactor() < 1.0) {
                m.slowUntil = Math.min(m.slowUntil, now);
            }
        }
    }

    // ---- pull skills (PuCharUseSkill_ForceMove) ------------------------------------------------------------------------

    /**
     * PuCharUseSkill_ForceMove [skill64][tick][u8][u16 x][u16 y][n][per-target archives] - the client's sender T1
     * 0x45b060 builds the archives like a Dd's (target, byte12 0x20 hit ms staggered over a ±90° fan, hit element
     * flags 1|0x40). Never captured (T1/T2/T3). GUESS (WORK.md 4.53): answered like a Dd - each archive echoed with the
     * monster's HP and the knockback tail of 4.50 pointing at the caster, distance = how far the monster is beyond the
     * SrForceMove stop distance; the skill's own SrBuff list (stun / taunt / slow) lands on each target; bosses (rank
     * 4 / 5, '보스급 몬스터에게는 통하지 않습니다') are not moved. Then the cast answer of other uncaptured kinds.
     */
    void forceMove(GameSession s, byte[] body) {
        if (body.length < 25 || s.player().isDead()) {
            acknowledge(s, body, "ForceMove");
            return;
        }
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        double[] pull = s.data().skills().pull(sk, lvl);
        List<Target> parsed = archives(s, body, FORCE_MOVE_COUNT_AT, "ForceMove");
        List<Target> arcs = parsed == null ? List.of() : parsed;
        PacketReader r = new PacketReader(body, 17);
        double[] from = {r.u16(), r.u16()};
        SkillData.BuffSet buffs = s.data().skills().skillBuffSet(sk, lvl);
        for (Target t : arcs) {
            if (t.id() == null) {
                s.log("ForceMove archive without a target id (mask bit 81) - not answered");
                continue;
            }
            long tgt = t.id();
            byte[] arc = t.arc();
            LiveMonster m = s.zoneMonsters().get(tgt);
            if (m == null || m.hp <= 0) {
                s.log(String.format("ForceMove target 0x%08X: no living monster of the current zone - not answered", tgt));
                continue;
            }
            // the four pull skills carry no SrDamage: the HP stays (the element's value field is not trusted here)
            double[] at = m.position(GameSession.now());
            double dist = pull == null ? 0 : Math.hypot(at[0] - from[0], at[1] - from[1]) / 4 - pull[0];
            boolean boss = m.rank() >= 4 || s.data().combat().ponderous(m.monsterId);
            if (m.hp > 0 && dist > 0.25 && !boss && s.options().monsterMove()) {
                int[] k = s.monsters().pull(m, from, dist);
                s.send("PdStatArchive", StatArchive.ddHit(arc, m.hp, k[0], dist, k[1]), String.format(
                        "gen(pull skill %d L%d 0x%08X %d -> HP %d, pulled %.1f m dir %d seq %d - GUESS form)", sk, lvl, tgt, m.monsterId, m.hp, dist, k[0], k[1]));
            } else {
                s.send("PdStatArchive", StatArchive.ddHit(arc, m.hp), String.format("gen(pull skill %d L%d 0x%08X %d -> HP %d, not moved (%s) - GUESS form)",
                        sk, lvl, tgt, m.monsterId, m.hp, boss ? "boss" : dist <= 0.25 ? "already near" : "no move"));
            }
            if (m.hp > 0) {
                applyBuffSet(s, m, sk, new SkillData.BuffSet(buffs.attach(), buffs.detach(), List.of()));
            }
            s.monsters().afterHit(m);
        }
        casterBuffs(s, sk, buffs.caster());
        acknowledge(s, body, "ForceMove");
    }

    // ---- area skills (server-judged) -------------------------------------------------------------------------------------

    /** observed / model of a client-computed Dd hit: calibrates the server's area damage (median of the last 40). */
    private void calibrate(GameSession s, byte[] body, LiveMonster m, int dmg) {
        if (body.length < 12 || dmg <= 0) {
            return;
        }
        long sk = new PacketReader(body, 4).u64();
        Double base = skillBase(s, sk & 0xffffffffL, (int) Math.max(1, sk >>> 32));
        if (base == null || base == 0) {
            return;
        }
        if (m != null) {
            double[] def = s.data().combat().monsterDefense(m.level <= 0 ? 1 : m.level);
            base *= HitFormula.defenceFactor(s.player().level(), m.level <= 0 ? 1 : m.level, def[0], def[1]);
        }
        List<Double> calib = s.ddCalibration();
        calib.add(dmg / base);
        while (calib.size() > 40) {
            calib.remove(0);
        }
    }

    private static double calib(GameSession s) {
        if (s.ddCalibration().isEmpty()) {
            return DD_CALIB_DEFAULT;
        }
        List<Double> c = new ArrayList<>(s.ddCalibration());
        c.sort(null);
        return c.get(c.size() / 2);
    }

    /** (weapon attack + base x r) x physMeleeDamage x 0.01 x d - the client formula before defence (LIKELY). */
    private static Double skillBase(GameSession s, long skill, int level) {
        SkillData.DamageTerms t = s.data().skills().damageTerms(skill, level);
        if (t == null) {
            return null;
        }
        double v = termsDamage(s, t);
        return v > 0 ? v : null;
    }

    /**
     * weapon x bit 0 + attribute (bit 3) x bit 4 + bonus - the reading of SrDamage the skill texts give (WORK.md 4.71).
     * Weapon attack = {@link #weaponAttack}, the attribute = {@link Attributes}
     * (the client's reported sum).
     */
    static double termsDamage(GameSession s, SkillData.DamageTerms t) {
        String col = SkillData.attrColumn(t.attr());
        double attr = col == null ? 0 : Attributes.value(s, col);
        return t.weapon() * weaponAttack(s) + attr * t.attrRatio() + t.bonus();
    }

    /**
     * mainWeaponDps + subWeaponDps of the worn weapons, the original formula's input (0xa030f0), from the ItemTable; the
     * ItemStatCalcDb estimate of the level without a weapon. Enhancement and presets are not in it: their rule is UNKNOWN.
     */
    static double weaponAttack(GameSession s) {
        var inv = s.player().inventory();
        Long main = inv.itemAt(MAIN_WEAPON_SLOT);
        Long sub = inv.itemAt(SUB_WEAPON_SLOT);
        Double m = main == null ? null : s.data().items().baseStat(main, ItemData.STAT_MAIN_WEAPON_DPS);
        Double b = sub == null ? null : s.data().items().baseStat(sub, ItemData.STAT_SUB_WEAPON_DPS);
        return m == null || m <= 0 ? HitFormula.weaponAttackEstimate(s.player().level()) : m + (b == null ? 0 : b);
    }

    void areaEvent(GameSession s, byte[] body) {
        if (body.length < 24) {
            return;
        }
        s.buffs().autoDismount("area skill");
        PacketReader r = new PacketReader(body, 4);
        long skill64 = r.u64();
        PacketReader rp = new PacketReader(body, 20);
        int x = rp.u16();
        int y = rp.u16();
        long inst = s.ctx().newAreaInstance();
        long pid = s.playerId();
        int n = s.playerDir() >= 0 ? s.playerDir() : AREA_EVENT_N;
        long sk = skill64 & 0xffffffffL;
        long cd = s.data().skills().cooldownMs(sk);
        // T1 2/2: cooldown archive + PdSkillCast (seq = throw direction) BEFORE the area event - without them the K client
        // kept waiting for the cast and refused every following skill
        s.send("PdStatArchive", StatArchive.cooldown(pid, sk, cd), "gen(skill " + sk + " cooldown " + cd + " ms, T1 form)");
        s.send("PdSkillCast", GameMessages.skillCast(pid, skill64, n & 0xff, null), "gen(area skill cast " + sk + " seq " + n + ")");
        s.send("PdAreaEventCreate", GameMessages.areaEventCreate(inst, pid, skill64, x, y), "gen(area skill " + sk + " at " + x + "," + y + ")");
        s.send("PdAreaEventMove", GameMessages.areaEventMove(inst, n, x, y), "gen(area move, direction " + n + ")");
        s.areaEvents().add(inst);
        s.after(AREA_EVENT_LIFE_S, () -> s.removeAreaEvent(inst, "life " + AREA_EVENT_LIFE_S + " s"));
        skillMp(s, body, "area");
        if (!s.player().isDead()) {
            areaHits(s, sk, (int) Math.max(1, skill64 >>> 32), x, y);
        }
    }

    /**
     * localhost hit rules (SUSPECTED, from SrAreaEvent): projectile (range > 0) = targets within radius of the line
     * player -> target point, once; around the caster = ticks hits every interval around the player. At most
     * maxTargets per pass, nearest first. Damage = skill base x calibration x defence factor x (1 +- 0.15).
     */
    private void areaHits(GameSession s, long sid, int lvl, int tx, int ty) {
        SkillData.Area ap = s.data().skills().area(sid);
        if (ap == null) {
            s.log("area skill " + sid + ": no SrAreaEvent - no hit judged");
            return;
        }
        int gen = s.zoneGen();
        double[] sp = s.playerPos() != null ? s.playerPos() : new double[] {tx, ty};
        if (ap.range() > 0) {
            areaPass(s, sid, lvl, ap, sp, projectileEnd(s, ap, sp, tx, ty), new HashSet<>(), gen, 1);
            return;
        }
        Set<Long> hit = new HashSet<>();
        for (int k = 0; k < ap.ticks(); k++) {
            int tick = k + 1;
            double[] at = ap.removeAfterHit() ? sp : null;                       // a trap stays where it was cast
            s.after((k + (ap.skipFirst() ? 1 : 0)) * ap.intervalMs() / 1000.0, () -> areaPass(s, sid, lvl, ap, at, at, hit, gen, tick));
        }
    }

    /** 8-direction index of PdAreaEventMove / the player's facing (same table as MonsterAi push directions). */
    private static final int[][] DIRS = {{-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {1, 0}, {-1, 1}, {0, 1}, {1, 1}};

    /**
     * end of a thrown area skill's path: the request point is only the throw start (K 2026-11-02: ~3 world in front of the
     * player, so the old player -> point segment hit nothing farther), the projectile flies SrAreaEvent range ('전방 9m')
     * from there along the facing (direction 6 = +y, 7 = +x+y matched the request points), else along player -> point.
     */
    private static double[] projectileEnd(GameSession s, SkillData.Area ap, double[] sp, int tx, int ty) {
        double len = ap.range() * 4;
        double dx;
        double dy;
        int n = s.playerDir();
        if (n >= 0 && n < DIRS.length) {
            dx = DIRS[n][0];
            dy = DIRS[n][1];
        } else {
            dx = tx - sp[0];
            dy = ty - sp[1];
        }
        double l = Math.hypot(dx, dy);
        if (l < 1e-6) {
            return new double[] {tx, ty};
        }
        return new double[] {tx + dx / l * len, ty + dy / l * len};
    }

    /** marks a trap (isRemoveAfterAction) that has gone off in its pass set. */
    private static final long TRAP_FIRED = -1L;

    private static double segDist(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double l2 = dx * dx + dy * dy;
        double f = l2 == 0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((px - ax) * dx + (py - ay) * dy) / l2));
        return Math.hypot(px - ax - f * dx, py - ay - f * dy);
    }

    private void areaPass(GameSession s, long sid, int lvl, SkillData.Area ap, double[] a, double[] b, Set<Long> once, int gen, int tick) {
        if (!s.atZone(gen) || s.player().isDead() || (ap.removeAfterHit() && once.contains(TRAP_FIRED))) {
            return;
        }
        if (a == null) {
            a = s.playerPos();
            b = a;
            if (a == null) {
                return;
            }
        }
        double rad = ap.radius() * 4;
        record Cand(double d, long inst, LiveMonster m) {
        }
        List<Cand> cand = new ArrayList<>();
        double now = GameSession.now();
        for (LiveMonster m : s.zoneMonsters().values()) {
            if (m.hp > 0 && !once.contains(m.inst)) {
                double[] p = m.position(now);
                double d = segDist(p[0], p[1], a[0], a[1], b[0], b[1]);
                if (d <= rad) {
                    cand.add(new Cand(d, m.inst, m));
                }
            }
        }
        for (GameSession.Breakable br : s.breakables().values()) {
            if (br.alive && !once.contains(br.spawn.inst())) {
                double d = segDist(br.spawn.pos()[0] * 4, br.spawn.pos()[1] * 4, a[0], a[1], b[0], b[1]);
                if (d <= rad) {
                    cand.add(new Cand(d, br.spawn.inst(), null));
                }
            }
        }
        cand.sort(Comparator.comparingDouble(Cand::d));
        cand = cand.subList(0, Math.min(cand.size(), s.data().skills().maxTargets(sid)));
        if (ap.removeAfterHit() && !cand.isEmpty()) {
            once.add(TRAP_FIRED);
            tick = 1;                                     // the trap's one event: hit buffs and procs as a first hit
        }
        if (cand.isEmpty()) {
            s.log(String.format("area skill %d tick %d: no target within %.1f world", sid, tick, ap.radius()));
        } else if (tick == 1) {
            fpGain(s, sid, lvl, "area skill");
        }
        long pid = s.playerId();
        double k = calib(s);
        Double base0 = skillBase(s, sid, lvl);
        if (base0 == null) {
            areaBuffs(s, sid, lvl, cand.stream().map(Cand::m).filter(java.util.Objects::nonNull).toList(), once, tick);
            return;
        }
        double base = base0;
        for (Cand c : cand) {
            if (ap.range() > 0) {
                once.add(c.inst());
            }
            double var = 1 - AREA_VAR + s.rng().nextDouble() * 2 * AREA_VAR;
            if (c.m() == null) {                          // breakable: sandbag shows the number, barrels break
                var row = s.data().worldData().breakableRow(s.breakables().get(c.inst()).spawn.breakableId());
                int dmg = (int) Math.max(1, base * k * var);
                if (row != null && "hardBreakable".equals(row.path("b2").asText())) {
                    if (Json.truthy(row.get("b3"))) {
                        s.send("PdStatArchive", StatArchive.areaHit(c.inst(), (int) Reactors.SANDBAG_HP, dmg, pid, sid, lvl),
                                String.format("gen(area skill %d sandbag 0x%08X -%d)", sid, c.inst(), dmg));
                    }
                } else {
                    s.send("PdStatArchive", StatArchive.areaHit(c.inst(), 0, dmg, pid, sid, lvl),
                            String.format("gen(area skill %d breakable 0x%08X -%d -> 0, GUESS)", sid, c.inst(), dmg));
                    s.reactors().breakBarrel(c.inst());
                }
                continue;
            }
            LiveMonster m = c.m();
            int ml = m.level <= 0 ? 1 : m.level;
            double[] def = s.data().combat().monsterDefense(ml);
            int dmg = (int) Math.max(1, base * k * HitFormula.defenceFactor(s.player().level(), ml, def[0], def[1]) * var);
            if (m.hp <= 0) {
                continue;
            }
            m.hp = Math.max(0, m.hp - dmg);
            s.send("PdStatArchive", StatArchive.areaHit(c.inst(), m.hp, dmg, pid, sid, lvl),
                    String.format("gen(area skill %d tick %d hit 0x%08X %d -%d -> HP %d/%d, calib %.3f)", sid, tick, c.inst(), m.monsterId, dmg, m.hp, m.maxHp, k));
            if (tick == 1) {
                shockHits(s, m);
            }
            if (m.hp > 0 && tick == 1) {
                hitBuffs(s, m, sid, lvl);
            }
            if (tick == 1) {
                hitProcs(s, m);
            }
            s.monsters().afterHit(m);
        }
    }

    /**
     * an area skill without SrDamage (2010222 신의 가호, 2020215 성스러운 영역, 2030014 수면 화살, 2170108 불꽃 지뢰, 2180010
     * 진군의 향기 - SrAreaEvent + SrBuff): no damage (before 4.70 the server area model hit them for skill base 1.0). The
     * skill's BuffAttach entries flagged debuff (BuffTable b16 & 1) land on the monsters in the area once each; the
     * others ('아군이 들어갈 경우 방어력이 상승') on the player at the first pass (GUESS: the caster stands in its own area).
     */
    private static void areaBuffs(GameSession s, long sid, int lvl, List<LiveMonster> inArea, Set<Long> once, int tick) {
        SkillData.BuffSet set = s.data().skills().skillBuffSet(sid, lvl);
        List<SkillData.HitBuff> enemy = new ArrayList<>();
        List<SkillData.HitBuff> ally = new ArrayList<>();
        for (SkillData.HitBuff hb : set.attach()) {
            ((s.data().buffs().flags(hb.buff()) & BuffData.DEBUFF) != 0 ? enemy : ally).add(hb);
        }
        for (LiveMonster m : inArea) {
            if (m.hp > 0 && !once.contains(m.inst) && !enemy.isEmpty()) {
                once.add(m.inst);
                debuffs(s, m, sid, enemy);
                s.monsters().alert(m);
            }
        }
        if (tick == 1) {
            for (SkillData.HitBuff hb : ally) {
                s.buffs().on(hb.buff(), "area skill " + sid + " L" + lvl + " (no damage)");
            }
            casterBuffs(s, sid, set.caster());
        }
    }

    /**
     * 미끄러지기 2160010 (SrTeleport, never captured): K request [u64 skill][u32][i32 -1][u8 seq][u16 x][u16 y][u8 1]
     * [f32 x, y, z end]. Answer = the T1 pattern of the other non-Dd skills (cooldown archive + PdSkillCast echoing the
     * request byte) - LIKELY; the end position is kept. T3 2nd capture (그림자 밟기 2030012): the Teleport answer also
     * turned the skill's SrBuff ON (1071218) -> the skill's buff is attached when it has one (T3 1/1).
     */
    void teleport(GameSession s, byte[] body) {
        if (body.length < 21 || s.player().isDead()) {
            return;
        }
        s.buffs().autoDismount("teleport skill");
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        long pid = s.playerId();
        long cd = s.data().skills().levelCooldownMs(sk, lvl);
        if (cd > 0) {
            s.send("PdStatArchive", StatArchive.cooldown(pid, sk, cd), "gen(skill " + sk + " cooldown " + cd + " ms, T1 form)");
        }
        Long buff = s.data().skills().srBuff(sk, lvl);
        if (buff != null) {
            s.buffs().on(buff, "teleport skill " + sk + " (T3 form)");
        }
        s.send("PdSkillCast", GameMessages.skillCast(pid, skill64, body[20] & 0xff, null), "gen(teleport skill " + sk + " L" + lvl + " seq " + (body[20] & 0xff) + ")");
        if (body.length >= 38) {
            PacketReader r = new PacketReader(body, 26);
            double x = r.f32();
            double y = r.f32();
            double z = r.f32();
            s.setPlayerPos(new double[] {Math.rint(x * 4), Math.rint(y * 4)});
            if (s.curMap() != null && !s.inPlanet()) {
                s.player().setSavedPos(new double[] {x, y, z});
            }
            s.log(String.format("teleport skill %d: end (%.2f, %.2f, %.2f)", sk, x, y, z));
        }
        skillMp(s, body, "teleport");
    }

    /**
     * 화살 소환 (T3 2/2): PuCharUseSkill_CreateItem [u64 skill][u32][i32 -1][u32 0] -> PdChangeLevel inventory block with
     * the created stack (count = SrCreateItem) + PdSkillCast [seq][player position] + MP. T3 sent the MP as a PdChangeLevel
     * field; localhost keeps the T1 PdStatArchive MP form of every other skill. The cast seq is a server counter (T3 1, 6).
     */
    void createItem(GameSession s, byte[] body) {
        if (body.length < 12 || s.player().isDead()) {
            return;
        }
        s.buffs().autoDismount("item creating skill");
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        SkillData.CreateItem ci = s.data().skills().createItem(sk, lvl);
        if (ci == null) {
            s.log("PuCharUseSkill_CreateItem skill " + sk + " L" + lvl + ": no SrCreateItem - not answered");
            return;
        }
        var added = s.player().inventory().add(ci.item(), ci.count());
        if (added.added() == 0) {
            s.log("PuCharUseSkill_CreateItem skill " + sk + ": no room for " + ci.item() + " - not answered (T3 failure form UNKNOWN)");
            return;
        }
        int seq = s.nextHealSeq();
        s.send("PdChangeLevel", StatArchive.changeLevelInventory(added.entries()),
                "gen(created " + added.added() + " x " + ci.item() + " by skill " + sk + " L" + lvl + ", T3 form)");
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, seq, s.buffs().castPos()), "gen(item skill cast " + sk + " seq " + seq + ")");
        skillMp(s, body, "item creating");
    }

    // ---- buff skills / consumables -------------------------------------------------------------------------------------

    // buff request: [u64 skill][u32 tick][i32 slot][u32 n][archives: 15 B mask][u8 0][u32 target]..] (T3 decoded 56/56, n = 1)

    /**
     * PuCharUseSkill_Buff [u64 skill][u32 tick][i32 slot | -1][u32 1][archive target]..[u8 seq][u32 skill][u8 lvl][ff][0]:
     * a consumable (slot >= 0), a ride skill, else a buff skill. T3 answer of a buff skill (56/56): MP (PdChangeLevel
     * there, T1 PdStatArchive form here) -> buff element ON on the target -> PdSkillCast [caster][skill][seq][position].
     * Skills without SrBuff fall back to the captured T1 answer, else only the cast is answered (the client stays
     * usable). Every buff of the skill's SrBuff list goes on (괴성 2010112 / 반사신경 2040121 carry two); on a monster
     * target they are debuffs with their AI effect and expiry (WORK.md 4.55).
     */
    void buff(GameSession s, byte[] body) {
        int slot = body.length >= 20 ? new PacketReader(body, 16).i32() : -1;
        if (slot >= 0) {
            consumable(s, body, slot, null);
            return;
        }
        if (s.buffs().ride(body, true)) {
            skillMp(s, body, "ride");
            return;
        }
        s.buffs().autoDismount("buff skill");
        if (body.length < 12 || s.player().isDead()) {
            return;
        }
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        SkillData.BuffSet set = s.data().skills().skillBuffSet(sk, lvl);
        if (set.isEmpty() && NpcHandlers.replayAll(s, "skill_buff", body, "SKILL_BUFF")) {
            skillMp(s, body, "buff");
            return;
        }
        skillMp(s, body, "buff");
        long pid = s.playerId();
        // the sender (T1 0x459d20) adds one archive per target it gathered in range (loop 0x459fdc): read them all
        List<Long> targets = new ArrayList<>();
        List<Target> arcs = archives(s, body, BUFF_COUNT_AT, "Buff");
        if (arcs != null) {
            for (Target t : arcs) {
                if (t.id() != null) {
                    targets.add(t.id());
                } else {
                    s.log("Buff archive without a target id (mask bit 81) - skipped");
                }
            }
            if (arcs.isEmpty()) {
                targets.add(pid);
            }
        }                                    // malformed (null): no target is guessed, only the cast is answered
        for (long target : targets) {
            LiveMonster mon = target == pid || target == 0 ? null : s.zoneMonsters().get(target);
            if (mon != null) {
                if (mon.hp > 0) {
                    debuffs(s, mon, sk, set.attach());
                    for (long d : set.detach()) {
                        undebuff(s, mon, d, "skill " + sk + " BuffDetach");
                    }
                    s.monsters().alert(mon);
                }
                continue;
            }
            for (SkillData.HitBuff hb : set.attach()) {
                if (hb.chance() < 1.0 && s.rng().nextDouble() >= hb.chance()) {
                    continue;
                }
                if (target == pid || target == 0) {
                    s.buffs().on(hb.buff(), "buff skill " + sk + " L" + lvl + " (T3 form)");
                } else {
                    s.send("PdStatArchive", StatArchive.buff(target, s.player().nextBuffSerial(), hb.buff(), true, s.ctx().clock().tickMs()),
                            String.format("gen(buff skill %d buff %d ON on 0x%08X, T3 form)", sk, hb.buff(), target));
                }
            }
            if (target == pid || target == 0) {
                for (long d : set.detach()) {
                    s.buffs().off(d, "skill " + sk + " BuffDetach");
                }
            }
        }
        casterBuffs(s, sk, set.caster());
        int seq = body.length >= 8 ? body[body.length - 8] & 0xff : 0;
        s.send("PdSkillCast", GameMessages.skillCast(pid, skill64, seq, s.buffs().castPos()), "gen(buff skill " + sk + " L" + lvl + " cast seq " + seq + ")");
        s.mark("SKILL_BUFF");
    }

    /**
     * PuCharUseSkill_BuffDetach [u64 skill][u32 tick]..: a ride swap / dismount, else the skill's buff goes OFF and the
     * cast is answered (T3 18: PdSkillCast, with the buff element OFF when one was on).
     */
    void buffDetach(GameSession s, byte[] body) {
        if (s.buffs().ride(body, false) || body.length < 12) {
            return;
        }
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        List<SkillData.HitBuff> buffs = s.data().skills().skillBuffs(sk, (int) Math.max(1, skill64 >>> 32));
        if (buffs.isEmpty() && NpcHandlers.replayAll(s, "skill_buff_detach", body, "SKILL_BUFF")) {
            return;
        }
        for (SkillData.HitBuff hb : buffs) {
            s.buffs().off(hb.buff(), "skill " + sk + " detached");
        }
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, s.nextHealSeq(), s.buffs().castPos()), "gen(buff detach " + sk + ", T3 form)");
    }

    /**
     * skill requests whose effect was never captured (ForceMove, Drain, PlayWith, SimpleHandler, MinionCommand, Decoy):
     * the cast is answered with PdSkillCast and the MP is taken, so the client finishes the cast and keeps its skills
     * usable. The effect itself (knock-back, summons, decoys) is not generated - EverPlanet docs/java-server/WORK.md 4.19.
     */
    static void acknowledge(GameSession s, byte[] body, String kind) {
        if (body.length < 12 || s.player().isDead()) {
            return;
        }
        s.buffs().autoDismount(kind + " skill");
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        long cd = s.data().skills().levelCooldownMs(sk, (int) Math.max(1, skill64 >>> 32));
        if (cd > 0) {
            s.send("PdStatArchive", StatArchive.cooldown(s.playerId(), sk, cd), "gen(skill " + sk + " cooldown " + cd + " ms)");
        }
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, s.nextHealSeq(), s.buffs().castPos()),
                "gen(" + kind + " skill " + sk + ": cast acknowledged, effect not generated)");
        skillMp(s, body, kind);
    }

    /**
     * a consumable (food / potion / buff item, ItemTable b28 = the skill): T1 신속 물약 III answer = buff element ON +
     * cast record 0x40 + PdSkillCast (request seq) + slot -1. Food's SrBuff is a periodic HP / MP buff (1111000: HP 31 every
     * 3 s for 30 s) - the server follows it while the buff is on.
     */
    private void consumable(GameSession s, byte[] body, int slot, Integer seqOverride) {
        long skill64 = new PacketReader(body, 4).u64();
        PlayerCharacter pc = s.player();
        Long item = pc.inventory().itemAt(slot);
        ItemData.UseData use = item == null ? null : s.data().items().use(item);
        long sk = skill64 & 0xffffffffL;
        if (item == null || use == null || use.skill() == null || use.skill() != sk) {
            s.log("PuCharUseSkill_Buff skill " + sk + " slot " + slot + ": slot item " + item + " does not use this skill - not answered");
            return;
        }
        int seq = seqOverride != null ? seqOverride : (body.length >= 8 ? body[body.length - 8] & 0xff : 0);
        long pid = s.playerId();
        int lvl = (int) (skill64 >>> 32);
        Long buff = s.data().skills().srBuff(sk, lvl);
        Long serial = null;
        if (buff != null) {
            serial = s.buffs().on(buff, "consumable " + item + " skill " + sk, s.data().buffs().tick(buff) == null);
            s.send("PdStatArchive", StatArchive.castRecord(pid, seq, skill64), "gen(cast record 0x40, T1 form)");
        }
        s.send("PdSkillCast", GameMessages.skillCast(pid, skill64, seq, s.buffs().castPos()), "gen(consumable " + item + " skill " + sk + " seq " + seq + ")");
        s.send("PdStatArchive", StatArchive.inventory(pid, pc.inventory().remove(slot, 1).entries()), "gen(item " + item + " slot " + slot + " -1)");
        AchievementHandlers.itemConsumed(s, item);
        s.mark("ITEM_USE");
        BuffData.Tick bt = buff == null ? null : s.data().buffs().tick(buff);
        if (bt != null && bt.perTick() > 0) {
            Long ser = serial;
            s.vitals().startTicks(bt.stat(), bt.perTick(), bt.durationMs() / bt.tickMs(), bt.tickMs() / 1000.0, "food " + item,
                    ser == null ? null : () -> s.buffs().alive(ser), skill64);
            s.log(String.format("food %d: %s %+d every %.1f s for %.0f s (BuffTable)", item, bt.stat().toUpperCase(), bt.perTick(), bt.tickMs() / 1000.0,
                    bt.durationMs() / 1000.0));
        }
    }

    /**
     * potion / planet water (T1 2/2): PdSkillCast + ONE PdStatArchive [new HP][new MP][slot -1]; heal result record per
     * healed stat first (T3 3/3, K: the '+N' effect needs it). Amounts = SkillTable SrHeal; over-time heals: first tick now,
     * the rest every 1 s (interval UNKNOWN).
     */
    void heal(GameSession s, byte[] body) {
        int slot = body.length >= 20 ? new PacketReader(body, 16).i32() : -1;
        if (slot < 0) {
            skillHeal(s, body);
            return;
        }
        PlayerCharacter pc = s.player();
        long skill64 = new PacketReader(body, 4).u64();
        Long item = pc.inventory().itemAt(slot);
        ItemData.UseData use = item == null ? null : s.data().items().use(item);
        SkillData.Heal h = s.data().skills().heal(skill64 & 0xffffffffL, (int) (skill64 >>> 32));
        if (pc.isDead()) {
            s.log("PuCharUseSkill_Heal while dead - not answered");
            return;
        }
        if (item == null || use == null || use.skill() == null || use.skill() != (skill64 & 0xffffffffL) || h == null) {
            consumable(s, body, slot, 0xff);
            return;
        }
        var m = s.vitals().statMax();
        SkillData.HealAmounts am = SkillData.healAmounts(h, m.hp(), m.mp());
        int hp = (int) am.hp() + (am.hpOverTime() > 0 ? (int) Math.min(am.hpOverTime(), am.hpPerTick()) : 0);
        int mp = (int) am.mp() + (am.mpOverTime() > 0 ? (int) Math.min(am.mpOverTime(), am.mpPerTick()) : 0);
        int[] before = {pc.hp(), pc.mp()};
        int[] now = s.vitals().restore(hp, mp);
        List<byte[]> rem = pc.inventory().remove(slot, 1).entries();
        long pid = s.playerId();
        int seq = 0xff;
        if (s.options().healRecord()) {
            seq = s.nextHealSeq();
            long hpAmt = am.hpOverTime() > 0 ? am.hpPerTick() : hp;
            long mpAmt = am.mpOverTime() > 0 ? am.mpPerTick() : mp;
            if (hpAmt != 0) {
                s.send("PdStatArchive", StatArchive.healRecord(pid, before[0], true, (int) hpAmt, pid, seq, skill64), "gen(heal record HP +" + hpAmt + " seq " + seq + ", T3 form)");
            }
            if (mpAmt != 0) {
                s.send("PdStatArchive", StatArchive.healRecord(pid, before[1], false, (int) mpAmt, pid, seq, skill64), "gen(heal record MP +" + mpAmt + " seq " + seq + ", T3 form)");
            }
        }
        s.send("PdSkillCast", GameMessages.skillCast(pid, skill64, seq, s.buffs().castPos()), "gen(heal item " + item + " skill " + (skill64 & 0xffffffffL) + ")");
        s.send("PdStatArchive", StatArchive.hpMpInventory(pid, rem, hp != 0 || am.hpOverTime() != 0 ? now[0] : null, mp != 0 || am.mpOverTime() != 0 ? now[1] : null),
                String.format("gen(heal flags %d: HP %d->%d MP %d->%d, slot %d -1)", h.flags(), before[0], now[0], before[1], now[1], slot));
        if (am.hpOverTime() > am.hpPerTick()) {
            long ticks = (am.hpOverTime() - am.hpPerTick() + am.hpPerTick() - 1) / am.hpPerTick();
            s.vitals().startTicks("hp", (int) am.hpPerTick(), ticks, HOT_TICK_S, "heal " + item + " over time", null, skill64);
        }
        if (am.mpOverTime() > am.mpPerTick()) {
            long ticks = (am.mpOverTime() - am.mpPerTick() + am.mpPerTick() - 1) / am.mpPerTick();
            s.vitals().startTicks("mp", (int) am.mpPerTick(), ticks, HOT_TICK_S, "heal " + item + " over time", null, skill64);
        }
        AchievementHandlers.itemConsumed(s, item);
        s.mark("ITEM_USE");
    }

    /**
     * a job heal (PuCharUseSkill_Heal [skill64][tick][slot -1][n][targets][u8], 2020122 평온): never captured. GUESS
     * (WORK.md 4.54): amount = SrHeal (healAmounts) + base 지능 x the bit 7 ratio (T3 #370: '지능 × 비율', the
     * equipment's 지능 is not known here), answered like a potion without the slot: cooldown, heal record (T3 form),
     * PdSkillCast, HP / MP archive, MP cost. Targets other than the player are not healed (no other players).
     */
    private void skillHeal(GameSession s, byte[] body) {
        PlayerCharacter pc = s.player();
        if (body.length < 12 || pc.isDead()) {
            s.log("PuCharUseSkill_Heal (skill) while dead / short - not answered");
            return;
        }
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        SkillData.Heal h = s.data().skills().heal(sk, lvl);
        if (h == null) {
            acknowledge(s, body, "Heal");
            return;
        }
        long cd = s.data().skills().levelCooldownMs(sk, lvl);
        if (cd > 0) {
            s.send("PdStatArchive", StatArchive.cooldown(s.playerId(), sk, cd), "gen(skill " + sk + " cooldown " + cd + " ms)");
        }
        var m = s.vitals().statMax();
        SkillData.HealAmounts am = SkillData.healAmounts(h, m.hp(), m.mp());
        int itl = Attributes.value(s, "itl");
        int bonus = (int) Math.floor(itl * s.data().skills().healAttrRatio(sk, lvl));
        int hp = (int) am.hp() + (am.hp() > 0 ? bonus : 0);
        int mp = (int) am.mp();
        int[] before = {pc.hp(), pc.mp()};
        int[] now = s.vitals().restore(hp, mp);
        long pid = s.playerId();
        int seq = s.nextHealSeq();
        if (hp != 0) {
            s.send("PdStatArchive", StatArchive.healRecord(pid, before[0], true, hp, pid, seq, skill64), "gen(skill heal record HP +" + hp + " seq " + seq + ", T3 form)");
        }
        if (mp != 0) {
            s.send("PdStatArchive", StatArchive.healRecord(pid, before[1], false, mp, pid, seq, skill64), "gen(skill heal record MP +" + mp + " seq " + seq + ", T3 form)");
        }
        s.send("PdSkillCast", GameMessages.skillCast(pid, skill64, seq, s.buffs().castPos()), "gen(heal skill " + sk + " L" + lvl + ")");
        s.send("PdStatArchive", StatArchive.hpMp(pid, hp != 0 ? now[0] : null, mp != 0 ? now[1] : null, null),
                String.format("gen(skill heal %d L%d: HP %d->%d (SrHeal %d + 지능 %d x ratio) MP %d->%d - GUESS)", sk, lvl, before[0], now[0], am.hp(), itl,
                        before[1], now[1]));
        skillMp(s, body, "heal skill");
    }

    // ---- MP / bubbles ----------------------------------------------------------------------------------------------------

    /** MP (and rogue bubble) cost of a skill use: PdStatArchive [MP] after the answer (T1 13 skills). */
    static void skillMp(GameSession s, byte[] body, String what) {
        PlayerCharacter pc = s.player();
        if (body.length < 8 || pc.isDead()) {
            return;
        }
        long skill = new PacketReader(body, 4).u32();
        int lvl = pc.skillLevel(skill);
        if (lvl == 0) {
            lvl = 1;
        }
        long fcost = s.options().fp() ? s.data().skills().fpCost(skill, lvl) : 0;
        if (fcost > 0) {
            int before = pc.fp();
            pc.setFp((int) Math.max(0, before - fcost));
            s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), null, null, pc.fp()),
                    String.format("gen(%s skill %d L%d bubble -%d: FP %d -> %d)", what, skill, lvl, fcost, before, pc.fp()));
        }
        long cost = s.data().skills().mpCost(skill, lvl);
        if (cost == 0) {
            return;
        }
        int before = pc.mp();
        pc.setMp((int) Math.max(0, before - cost));
        s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), null, pc.mp(), null),
                String.format("gen(%s skill %d L%d MP -%d: %d -> %d)", what, skill, lvl, cost, before, pc.mp()));
    }

    /**
     * rogue bubbles (FP): the client only shows what the server sends (StatArchive bit 3, bubbles = FP / 100). Gain =
     * SrDamage field 14 (main weapon, + sub weapon value when slot 17 holds a weapon) once per skill use that hit (per-use
     * rule UNKNOWN); cap 800 (UI, LIKELY).
     */
    static void fpGain(GameSession s, long skill, int lvl, String what) {
        if (!s.options().fp()) {
            return;
        }
        long[] g = s.data().skills().fpGain(skill, lvl);
        if (g[0] == 0 && g[1] == 0) {
            return;
        }
        PlayerCharacter pc = s.player();
        Long sub = pc.inventory().itemAt(SUB_WEAPON_SLOT);
        Integer cls = sub == null ? null : s.data().items().itemClass(sub);
        long add = g[0] + (cls != null && ((cls >= 16 && cls <= 38) || cls == 57) ? g[1] : 0);
        int before = pc.fp();
        pc.setFp((int) Math.min(FP_MAX, before + add));
        if (pc.fp() == before) {
            return;
        }
        s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), null, null, pc.fp()),
                String.format("gen(%s skill %d L%d bubble +%d: FP %d -> %d)", what, skill, lvl, add, before, pc.fp()));
    }
}
