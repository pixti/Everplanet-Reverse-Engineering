package dev.everplanet.server.session;

import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.fixture.T1LoginProfile;
import dev.everplanet.server.game.ActiveCharacter;
import dev.everplanet.server.game.GameServices;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * State shared by all connections of one server process (Python reference: ep_server.Shared). Each field is either
 * immutable or thread-safe; the milestone list is guarded by {@code synchronized}. The character state behind
 * {@link #character()} is guarded by the server-wide {@link #gameLock()}, which every connection task already holds.
 */
public final class ServerContext {

    private static final Logger LOG = Logger.getLogger(ServerContext.class.getName());

    /** ground item instances (T1 server 0x6000xxxx), area-skill instances, summoned monsters (T1 0x50xxxxxx). */
    private static final long ITEM_INST_BASE = 0x60100000L;
    private static final long AREA_INST_BASE = 0x7fff0000L;
    private static final long SUMMON_INST_BASE = 0x500B0000L;

    private final ServerConfig config;
    private final GameServices services;
    private final ActiveCharacter character;
    private final ServerClock clock;
    private final RandomGenerator rng;
    private final TokenRegistry tokens = new TokenRegistry();
    private final AtomicInteger nextConnectionId = new AtomicInteger();
    private final AtomicLong nextItemInst = new AtomicLong(ITEM_INST_BASE);
    private final AtomicLong nextAreaInst = new AtomicLong(AREA_INST_BASE);
    private final AtomicLong nextSummonInst = new AtomicLong(SUMMON_INST_BASE);
    private final List<String> reached = new ArrayList<>();
    private final int worldPort;
    private final int gamePort;
    private volatile Object gameConnection;
    private final AtomicBoolean startMapTaken = new AtomicBoolean();

    /**
     * @param listenPort the port actually bound (differs from the config when it asked for port 0)
     */
    public ServerContext(ServerConfig config, GameServices services, ActiveCharacter character, ServerClock clock, RandomGenerator rng,
                         int listenPort) {
        this.config = config;
        this.services = services;
        this.character = character;
        this.clock = clock;
        this.rng = rng;
        this.worldPort = config.worldPort() != 0 ? config.worldPort() : listenPort;
        this.gamePort = config.gamePort() != 0 ? config.gamePort() : listenPort;
    }

    public ServerConfig config() {
        return config;
    }

    public GameServices services() {
        return services;
    }

    public T1LoginProfile profile() {
        return services.loginProfile();
    }

    public ActiveCharacter character() {
        return character;
    }

    /** the server-wide game lock every connection task holds ({@link ActiveCharacter#lock()}, REVIEW 26.1). */
    public ReentrantLock gameLock() {
        return character.lock();
    }

    public ServerClock clock() {
        return clock;
    }

    /** shared random source (spawns, drops, rolls). Thread-safe implementations only (SplittableRandom is not). */
    public RandomGenerator rng() {
        return rng;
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

    public long newItemInstance() {
        return nextItemInst.incrementAndGet();
    }

    public long newAreaInstance() {
        return nextAreaInst.incrementAndGet();
    }

    public long newSummonInstance() {
        return nextSummonInst.incrementAndGet();
    }

    /** the connection currently in the game (admin target), or null. */
    public Object gameConnection() {
        return gameConnection;
    }

    public void setGameConnection(Object c) {
        gameConnection = c;
    }

    public void clearGameConnection(Object c) {
        if (gameConnection == c) {
            gameConnection = null;
        }
    }

    /** the test option --start-map applies to the first game-server entry only (reference: args.start_map = None). */
    public boolean takeStartMap() {
        return startMapTaken.compareAndSet(false, true);
    }

    public void mark(Milestone m, int connectionId) {
        mark(m.name(), connectionId);
    }

    /** a step reached (flow milestones and feature names, Python reference Shared.mark). */
    public void mark(String m, int connectionId) {
        boolean first;
        synchronized (reached) {
            first = !reached.contains(m);
            if (first) {
                reached.add(m);
            }
        }
        if (first) {
            LOG.info(String.format("  ** MILESTONE %-16s (conn %d)", m, connectionId));
        }
    }

    public boolean hasReached(Milestone m) {
        synchronized (reached) {
            return reached.contains(m.name());
        }
    }

    /** milestones in the order reached (a copy). */
    public List<String> reached() {
        synchronized (reached) {
            return List.copyOf(reached);
        }
    }
}
