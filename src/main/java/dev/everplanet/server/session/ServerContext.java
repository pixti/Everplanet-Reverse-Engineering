package dev.everplanet.server.session;

import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.fixture.T1LoginProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * State shared by all connections of one server process (Python reference: ep_server.Shared, the part used
 * so far). Each field is either immutable or a thread-safe type, so connection threads use it without a
 * global lock; the milestone list is the only plain collection and is guarded by {@code synchronized}.
 */
public final class ServerContext {

    private static final Logger LOG = Logger.getLogger(ServerContext.class.getName());

    private final ServerConfig config;
    private final T1LoginProfile profile;
    private final ServerClock clock;
    private final TokenRegistry tokens = new TokenRegistry();
    private final AtomicInteger nextConnectionId = new AtomicInteger();
    private final List<Milestone> reached = new ArrayList<>();
    private final int worldPort;
    private final int gamePort;

    /**
     * @param listenPort the port actually bound (differs from the config when it asked for port 0)
     */
    public ServerContext(ServerConfig config, T1LoginProfile profile, ServerClock clock, int listenPort) {
        this.config = config;
        this.profile = profile;
        this.clock = clock;
        this.worldPort = config.worldPort() != 0 ? config.worldPort() : listenPort;
        this.gamePort = config.gamePort() != 0 ? config.gamePort() : listenPort;
    }

    public ServerConfig config() {
        return config;
    }

    public T1LoginProfile profile() {
        return profile;
    }

    public ServerClock clock() {
        return clock;
    }

    public TokenRegistry tokens() {
        return tokens;
    }

    public int worldPort() {
        return worldPort;
    }

    public int gamePort() {
        return gamePort;
    }

    public int newConnectionId() {
        return nextConnectionId.incrementAndGet();
    }

    public void mark(Milestone m, int connectionId) {
        synchronized (reached) {
            if (!reached.contains(m)) {
                reached.add(m);
            }
        }
        LOG.info(String.format("  ** MILESTONE %-16s (conn %d)", m, connectionId));
    }

    public boolean hasReached(Milestone m) {
        synchronized (reached) {
            return reached.contains(m);
        }
    }

    /** milestones in the order reached (a copy). */
    public List<Milestone> reached() {
        synchronized (reached) {
            return List.copyOf(reached);
        }
    }
}
