package dev.everplanet.server.game;

import dev.everplanet.server.combat.ClientHitFunction;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.combat.HitFormula;
import dev.everplanet.server.config.GameOptions;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.BuffData;
import dev.everplanet.server.skill.SkillData;
import dev.everplanet.server.world.Collision;
import dev.everplanet.server.world.SpawnRoller;
import dev.everplanet.server.world.WorldMessages;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Monster behaviour of the player's zone (Python reference ep_server.Conn monster AI; analysis/world/aggro/README.md).
 *
 * <pre>
 * idle   wait (measured T1 waits) -> PdIntelIdlePathMove to home + a measured T1 offset at walk speed (b21 x 4)
 * alert  hit or sight -> PdIntelChangeState 4 + PdCombatCondition 1; 1.0 s later (T1 5/5) state 5 + PcIntelMoveApproach
 * chase  the client homes on the player's LIVE position every frame (K 0x6ffb90 setMoveTo); the server keeps the same
 *        homing model and re-sends the approach every 1.0 s (T1 2,424 approaches: p50 1.01 s)
 * attack only after arriving (+0.4 s): PdSkillCast(monster, skill, 0xff) + the player's HP archive with the hit record;
 *        skills / cooldowns = MonsterTable b31 (basic 2000 ms = T1 gaps 1.9-2.0 s)
 * leash  player farther than 20 world units -> state 6 + PcIntelMoveTo home at walk speed (T1 3/3)
 * combat no engaged monster for 3 s -> PdCombatCondition 0
 * </pre>
 * Localhost rules (no original data, A/B options): detection 5 world units, only the nearest idle aggressive monster turns
 * per check and at most 2 sight-aggroed monsters chase at once; monsters 10+ levels below notice only within 1 unit; a
 * pack (same spawn point) turns together; a closed reactor gate blocks sight.
 */
public final class MonsterAi {

    // packet units (world x 4) and seconds
    private static final double DEFAULT_AGGRO_RANGE = 20.0;
    private static final double DEFAULT_LEASH = 80.0;
    private static final double APPROACH_DELAY = 1.0;
    private static final double COMBAT_OFF_S = 3.0;
    private static final double CHASE_RANGE = 3.0;
    /** a monster whose basic attack reaches this far (packet units, 5 m) is a ranged attacker: it stops at its range. */
    private static final double RANGED_BASIC = 20.0;
    private static final double RANGE_SLACK = 2.0;
    private static final double CHASE_RESEND_SEGMENT_S = 1.8;
    private static final double CHASE_RESEND_HOMING_S = 1.0;
    private static final double ATTACK_RANGE = 16.0;
    private static final double ATTACK_FIRST_DELAY = 0.5;
    private static final double ATTACK_SETTLE = 0.4;
    private static final double ATTACK_POLL_S = 0.1;
    private static final double HP_SYNC_S = 0.3;
    private static final double SIGHT_CHECK_S = 1.0;
    private static final int DEFAULT_SIGHT_MAX = 2;
    private static final int DEFAULT_LEVEL_GAP = 10;
    private static final double DEFAULT_LOW_RANGE = 4.0;
    private static final double PACK_RANGE = 24.0;
    private static final double HIT_DIVERGENCE = 24.0;
    public static final double REMOVE_AFTER_DEATH_S = 2.0;
    /** the next decision of an AI script that moves or did nothing (GUESS: the original decision period is not known). */
    private static final double SCRIPT_DECIDE_S = 0.25;
    private static final Map<Integer, String> STATE_NAMES = Map.of(2, "idle", 4, "alert", 5, "combat", 6, "return", 8, "dead");

    private final GameSession s;
    private final double aggroRange;
    private final double leash;
    private final int sightMax;
    private final int levelGap;
    private final double lowRange;
    private boolean combatOn;
    private boolean sightLoopStarted;
    private Collision collision = Collision.NONE;

    MonsterAi(GameSession s) {
        this.s = s;
        GameOptions o = s.options();
        this.aggroRange = o.aggroRange() != null ? 4 * o.aggroRange() : DEFAULT_AGGRO_RANGE;
        this.leash = o.leashRange() != null ? 4 * o.leashRange() : DEFAULT_LEASH;
        this.sightMax = o.aggroMax() != null ? o.aggroMax() : DEFAULT_SIGHT_MAX;
        this.levelGap = o.aggroLevelGap() != null ? o.aggroLevelGap() : DEFAULT_LEVEL_GAP;
        this.lowRange = o.aggroLowRange() != null ? 4 * o.aggroLowRange() : DEFAULT_LOW_RANGE;
    }

    void setCollision(Collision c) {
        collision = c == null ? Collision.NONE : c;
    }

    public Collision collision() {
        return collision;
    }

    public boolean combatOn() {
        return combatOn;
    }

    private boolean enabled() {
        return s.options().monsterMove();
    }

    private double now() {
        return GameSession.now();
    }

    private static int r(double v) {
        return (int) Math.rint(v);
    }

    // ---- idle wander ------------------------------------------------------------------------------------------------

    /** starts wandering for the zone's monsters (measured T1 offsets / waits). */
    void start(int gen) {
        WanderModel w = s.services().wander();
        if (!w.usable()) {
            s.log("monster AI: no wander model (fixtures/T1-monster-wander.json) - monsters stand");
            return;
        }
        int movers = 0;
        for (LiveMonster m : s.zoneMonsters().values()) {
            m.state = LiveMonster.State.IDLE;
            m.seg = null;
            if (m.walk != null && !"stand".equals(m.idleType)) {
                movers++;
                LiveMonster mon = m;
                s.after(pick(w.firstMoves()), () -> wanderStep(mon, gen, w));
            }
        }
        s.log(String.format("monster AI: %d/%d monsters wander (walk speed b21 x 4, measured offsets/waits)", movers, s.zoneMonsters().size()));
    }

    private <T> T pick(List<T> list) {
        return list.get(s.rng().nextInt(list.size()));
    }

