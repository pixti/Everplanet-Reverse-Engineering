package dev.everplanet.server.session;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * The one server clock of the protocol: milliseconds since this server started, as a wrapping u32.
 * Used by PrSyncTick (high dword) and PdChaMoveZone field2 (zone creation tick).
 *
 * <p>Python reference: wire.server_tick_ms + World.zone_tick. {@code System.nanoTime} is monotonic (not
 * affected by wall-clock changes), like Python's {@code time.monotonic}.
 *
 * <p>The time source is injectable ({@link LongSupplier} of nanoseconds) so tests can use a fixed clock.
 */
public final class ServerClock {

    private final LongSupplier nanoTime;
    private final long startNanos;
    // per-map zone creation tick; ConcurrentHashMap.computeIfAbsent is atomic, so two connections entering
    // the same map at once still agree on one value
    private final Map<Long, Long> zoneTicks = new ConcurrentHashMap<>();

    public ServerClock() {
        this(System::nanoTime);
    }

    public ServerClock(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.startNanos = nanoTime.getAsLong();
    }

    /** server tick in ms, u32 (wraps after ~49.7 days like the client's own tick). */
    public long tickMs() {
        return ((nanoTime.getAsLong() - startNanos) / 1_000_000L) & 0xffffffffL;
    }

    /** tick at which the zone of {@code mapId} was first entered (zones live as long as the server). */
    public long zoneTick(long mapId) {
        return zoneTicks.computeIfAbsent(mapId, m -> tickMs());
    }

    /** a fresh instance of a map (instance dungeon re-entry) gets a new creation tick. */
    public void resetZone(long mapId) {
        zoneTicks.remove(mapId);
    }
}
