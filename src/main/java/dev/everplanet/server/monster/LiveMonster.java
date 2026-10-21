package dev.everplanet.server.monster;

import dev.everplanet.server.world.Spawns;

/**
 * A monster in the player's current zone: HP and the server-owned position (Python reference: the per-monster dicts
 * of ep_server.Conn.monsters).
 *
 * <p>The server owns every monster position: {@link #pos} plus the active movement (a straight segment or a homing
 * chase). The position at any moment is the interpolation along that movement - the same thing the client draws -
 * so drops, the next move's start and approaches start where the client shows the monster (no snapping).
 * All fields are touched only on the owning session's thread.
 */
public final class LiveMonster {

    public enum State { IDLE, ALERT, CHASE, RETURN, DEAD }

    /** straight move from (x0, y0) to (x1, y1) started at t0 (seconds) at speed (packet units / s). */
    public record Segment(double x0, double y0, double x1, double y1, double t0, double speed) {

        public double length() {
            return Math.hypot(x1 - x0, y1 - y0);
        }

        public double arrival() {
            return t0 + (speed > 0 ? length() / speed : 0);
        }
    }

    public final long inst;
    public final long monsterId;
    public final int level;
    /** world spawn (rank, spawn point), or null for a summoned monster. */
    public final Spawns.Monster spawn;
    public final Long regenMs;
    public final double[] appearPos;
    public final double[] home;
    public final String idleType;
    public final Double walk;
    public final Double run;
    public final boolean aggressive;
    public final boolean summoned;

    public int hp;
    public int maxHp;
    public State state = State.IDLE;
    public double[] pos;
    public Segment seg;
    public Homing homing;
    /**
     * movement sequence of the PcIntelMove* messages (u32 after inst): a knockback record carries the next one and every
     * later move must use it (T1 0x5172a0: the client queues a newer sequence, drops an older one; T3 0 -> 1 -> 2).
     */
    public int moveSeq;
    public boolean attacking;
    public boolean sightAggro;
    public double alertTime;
    public double chaseTime;
    /** buff elements the player's skills put on this monster: buff group -> {element serial, buff id}. */
    public final java.util.Map<Long, long[]> debuffs = new java.util.HashMap<>();
    /** hits left of 쇼크-like debuffs (BuffTable b22 count): buff group -> hits. */
    public final java.util.Map<Long, Integer> shockLeft = new java.util.HashMap<>();
    /** debuffs (seconds of the session clock): no move until, no action until, slowed by slowFactor until. */
    public double holdUntil;
    public double stunUntil;
    public double slowUntil;
    public double slowFactor = 1.0;
    /** a decoy / pet the monster attacks instead of the player (0 = the player) and where it stands. */
    public long tauntInst;
    public Homing.Target taunt;
    /** MonsterTable b31 HP events already run in this life (index in the record). */
    public final java.util.Set<Integer> hpEventsRun = new java.util.HashSet<>();
    /** a skill an HP event / script wants cast next (u64), 0 = none. */
    public long queuedSkill;
    /** Lua AI context: iParam / uParam slots, stay until (s), approach range override (packet units, 0 = the default). */
    public final java.util.Map<Integer, Long> iParam = new java.util.HashMap<>();
    public final java.util.Map<Integer, Long> uParam = new java.util.HashMap<>();
    public double stayUntil;
    public double approachRange;
    /** the partner monster the AI script walks to (setMoveToUnit), or null. */
    public LiveMonster follow;

    public LiveMonster(long inst, long monsterId, int level, Spawns.Monster spawn, int maxHp, Long regenMs, double[] appearPos,
                       double[] home, String idleType, Double walk, Double run, boolean aggressive, boolean summoned) {
        this.inst = inst;
        this.monsterId = monsterId;
        this.level = level;
        this.spawn = spawn;
        this.maxHp = maxHp;
        this.hp = maxHp;
        this.regenMs = regenMs;
        this.appearPos = appearPos.clone();
        this.pos = appearPos.clone();
        this.home = home.clone();
        this.idleType = idleType;
        this.walk = walk;
        this.run = run;
        this.aggressive = aggressive;
        this.summoned = summoned;
    }

    public int rank() {
        return spawn == null ? 0 : spawn.rank();
    }

    public boolean held(double now) {
        return now < holdUntil;
    }

    public boolean stunned(double now) {
        return now < stunUntil;
    }

    /** a base speed under the current slow. */
    public double speed(double base, double now) {
        return now < slowUntil ? base * slowFactor : base;
    }

    public boolean alive() {
        return hp > 0;
    }

    public boolean engaged() {
        return state == State.ALERT || state == State.CHASE;
    }

    /** current position: along the active segment, or the homing chase (packet units). */
    public double[] position(double now) {
        if (homing != null) {
            return homing.advance(now);
        }
        if (seg == null) {
            return pos.clone();
        }
        double d = seg.length();
        double f = d == 0 || seg.speed() <= 0 ? 1.0 : Math.min(1.0, (now - seg.t0()) * seg.speed() / d);
        return new double[] {seg.x0() + (seg.x1() - seg.x0()) * f, seg.y0() + (seg.y1() - seg.y0()) * f};
    }

    /** freezes the monster where it is now (ends the segment / chase); returns the rounded position. */
    public double[] settle(double now) {
        double[] p = position(now);
        pos = new double[] {Math.rint(p[0]), Math.rint(p[1])};
        seg = null;
        homing = null;
        return pos.clone();
    }

    /**
     * Homing chase = the ORIGINAL CLIENT's chase (K 0x6ffb90 = T1 0x5172a0 CzIntel::setMoveTo): every frame the client
     * moves the monster towards the target's LIVE position at the run speed and stops within range. The server keeps
     * the same model (target = the player's last PuChaPosNotify) so the next approach starts where the client shows
     * the monster (a start more than 8 packet units off makes the client teleport it).
     */
    public static final class Homing {
        public interface Target {
            double[] position();
        }

        public interface Blocker {
            double[] block(double x0, double y0, double x1, double y1);
        }

        private double x;
        private double y;
        private double t;
        private final double speed;
        private final double range;
        private final Target target;
        private final Blocker blocker;
        public Double arriveTime;

        public Homing(double x, double y, double t, double speed, double range, Target target, Blocker blocker) {
            this.x = x;
            this.y = y;
            this.t = t;
            this.speed = speed;
            this.range = range;
            this.target = target;
            this.blocker = blocker;
        }

        public double[] advance(double now) {
            double[] tgt = target == null ? null : target.position();
            double nx = x;
            double ny = y;
            if (tgt != null && now > t) {
                double dx = tgt[0] - x;
                double dy = tgt[1] - y;
                double d = Math.hypot(dx, dy);
                double step = Math.min(speed * (now - t), Math.max(0.0, d - range));
                if (d > 0 && step > 0) {
                    nx = x + dx / d * step;
                    ny = y + dy / d * step;
                    if (blocker != null && step > 0.5) {
                        double[] b = blocker.block(x, y, nx, ny);
                        nx = b[0];
                        ny = b[1];
                    }
                }
                if (d - step <= range + 0.01 && arriveTime == null) {
                    arriveTime = now;
                } else if (d - step > range + 4.0) {       // the player got > 1 world unit away again
                    arriveTime = null;
                }
            }
            x = nx;
            y = ny;
            t = now;
            return new double[] {x, y};
        }
    }
}