    private void wanderStep(LiveMonster m, int gen, WanderModel w) {
        if (!s.atZone(gen)) {
            return;
        }
        if (m.state != LiveMonster.State.IDLE || m.hp <= 0 || m.held(now())) {
            s.after(Math.max(0.5, m.holdUntil - now()), () -> wanderStep(m, gen, w));
            return;
        }
        double[] p0 = m.settle(now());
        var grids = s.services().moveGrids().of(s.curMap());
        if (grids != null) {
            // WORK.md 4.109: the K client walks only a path whose start and end cells are free on its grid and ignores
            // the move otherwise -> pick a measured offset whose straight line is free; none (or a blocked start) = stand
            int g = s.services().moveGrids().gridOf(m.monsterId);
            for (int tries = 0; tries < 8; tries++) {
                double[] off = pick(w.offsets());
                int x1 = r(m.home[0] + off[0]);
                int y1 = r(m.home[1] + off[1]);
                if (grids.straightFree(g, p0[0], p0[1], x1, y1)) {
                    walkLegs(m, gen, w, List.of(new int[] {(int) p0[0], (int) p0[1], x1, y1}), 0);
                    return;
                }
            }
            s.after(pick(w.waits()), () -> wanderStep(m, gen, w));
            return;
        }
        double[] off = pick(w.offsets());
        int x1 = r(m.home[0] + off[0]);
        int y1 = r(m.home[1] + off[1]);
        List<int[]> legs = collision.monsterLegs(s.curMap(), (int) p0[0], (int) p0[1], x1, y1);
        walkLegs(m, gen, w, legs, 0);
    }

    private void walkLegs(LiveMonster m, int gen, WanderModel w, List<int[]> legs, int i) {
        if (!s.atZone(gen)) {
            return;
        }
        if (i >= legs.size() || m.state != LiveMonster.State.IDLE || m.held(now())) {
            double wait = m.state == LiveMonster.State.IDLE && !m.held(now()) ? pick(w.waits()) : 0.5;
            s.after(wait, () -> wanderStep(m, gen, w));
            return;
        }
        int[] l = legs.get(i);
        double walk = m.speed(m.walk, now());
        m.seg = new LiveMonster.Segment(l[0], l[1], l[2], l[3], now(), walk);
        // T3 (K based client) wanders with PcIntelMoveTo only (24,710 moves, no PdIntelIdlePathMove); T1 used the
        // idle path form. --idle-move idlepath restores the T1 / Python form.
        if (s.options().idleMoveTo()) {
            s.quiet("PcIntelMoveTo", GameMessages.moveTo(m.inst, m.moveSeq, l[0], l[1], l[2], l[3], walk));
        } else {
            s.quiet("PdIntelIdlePathMove", GameMessages.idlePathMove(m.inst, l[0], l[1], l[2], l[3], walk));
        }
        double dur = Math.hypot(l[2] - l[0], l[3] - l[1]) / walk;
        s.after(dur, () -> walkLegs(m, gen, w, legs, i + 1));
    }

    /** where the monster heads: the partner its AI script walks to, the decoy / pet it was taunted onto, else the player. */
    private double[] targetPos(LiveMonster m) {
        if (m.follow != null && m.follow.hp > 0) {
            return m.follow.position(now());
        }
        return m.taunt != null ? m.taunt.position() : s.playerPos();
    }

    private long targetId(LiveMonster m) {
        if (m.follow != null && m.follow.hp > 0) {
            return m.follow.inst;
        }
        return m.taunt != null ? m.tauntInst : s.playerId();
    }

    // ---- alert / chase --------------------------------------------------------------------------------------------------

    /** hit or sight: state 4 now, chase after the approach delay. */
    public void alert(LiveMonster m) {
        if (m.hp <= 0 || m.engaged()) {
            return;
        }
        s.monsterScripts().combatStart(m);
        boolean moving = m.seg != null || m.homing != null;
        double[] at = m.settle(now());
        if (moving && at != null) {
            s.quiet("PcIntelMoveStop", GameMessages.moveStop(m.inst, m.moveSeq, (int) at[0], (int) at[1]));
        }
        m.state = LiveMonster.State.ALERT;
        m.alertTime = now();
        s.minions().assist(m);
        s.send("PdIntelChangeState", GameMessages.intelChangeState(m.inst, 4, s.playerId()), String.format("gen(monster 0x%08X alert state 4)", m.inst));
        stateLog(m, 4, "alert (hit / sight)");
        combat(true);
        int gen = s.zoneGen();
        s.after(APPROACH_DELAY, () -> {
            if (s.atZone(gen) && m.state == LiveMonster.State.ALERT && m.hp > 0) {
                aggro(m, targetPos(m), true);
            }
        });
    }

    /**
     * where the client lets this monster walk on the way to (x1, y1): the point itself (also on a map without a dumped
     * grid), else the nearest free point of the line, null = nowhere. Obstacles in between do not matter: the client's path
     * finder goes around them (K 0x475b10).
     */
    private int[] gridEnd(LiveMonster m, int x0, int y0, int x1, int y1) {
        var grids = s.services().moveGrids().of(s.curMap());
        return grids == null ? new int[] {x1, y1} : grids.endTowards(s.services().moveGrids().gridOf(m.monsterId), x0, y0, x1, y1);
    }

    private double chaseResend() {
        return s.options().homingChase() ? CHASE_RESEND_HOMING_S : CHASE_RESEND_SEGMENT_S;
    }

