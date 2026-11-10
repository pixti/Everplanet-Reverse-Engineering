package dev.everplanet.server.character;

/**
 * One buff on the character (group = BuffTable b1, else the buff id; a newer buff of the same group replaces it).
 *
 * <p>Mutable on purpose: the tick and the timer flag are filled in when the buff is re-sent after a zone change.
 * Instances are only touched by game tasks (under the server-wide game lock, ActiveCharacter) or under the character's
 * monitor.
 */
public final class ActiveBuff {

    public final long group;
    public final long serial;
    public final long buff;
    /** start wall time, seconds. */
    public final double startTime;
    /** duration ms, 0 = permanent. */
    public final long durationMs;
    /** server tick at the start (PdStatArchive element), null until known (restored after a relog). */
    public Long tick;
    /** an expiry timer is running for this buff. */
    public boolean timerStarted;
    /** region id / reactor area key the buff belongs to (removed when the region is left), or null. */
    public Object region;
    /** follow-up buff attached when this one runs out (BuffTable b18 with b19 = 0), or null. */
    public Long next;
    /** stack count (1..BuffTable b11 maxStackAmount): the u8 at element +0x10. */
    public int stacks = 1;

    public ActiveBuff(long group, long serial, long buff, double startTime, long durationMs, Long tick, boolean timerStarted) {
        this.group = group;
        this.serial = serial;
        this.buff = buff;
        this.startTime = startTime;
        this.durationMs = durationMs;
        this.tick = tick;
        this.timerStarted = timerStarted;
    }

    /** remaining seconds at {@code now}, or null for a permanent buff. */
    public Double remainingSeconds(double now) {
        return durationMs > 0 ? durationMs / 1000.0 - (now - startTime) : null;
    }
}