    private void aggro(LiveMonster m, double[] ppos, boolean first) {
        if (m.run == null || ppos == null || m.hp <= 0) {
            return;
        }
        if (m.held(now())) {
            int gen = s.zoneGen();
            s.after(m.holdUntil - now() + 0.05, () -> {
                if (s.atZone(gen) && m.engaged() && m.hp > 0) {
                    aggro(m, targetPos(m), first);
                }
            });
            return;
        }
        double run = m.speed(m.run, now());
        boolean wasMoving = m.seg != null || m.homing != null;
        double[] p0 = m.settle(now());
        int x0 = (int) p0[0];
        int y0 = (int) p0[1];
        int x1 = r(ppos[0]);
        int y1 = r(ppos[1]);
        if (s.options().chaseCollision()) {
            List<int[]> legs = collision.monsterLegs(s.curMap(), x0, y0, x1, y1);
            if (legs.size() != 1 || legs.get(0)[2] != x1 || legs.get(0)[3] != y1) {
                x1 = legs.isEmpty() ? x0 : legs.get(0)[2];
                y1 = legs.isEmpty() ? y0 : legs.get(0)[3];
            }
        }
        int[] end = gridEnd(m, x0, y0, x1, y1);
        // the target stands where this monster cannot walk (a player in the water, ...): the client ignores an approach to
        // it and the monster stood still there while the server went on -> walk to the nearest free point instead (WORK.md
        // 4.122; GUESS: what the original server sent then is UNKNOWN)
        boolean shore = end == null || end[0] != x1 || end[1] != y1;
        if (shore) {                                            // no nearer than the approach would have gone
            double d = Math.hypot(x1 - x0, y1 - y0);
            double f = d == 0 ? 0 : Math.max(0, d - chaseRange(m)) / d;
            end = f == 0 ? null : gridEnd(m, x0, y0, r(x0 + (x1 - x0) * f), r(y0 + (y1 - y0) * f));
        }
        m.state = LiveMonster.State.CHASE;
        m.chaseTime = now();
        if (shore) {
            if (end != null && Math.hypot(end[0] - x0, end[1] - y0) >= 4) {
                m.seg = new LiveMonster.Segment(x0, y0, end[0], end[1], now(), run);
            }
        } else if (s.options().homingChase()) {
            LiveMonster.Homing.Blocker block = s.options().chaseCollision() ? (ax, ay, bx, by) -> {
                List<int[]> legs = collision.monsterLegs(s.curMap(), r(ax), r(ay), r(bx), r(by));
                boolean hit = legs.size() != 1 || legs.get(0)[2] != r(bx) || legs.get(0)[3] != r(by);
                return hit ? (legs.isEmpty() ? new double[] {ax, ay} : new double[] {legs.get(0)[2], legs.get(0)[3]}) : new double[] {bx, by};
            } : null;
            m.homing = new LiveMonster.Homing(x0, y0, now(), run, chaseRange(m), () -> targetPos(m), block);
        } else {
            m.seg = new LiveMonster.Segment(x0, y0, x1, y1, now(), run);
        }
        long pid = targetId(m);
        if (first) {
            s.send("PdIntelChangeState", GameMessages.intelChangeState(m.inst, 5, pid), String.format("gen(monster 0x%08X combat state 5)", m.inst));
            stateLog(m, 5, "chase start");
            startAttacks(m);
        }
        if (shore) {
            if (m.seg != null) {
                s.quiet("PcIntelMoveTo", GameMessages.moveTo(m.inst, m.moveSeq, x0, y0, end[0], end[1], run));
            } else if (wasMoving) {
                s.quiet("PcIntelMoveStop", GameMessages.moveStop(m.inst, m.moveSeq, x0, y0));
            }
            return;
        }
        byte[] ap = GameMessages.moveApproach(m.inst, m.moveSeq, x0, y0, pid, x1, y1, run, chaseRange(m));
        if (first) {
            s.send("PcIntelMoveApproach", ap, String.format("gen(chase 0x%08X %d,%d -> %d,%d run %.1f)", m.inst, x0, y0, x1, y1, run));
        } else {
            s.quiet("PcIntelMoveApproach", ap);
        }
    }

    /**
     * how close the monster comes: melee monsters 3 packet units (T1 / Python), ranged ones (basic attack reaching 5 m+)
     * stop 0.5 m inside the basic attack's range (T3 10-14 patch 'min / max range, ranged skills'; GUESS distance).
     */
    private double chaseRange(LiveMonster m) {
        if (m.approachRange > 0) {
            return m.approachRange;                  // the AI script's setMoveApproach / setMoveToUnit
        }
        CombatData.AttackProfile prof = s.data().combat().attackProfile(m.monsterId, m.level, m.rank(), s.dungeons().difficulty());
        if (prof == null) {
            return CHASE_RANGE;
        }
        double basic = prof.rotation().stream().min(Comparator.comparingLong(CombatData.AttackSkill::cooldownMs)).map(CombatData.AttackSkill::maxRange)
                .orElse(0.0);
        return basic >= RANGED_BASIC ? basic - RANGE_SLACK : CHASE_RANGE;
    }

    /** a skill fits the distance: within its max range (or the general attack range) and not under its min range. */
    static boolean inRange(CombatData.AttackSkill k, double dist) {
        double max = Math.max(ATTACK_RANGE, k.maxRange() + RANGE_SLACK);
        double min = Math.max(0, k.minRange() - RANGE_SLACK);
        return dist <= max && dist >= min;
    }

    // ---- attacks ------------------------------------------------------------------------------------------------------

    private void startAttacks(LiveMonster m) {
        if (m.attacking || !s.options().monsterAttack()) {
            return;
        }
        CombatData.AttackProfile prof = s.data().combat().attackProfile(m.monsterId, m.level, m.rank(), s.dungeons().difficulty());
        if (prof == null) {
            s.log(String.format("AI 0x%08X monster %d L%d: no attack profile (MonsterTable b31 / level) - does not attack", m.inst, m.monsterId, m.level));
            return;
        }
        m.attacking = true;
        CombatData.AttackSkill basic = prof.rotation().stream().min(Comparator.comparingLong(CombatData.AttackSkill::cooldownMs)).orElseThrow();
        Map<Long, Double> ready = new HashMap<>();
        double t0 = now() + ATTACK_FIRST_DELAY;
        prof.skills().forEach(k -> ready.put(k.skill(), t0));
        attackLoop(m, prof, basic, ready, new double[] {t0}, s.zoneGen());
    }

    private void attackLoop(LiveMonster m, CombatData.AttackProfile prof, CombatData.AttackSkill basic, Map<Long, Double> ready,
                            double[] nextAny, int gen) {
        if (!s.atZone(gen) || m.hp <= 0 || !m.engaged() || s.player().isDead()) {
            m.attacking = false;
            return;
        }
        s.after(ATTACK_POLL_S, () -> {
            if (!s.atZone(gen) || m.hp <= 0 || !m.engaged() || s.player().isDead()) {
                m.attacking = false;
                return;
            }
            double[] pp = targetPos(m);
            double now = now();
            if (pp != null) {
                double[] p = m.position(now);
                double arrive;
                if (m.homing != null) {
                    arrive = m.homing.arriveTime != null ? m.homing.arriveTime : now + 1e9;
                } else if (m.seg != null) {
                    arrive = m.seg.arrival();
                } else {
                    arrive = 0;
                }
                double dist = Math.hypot(pp[0] - p[0], pp[1] - p[1]);
                if (s.brains().scripted(m)) {
                    if (now >= nextAny[0] && now >= m.stayUntil && !m.stunned(now)) {
                        scripted(m, prof, basic, ready, nextAny, now, dist);
                    }
                } else {
                    boolean any = prof.rotation().stream().anyMatch(k -> inRange(k, dist));
                    if (now >= nextAny[0] && now >= arrive + ATTACK_SETTLE && (any || dist <= ATTACK_RANGE) && !m.stunned(now)) {
                        hit(m, prof, basic, ready, nextAny, now, dist);
                    }
                }
            }
            attackLoop(m, prof, basic, ready, nextAny, gen);
        });
    }

    private void hit(LiveMonster m, CombatData.AttackProfile prof, CombatData.AttackSkill basic, Map<Long, Double> ready, double[] nextAny,
                     double now, double dist) {
        // an HP event's skill first, then special skills (longer cooldown) when ready, else the basic attack
        CombatData.AttackSkill queued = m.queuedSkill != 0 ? prof.skill(m.queuedSkill) : null;
        m.queuedSkill = 0;
        CombatData.AttackSkill sk = queued != null ? queued : prof.rotation().stream()
                .sorted(Comparator.comparingLong(CombatData.AttackSkill::cooldownMs).reversed())
                .filter(k -> k != basic && ready.get(k.skill()) <= now && inRange(k, dist)).findFirst().orElse(basic);
        cast(m, prof, sk, basic, ready, nextAny, now, dist);
    }

    /** a decision of the monster's AI script (MonsterBrains): cast, approach, stay or walk to a partner. */
    private void scripted(LiveMonster m, CombatData.AttackProfile prof, CombatData.AttackSkill basic, Map<Long, Double> ready, double[] nextAny,
                          double now, double dist) {
        if (m.queuedSkill != 0 && prof.skill(m.queuedSkill) != null) {
            hit(m, prof, basic, ready, nextAny, now, dist);
            return;
        }
        MonsterBrains.Decision d = s.brains().decide(m, prof, ready, now);
        if (d == null) {
            hit(m, prof, basic, ready, nextAny, now, dist);
            return;
        }
        switch (d.kind()) {
            case SKILL -> {
                m.follow = null;
                cast(m, prof, d.skill(), basic, ready, nextAny, now, dist);
            }
            case APPROACH, MOVE_TO -> {
                LiveMonster to = d.kind() == MonsterBrains.Kind.MOVE_TO ? d.unit() : null;
                boolean moving = m.homing != null || m.seg != null;
                if (!moving || m.follow != to || Math.abs(m.approachRange - d.range()) > 0.01) {
                    m.follow = to;
                    m.approachRange = d.range();
                    aggro(m, targetPos(m), false);
                }
                m.stayUntil = now + SCRIPT_DECIDE_S;
            }
            case STAY -> {
                if (m.homing != null || m.seg != null) {
                    double[] at = m.settle(now);
                    s.quiet("PcIntelMoveStop", GameMessages.moveStop(m.inst, m.moveSeq, (int) at[0], (int) at[1]));
                }
                m.stayUntil = now + Math.max(SCRIPT_DECIDE_S, d.ms() / 1000.0);
            }
            default -> m.stayUntil = now + SCRIPT_DECIDE_S;
        }
    }

    private void cast(LiveMonster m, CombatData.AttackProfile prof, CombatData.AttackSkill sk, CombatData.AttackSkill basic, Map<Long, Double> ready,
                      double[] nextAny, double now, double dist) {
        ready.put(sk.skill(), now + Math.max(0, sk.cooldownMs()) / 1000.0);
        nextAny[0] = now + basic.cooldownMs() / 1000.0;
        long pre = s.data().skills().precastMs(sk.skill());
        if (pre > 0) {
            // T1: PdUnitActivity_SkillPrecast, the cast about the precast time later (1,550 ms -> 2.0 s, 3,000 -> 2.7 s)
            s.send("PdUnitActivity_SkillPrecast", GameMessages.skillPrecast(m.inst, sk.skill64()),
                    String.format("gen(monster 0x%08X precast %d, %d ms, T1 form)", m.inst, sk.skill(), pre));
            nextAny[0] = Math.max(nextAny[0], now + pre / 1000.0 + basic.cooldownMs() / 1000.0);
            int gen = s.zoneGen();
            s.after(pre / 1000.0, () -> {
                double t = now();
                if (s.atZone(gen) && m.hp > 0 && m.engaged() && !m.stunned(t) && !s.player().isDead()) {
                    perform(m, prof, sk, dist);
                }
            });
            return;
        }
        perform(m, prof, sk, dist);
    }

    private void perform(LiveMonster m, CombatData.AttackProfile prof, CombatData.AttackSkill sk, double dist) {
        SkillData.MonsterHandler handler = s.data().skills().monsterHandler(sk.skill());
        if (handler != null && !handler.damaging() && !handler.actions().isEmpty()) {
            // a summon / effect skill (트럼프 킹의 병사 소환: SrSimpleHandler PiMonsterSpawn): the cast, then its actions
            s.quiet("PdSkillCast", GameMessages.skillCast(m.inst, sk.skill64(), 0xff, null));
            int gen = s.zoneGen();
            s.after(sk.hitMs() / 1000.0, () -> {
                if (s.atZone(gen) && m.hp > 0) {
                    s.monsterScripts().actions(m, handler.actions(), "skill " + sk.skill());
                }
            });
            return;
        }
        if (handler != null && handler.script() != null) {
            s.log(String.format("AI 0x%08X skill %d: its handler calls the server's native intelSkillCast (not in the data) - a plain hit instead",
                    m.inst, sk.skill()));
        }
        if (m.taunt != null) {
            hitTaunter(m, prof, sk);
            return;
        }
        var pc = s.player();
        HitFormula.Hit h;
        String outcome = "model";
        ClientHitFunction client = s.services().clientHit();
        if (s.options().originalDamageModel() && client != null) {
            // the original client hit function (T1 0xa030f0): hit / crit / block / miss and the damage (reference: Unicorn)
            Map<String, Double> in = pc.combatInputs();
            ClientHitFunction.Stats defender = ClientHitFunction.Stats.of(Map.of("physDefense", in.get("pdef"), "physDodge", in.get("pdod"),
                    "physBlockChance", in.get("pbc"), "physDodgeChanceBonus", in.get("pdcb")));
            float mult = sk.mult() == null || sk.mult() == 0 ? 1f : sk.mult().floatValue();
            ClientHitFunction.Result r = client.hit(m.level, s.data().combat().attackerStats(m.level, prof.attack() / Math.max(1, prof.melee())),
                    pc.level(), defender, 0, ClientHitFunction.DamageRecord.multiplier(mult), 0f, 0, 0f, 0f, 1f, false, s.rng().nextInt());
            h = r.result() == ClientHitFunction.MISS ? new HitFormula.Hit(StatArchive.HIT_DODGE, 0) : new HitFormula.Hit(0x22, Math.max(1, r.damage()));
            outcome = switch (r.result()) {
                case ClientHitFunction.CRIT -> "client formula CRIT";
                case ClientHitFunction.BLOCK -> "client formula BLOCK";
                default -> "client formula hit";
            };
        } else {
            h = HitFormula.monsterHit(prof.attack(), sk.mult(), m.level, pc.pdef(), s.rng(), pc.level(), prof.dps(), s.options().originalDamageModel());
        }
        long pid = s.playerId();
        s.quiet("PdSkillCast", GameMessages.skillCast(m.inst, sk.skill64(), 0xff, null));
        int lvl = (int) (sk.skill64() >>> 32);
        if (h.kind() == StatArchive.HIT_DODGE) {
            int hp = pc.hp();
            s.send("PdStatArchive", StatArchive.hitTaken(pid, hp, sk.hitMs(), 0, h.kind(), m.inst, sk.skill(), HitFormula.DODGE_A, null, lvl, -1),
                    String.format("gen(monster 0x%08X %d dodged, HP %d)", m.inst, sk.skill(), hp));
            return;
        }
        int dmg = h.damage();
        s.vitals().damage(dmg, String.format("monster 0x%08X %d L%d skill %d dmg %d (%s), server dist %.1f", m.inst, m.monsterId, m.level, sk.skill(),
                        dmg, outcome, dist),
                hp -> StatArchive.hitTaken(pid, hp, sk.hitMs(), -dmg, h.kind(), m.inst, sk.skill(), null, dmg, lvl, -1, sk.knockback()));
        // the K client applies a hit record only when it plays the monster's attack on its own screen: the server HP is
        // sent again after the record's hit time (localhost addition)
        s.after(sk.hitMs() / 1000.0 + HP_SYNC_S, () -> s.vitals().hpSync("after monster hit"));
        int gen = s.zoneGen();
        s.after(sk.hitMs() / 1000.0, () -> {
            if (s.atZone(gen)) {
                SkillHandlers.takenHit(s, m, dmg);
                s.buffs().breakBy(BuffData.BROKEN_BY_DAMAGE, "hit by monster 0x" + Long.toHexString(m.inst));
            }
        });
    }

    /** a taunted monster hits the decoy / pet (T3 form: cast, then the T3 hit record at the hit time). */
    private void hitTaunter(LiveMonster m, CombatData.AttackProfile prof, CombatData.AttackSkill sk) {
        long target = m.tauntInst;
        int lvl = (int) (sk.skill64() >>> 32);
        HitFormula.Hit h = HitFormula.monsterHit(prof.attack(), sk.mult(), m.level, 0, s.rng(), s.minions().levelOf(target), prof.dps(), false);
        s.quiet("PdSkillCast", GameMessages.skillCast(m.inst, sk.skill64(), 0xff, null));
        int gen = s.zoneGen();
        s.after(sk.hitMs() / 1000.0, () -> {
            if (s.atZone(gen) && m.hp > 0 && m.tauntInst == target) {
                s.minions().damaged(target, h.kind() == StatArchive.HIT_DODGE ? 0 : h.damage(), h.kind() == StatArchive.HIT_DODGE, m.inst, sk.skill(), lvl);
            }
        });
    }

    /**
     * turns an engaged monster onto a decoy / pet: state 4 with the new target, then the approach (T3 허수아비: 4 chasing
     * monsters -> PdIntelChangeState 4 [decoy] + PcIntelMoveApproach to it within 50 ms).
     */
    public void taunt(LiveMonster m, long inst, LiveMonster.Homing.Target where) {
        if (m.hp <= 0 || !m.engaged()) {
            return;
        }
        m.tauntInst = inst;
        m.taunt = where;
        s.send("PdIntelChangeState", GameMessages.intelChangeState(m.inst, 4, inst), String.format("gen(monster 0x%08X taunted onto 0x%08X, T3 form)", m.inst, inst));
        aggro(m, where.position(), false);
    }

    /** the decoy / pet is gone: its monsters turn back on the player (T3: state 4 [player] when the decoy was removed). */
    public void untaunt(long inst) {
        for (LiveMonster m : new ArrayList<>(s.zoneMonsters().values())) {
            if (m.tauntInst != inst) {
                continue;
            }
            m.tauntInst = 0;
            m.taunt = null;
            if (m.hp > 0 && m.engaged()) {
                s.send("PdIntelChangeState", GameMessages.intelChangeState(m.inst, 4, s.playerId()),
                        String.format("gen(monster 0x%08X back on the player)", m.inst));
                aggro(m, s.playerPos(), false);
            }
        }
    }

    // ---- knockback -----------------------------------------------------------------------------------------------------

    /** the client's 8 push directions (T1 table 0xe7fd80, index = the hit record's i8): {dx, dy} signs. */
    private static final int[][] PUSH_DIRS = {{-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {1, 0}, {-1, 1}, {0, 1}, {1, 1}};

    /** monster still while the client slides it (T1 player slides 2.0 / 3.0: state 33 for ~0.4 s). */
    static final double KNOCKBACK_HOLD_S = 0.5;

    /** the direction index of a push from (fx, fy) towards (tx, ty): the nearest of the 8 (4 = +x when on top). */
    public static int pushDir(double fx, double fy, double tx, double ty) {
        double dx = tx - fx;
        double dy = ty - fy;
        if (dx == 0 && dy == 0) {
            return 4;
        }
        double k = Math.rint(Math.atan2(dy, dx) / (Math.PI / 4));
        int sx = (int) Math.rint(Math.cos(k * Math.PI / 4));
        int sy = (int) Math.rint(Math.sin(k * Math.PI / 4));
        for (int i = 0; i < PUSH_DIRS.length; i++) {
            if (PUSH_DIRS[i][0] == sx && PUSH_DIRS[i][1] == sy) {
                return i;
            }
        }
        return 4;
    }

    /**
     * a player's hit with SrForceMove pushes the monster: the client (CzIntel slot 29 = 0x51b270, mover 0x603760) slides it
     * by the distance along table direction i8 and takes the record's u32 as its new movement sequence. The server moves
     * its position the same way (straight, the client has no monster collision), bumps the sequence and keeps the monster
     * still for the slide. Returns {direction, sequence}.
     */
    public int[] knockback(LiveMonster m, double[] from, double worldDist) {
        double[] p = m.settle(now());
        return slide(m, from == null ? 4 : pushDir(from[0], from[1], p[0], p[1]), worldDist, "KNOCKBACK");
    }

    /** a pull skill: the same slide, along the table direction from the monster towards the caster (WORK.md 4.53). */
    public int[] pull(LiveMonster m, double[] toward, double worldDist) {
        double[] p = m.settle(now());
        return slide(m, pushDir(p[0], p[1], toward[0], toward[1]), worldDist, "PULL");
    }

    private int[] slide(LiveMonster m, int dir, double worldDist, String what) {
        double now = now();
        double[] p = m.settle(now);
        double len = Math.hypot(PUSH_DIRS[dir][0], PUSH_DIRS[dir][1]);
        double d = worldDist * 4;                                  // world -> packet units (T1 player slides 2.02 / 2.03 / 2.93)
        m.pos = new double[] {Math.rint(p[0] + PUSH_DIRS[dir][0] / len * d), Math.rint(p[1] + PUSH_DIRS[dir][1] / len * d)};
        m.moveSeq++;
        m.holdUntil = Math.max(m.holdUntil, now + KNOCKBACK_HOLD_S);
        s.log(String.format("AI %s 0x%08X %.1f m dir %d: (%d,%d) -> (%d,%d), move seq %d", what, m.inst, worldDist, dir,
                (int) p[0], (int) p[1], (int) m.pos[0], (int) m.pos[1], m.moveSeq));
        return new int[] {dir, m.moveSeq};
    }

    // ---- debuffs ------------------------------------------------------------------------------------------------------

    /**
     * a debuff from the player's attack: stun / sleep stops moves and attacks, immobile stops moves, a move speed
     * debuff slows the next moves (BuffData.control). A moving monster is stopped with PcIntelMoveStop at its current
     * position (T1 form: 17 stops right after a player's hit record; before 2026-10-14 a zero-length PcIntelMoveTo).
     */
    public void debuff(LiveMonster m, long buff, long durMs) {
        BuffData.Control c = s.data().buffs().control(buff);
        if (!c.any() || durMs <= 0 || m.hp <= 0) {
            return;
        }
        if (c.noMove() && s.data().combat().noStunImmobilize(m.monsterId)) {
            s.log(String.format("AI DEBUFF 0x%08X buff %d: stun / immobilize ignored (MonsterTable isNoStunImmobilize)", m.inst, buff));
            c = new BuffData.Control(false, false, c.moveFactor());
            if (!c.any()) {
                return;
            }
        }
        double now = now();
        double until = now + durMs / 1000.0;
        if (c.noMove()) {
            boolean moving = m.seg != null || m.homing != null;
            m.holdUntil = Math.max(m.holdUntil, until);
            if (c.noAct()) {
                m.stunUntil = Math.max(m.stunUntil, until);
            }
            double[] p = m.settle(now);
            if (moving) {
                s.quiet("PcIntelMoveStop", GameMessages.moveStop(m.inst, m.moveSeq, (int) p[0], (int) p[1]));
            }
        }
        if (c.moveFactor() < 1.0) {
            m.slowFactor = Math.min(m.slowUntil > now ? m.slowFactor : 1.0, c.moveFactor());
            m.slowUntil = Math.max(m.slowUntil, until);
        }
        s.log(String.format("AI DEBUFF 0x%08X buff %d %d ms: %s%s%s", m.inst, buff, durMs, c.noAct() ? "stun " : "",
                c.noMove() ? "no move " : "", c.moveFactor() < 1.0 ? "speed x" + c.moveFactor() : ""));
    }

    // ---- leash / return ---------------------------------------------------------------------------------------------------

    /** aggro release: state 6 + PcIntelMoveTo home along the collide-and-slide legs (NOT a respawn). */
    public void leash(LiveMonster m) {
        double[] p0 = m.settle(now());
        int hx = r(m.home[0]);
        int hy = r(m.home[1]);
        List<int[]> legs;
        if (s.services().moveGrids().of(s.curMap()) != null) {
            // one leg: the client finds its own way; a blocked home is replaced by the nearest free point (WORK.md 4.122)
            int[] end = gridEnd(m, (int) p0[0], (int) p0[1], hx, hy);
            legs = List.of(new int[] {(int) p0[0], (int) p0[1], end == null ? (int) p0[0] : end[0], end == null ? (int) p0[1] : end[1]});
        } else {
            legs = collision.monsterLegs(s.curMap(), (int) p0[0], (int) p0[1], hx, hy);
        }
        if (legs.isEmpty()) {
            legs = List.of(new int[] {(int) p0[0], (int) p0[1], hx, hy});
        }
        m.state = LiveMonster.State.RETURN;
        s.monsterScripts().reset(m);
        clearScript(m);
        int[] a = legs.get(0);
        m.seg = new LiveMonster.Segment(a[0], a[1], a[2], a[3], now(), m.walk == null ? 1 : m.walk);
        double[] pp = s.playerPos() == null ? new double[2] : s.playerPos();
        s.log(String.format("AI LEASH 0x%08X (aggro release): server pos (%d,%d) player (%d,%d) dist %.1f > leash %.0f -> return to spawn (%d,%d)",
                m.inst, (int) p0[0], (int) p0[1], (int) pp[0], (int) pp[1], Math.hypot(pp[0] - p0[0], pp[1] - p0[1]), leash, hx, hy));
        s.send("PdIntelChangeState", GameMessages.intelChangeState(m.inst, 6, 0), String.format("gen(monster 0x%08X leash state 6)", m.inst));
        stateLog(m, 6, "aggro release -> return to spawn");
        double walk = m.walk == null ? 1 : m.walk;
        s.send("PcIntelMoveTo", GameMessages.moveTo(m.inst, m.moveSeq, a[0], a[1], a[2], a[3], walk), "gen(return home " + hx + "," + hy + ")");
        returnLegs(m, legs, 0, s.zoneGen(), walk);
    }

    private void returnLegs(LiveMonster m, List<int[]> legs, int i, int gen, double walk) {
        int[] l = legs.get(i);
        double dur = Math.hypot(l[2] - l[0], l[3] - l[1]) / walk;
        s.after(dur, () -> {
            if (!s.atZone(gen) || m.state != LiveMonster.State.RETURN) {
                return;
            }
            if (i + 1 < legs.size()) {
                int[] n = legs.get(i + 1);
                m.seg = new LiveMonster.Segment(n[0], n[1], n[2], n[3], now(), walk);
                s.quiet("PcIntelMoveTo", GameMessages.moveTo(m.inst, m.moveSeq, n[0], n[1], n[2], n[3], walk));
                returnLegs(m, legs, i + 1, gen, walk);
            } else {
                m.settle(now());
                m.state = LiveMonster.State.IDLE;
                s.log(String.format("AI 0x%08X return finished at spawn: no state packet sent (client keeps state 6)", m.inst));
            }
        });
    }

    // ---- combat condition ---------------------------------------------------------------------------------------------

    private void combat(boolean on) {
        if (on && !combatOn) {
            combatOn = true;
            s.send("PdCombatCondition", GameMessages.combatCondition(s.playerId(), true), "gen(combat on)");
            watchCombat(s.zoneGen(), new double[] {-1});
        }
    }

    private void watchCombat(int gen, double[] quietSince) {
        s.after(0.5, () -> {
            if (!s.atZone(gen) || !combatOn) {
                combatOn = false;
                return;
            }
            boolean busy = s.zoneMonsters().values().stream().anyMatch(LiveMonster::engaged);
            double now = now();
            if (busy) {
                quietSince[0] = -1;
            } else if (quietSince[0] < 0) {
                quietSince[0] = now;
            } else if (now - quietSince[0] >= COMBAT_OFF_S) {
                combatOn = false;
                s.send("PdCombatCondition", GameMessages.combatCondition(s.playerId(), false), "gen(combat off)");
                return;
            }
            watchCombat(gen, quietSince);
        });
    }

    /** a new zone ends the combat state without a packet (the reference's watcher just stops). */
    void zoneChanged() {
        combatOn = false;
    }

    // ---- player position --------------------------------------------------------------------------------------------

    /** advance every homing chase to now (before taking a new player position). */
    void homingTick() {
        double now = now();
        s.zoneMonsters().values().stream().filter(m -> m.homing != null).forEach(m -> m.position(now));
    }

    /** after a position report: leash far chasers, re-send approaches, unprovoked sight. */
    void positionReport() {
        if (!enabled()) {
            return;
        }
        double[] pp = s.playerPos();
        double now = now();
        for (LiveMonster m : new ArrayList<>(s.zoneMonsters().values())) {
            if (m.state == LiveMonster.State.CHASE) {
                double[] p = m.position(now);
                if (m.taunt == null && Math.hypot(p[0] - pp[0], p[1] - pp[1]) > leash) {
                    leash(m);
                } else if (now - m.chaseTime >= chaseResend() && now >= m.stayUntil) {
                    aggro(m, targetPos(m), false);
                }
            }
        }
        sightScan("position report");
    }

    /** periodic sight check: a standing player sends no positions, monsters must still notice him (K 2026-10-05). */
    void startSightLoop() {
        if (sightLoopStarted) {
            return;
        }
        sightLoopStarted = true;
        s.every(SIGHT_CHECK_S, () -> {
            if (enabled() && s.playerPos() != null && !s.player().isDead()) {
                sightScan("periodic check " + SIGHT_CHECK_S + " s");
            }
        });
    }

    private void sightScan(String how) {
        double[] pp = s.playerPos();
        if (pp == null || s.player().isDead()) {
            return;
        }
        long busy = s.zoneMonsters().values().stream().filter(m -> m.sightAggro && m.engaged() && m.hp > 0).count();
        if (busy >= sightMax) {
            return;
        }
        LiveMonster best = null;
        double bestD = 0;
        double now = now();
        int plevel = s.player().level();
        for (LiveMonster m : s.zoneMonsters().values()) {
            double range = levelGap != 0 && plevel - m.level >= levelGap ? lowRange : aggroRange;
            if (m.state == LiveMonster.State.IDLE && m.aggressive && m.hp > 0) {
                double[] p = m.position(now);
                double d = Math.hypot(p[0] - pp[0], p[1] - pp[1]);
                if (d <= range && (best == null || d < bestD) && !collision.sightBlocked(s.curMap(), p[0], p[1], pp[0], pp[1])) {
                    best = m;
                    bestD = d;
                }
            }
        }
        if (best != null) {
            double[] p = best.position(now);
            s.log(String.format("AGGRO DETECT monster 0x%08X %d L%d | player L%d (%.2f, %.2f) | monster (%.2f, %.2f) | distance %.2f world "
                            + "(detection radius %.2f, leash %.2f) | via %s, %d already chasing", best.inst, best.monsterId, best.level, plevel,
                    pp[0] / 4, pp[1] / 4, p[0] / 4, p[1] / 4, bestD / 4, aggroRange / 4, leash / 4, how, busy));
            best.sightAggro = true;
            alert(best);
            packAlert(best, "pack member noticed the player");
        }
    }

    /**
     * pack aggro: the monsters one map file point spawned are one pack - when one is hit or notices the player, the idle
     * others within 6 world units turn too (T3 2/2, T1 'group?' 5 cases). Captured-snapshot monsters without a point:
     * the same monster id. --pack-aggro off disables it.
     */
    public void packAlert(LiveMonster m, String why) {
        if (!s.options().packAggro() || !enabled()) {
            return;
        }
        Object pt = m.spawn != null ? m.spawn.point : null;
        double[] p0 = m.position(now());
        for (LiveMonster o : new ArrayList<>(s.zoneMonsters().values())) {
            if (o == m || o.state != LiveMonster.State.IDLE || o.hp <= 0) {
                continue;
            }
            Object op = o.spawn != null ? o.spawn.point : null;
            boolean same = pt != null ? op == pt : o.monsterId == m.monsterId;
            if (!same) {
                continue;
            }
            double[] p = o.position(now());
            if (Math.hypot(p[0] - p0[0], p[1] - p0[1]) <= PACK_RANGE) {
                s.log(String.format("AGGRO PACK 0x%08X joins 0x%08X (%s)", o.inst, m.inst, why));
                alert(o);
            }
        }
    }

    /** the client attacked the monster from far away from where the server has it: log the divergence. */
    public void hitCheck(LiveMonster m) {
        double[] pp = s.playerPos();
        if (pp == null) {
            return;
        }
        double[] p = m.position(now());
        double d = Math.hypot(pp[0] - p[0], pp[1] - p[1]);
        if (d > HIT_DIVERGENCE) {
            s.log(String.format("AI DIVERGENCE 0x%08X hit by the player at (%d,%d) but server pos (%d,%d) dist %.1f",
                    m.inst, (int) pp[0], (int) pp[1], (int) p[0], (int) p[1], d));
        }
    }

    void stateLog(LiveMonster m, int state, String why) {
        double[] p = m.position(now());
        double[] pp = s.playerPos() == null ? new double[2] : s.playerPos();
        s.log(String.format("AI STATE 0x%08X -> %d %s (%s): server pos (%d,%d) player (%d,%d) dist %.1f home dist %.1f leash %.0f hp %d/%d",
                m.inst, state, STATE_NAMES.getOrDefault(state, "?"), why, (int) p[0], (int) p[1], (int) pp[0], (int) pp[1],
                Math.hypot(pp[0] - p[0], pp[1] - p[1]), Math.hypot(m.home[0] - p[0], m.home[1] - p[1]), leash, m.hp, m.maxHp));
    }

    /** a monster's HP went down by the player (client Dd hit or server area hit): reaction, death, respawn. */
    public void afterHit(LiveMonster m) {
        s.loot().durabilityLoss("durabilityLossChanceAtk", new int[] {16}, "hit dealt");
        if (m.hp > 0) {
            s.minions().assist(m);
            s.guardians().ownerHit(m);
        }
        afterDamage(m);
    }

    /** a monster's HP went down (player or pet): reaction, death, respawn. */
    public void afterDamage(LiveMonster m) {
        s.mark("COMBAT");
        if (m.hp > 0) {
            s.monsterScripts().hpChanged(m);
        }
        if (m.hp > 0 && enabled()) {
            hitCheck(m);
            alert(m);
            packAlert(m, "pack member hit");
        }
        if (m.hp == 0) {
            s.monsterScripts().died(m);
            m.settle(now());
            m.state = LiveMonster.State.DEAD;
            s.send("PdIntelChangeState", GameMessages.intelDead(m.inst), String.format("gen(combat death 0x%08X)", m.inst));
            stateLog(m, 8, "death");
            s.mark("MONSTER_DEATH");
            s.loot().onKill(m);
            int gen = s.zoneGen();
            s.after(REMOVE_AFTER_DEATH_S, () -> {
                if (s.atZone(gen)) {
                    s.send("PcZoRemove", GameMessages.zoRemove(m.inst), String.format("gen(combat remove 0x%08X)", m.inst));
                }
            });
            if (s.curMap() != null && dev.everplanet.server.world.MapIds.isDungeon(s.curMap())) {
                // instance dungeons do not respawn although their scene spawn points carry regenTime (T3 bug report #14, fixed there)
                s.log(String.format("monster 0x%08X: instance dungeon - no respawn", m.inst));
            } else if (m.regenMs != null) {
                s.after(m.regenMs / 1000.0, () -> respawn(m, gen));
            } else {
                s.log(String.format("monster 0x%08X: regen time UNKNOWN (no instance rule for this map) - no respawn", m.inst));
            }
        }
    }

    /**
     * a field monster that was turned into an NPC for a while comes back at its spawn point with full HP when the NPC's
     * life ends (T3 #59 '임시변환 종료 시 장면 필드 몬스터를 전체HP로 재생').
     */
    public void returnAfter(LiveMonster m, double secs) {
        int gen = s.zoneGen();
        s.after(secs, () -> {
            if (s.atZone(gen) && !s.zoneMonsters().containsKey(m.inst)) {
                s.zoneMonsters().put(m.inst, m);
                respawn(m, gen);
            }
        });
    }

    private void respawn(LiveMonster m, int gen) {
        if (!s.atZone(gen) || s.zoneMonsters().get(m.inst) != m) {
            return;
        }
        if (m.spawn != null && s.options().monsterRanks() && m.spawn.source.startsWith("world")) {
            int rank = SpawnRoller.rank(m.spawn.point, m.monsterId, s.data().combat(), true, s.rng());
            Integer hp = s.data().combat().monsterMaxHp(m.monsterId, m.level, rank);
            double k = s.dungeons().mod("hp");
            m.spawn.reroll(rank, hp == null || k == 1.0 ? hp : Integer.valueOf((int) Math.round(hp * k)));
            Integer mx = m.spawn.maxHp();
            if (mx != null) {
                m.maxHp = mx;
            }
        }
        m.hp = m.maxHp;
        m.tauntInst = 0;
        m.taunt = null;
        m.hpEventsRun.clear();
        clearScript(m);
        m.pos = m.appearPos.clone();
        m.seg = null;
        m.homing = null;
        m.state = LiveMonster.State.IDLE;
        m.sightAggro = false;
        byte[] app = m.spawn != null ? m.spawn.appear() : WorldMessages.monsterAppear(m.inst, m.monsterId, m.level, m.maxHp,
                (int) m.appearPos[0], (int) m.appearPos[1], 0);
        s.send("PcMonsterAppear", app, String.format("world(RESPAWN after death 0x%08X after %d ms at its spawn position, full HP)", m.inst, m.regenMs));
        s.mark("MONSTER_RESPAWN");
    }

    /** a new life / a reset: the AI script's state is gone (iParam, uParam, stay, approach, partner). */
    private static void clearScript(LiveMonster m) {
        m.iParam.clear();
        m.uParam.clear();
        m.stayUntil = 0;
        m.approachRange = 0;
        m.follow = null;
        m.queuedSkill = 0;
    }

    /** reactor PiMonsterAwake: monsters of an id within a radius around a point turn on the player. */
    public void awake(long monsterId, double x, double y, double radius) {
        for (LiveMonster m : new ArrayList<>(s.zoneMonsters().values())) {
            if (m.monsterId == monsterId && m.hp > 0 && Math.hypot(m.pos[0] - x, m.pos[1] - y) <= radius) {
                alert(m);
            }
        }
    }
}
