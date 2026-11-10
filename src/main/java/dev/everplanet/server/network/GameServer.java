package dev.everplanet.server.network;

import dev.everplanet.server.character.CharacterStore;
import dev.everplanet.server.config.GameOptions;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.game.AchievementHandlers;
import dev.everplanet.server.game.ActiveCharacter;
import dev.everplanet.server.game.CashShopHandlers;
import dev.everplanet.server.game.MonsterCardHandlers;
import dev.everplanet.server.game.PetHandlers;
import dev.everplanet.server.game.EsaleHandlers;
import dev.everplanet.server.game.SocialHandlers;
import dev.everplanet.server.game.CraftHandlers;
import dev.everplanet.server.game.EntryHandlers;
import dev.everplanet.server.game.GameServices;
import dev.everplanet.server.game.ItemHandlers;
import dev.everplanet.server.game.MailHandlers;
import dev.everplanet.server.game.MovementHandlers;
import dev.everplanet.server.game.NpcHandlers;
import dev.everplanet.server.game.ProfessionHandlers;
import dev.everplanet.server.game.SkillHandlers;
import dev.everplanet.server.protocol.MessageNames;
import dev.everplanet.server.session.ServerClock;
import dev.everplanet.server.session.ServerContext;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * TCP listener: one accept thread, one virtual thread per client connection (reader) plus the connection's own
 * scheduler (see {@link ClientConnection}).
 *
 * <p>Why blocking sockets + virtual threads instead of NIO selectors or Netty: the protocol is a simple length-prefixed
 * stream and the server has one local player. A sequential reader per connection keeps the code readable; virtual
 * threads make a blocked reader cheap. Netty would add a dependency and callback-style code without a benefit here.
 */
public final class GameServer implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(GameServer.class.getName());
    /** how long the stop save waits for a running game task (the Windows console close allows about 5 s in all). */
    private static final Duration STOP_SAVE_WAIT = Duration.ofSeconds(3);

    private final ServerSocket serverSocket;
    private final ServerContext context;
    private final MessageDispatcher dispatcher;
    private final MessageNames names;
    private final Set<ClientConnection> connections = ConcurrentHashMap.newKeySet();
    private final Thread acceptThread;
    private final ScheduledExecutorService autosave;
    private AdminServer admin;

    private GameServer(ServerSocket serverSocket, ServerContext context, MessageDispatcher dispatcher, MessageNames names) {
        this.serverSocket = serverSocket;
        this.context = context;
        this.dispatcher = dispatcher;
        this.names = names;
        this.acceptThread = Thread.ofPlatform().name("accept").daemon(true).unstarted(this::acceptLoop);
        this.autosave = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("autosave").daemon(true).factory());
    }

    /**
     * Loads the required data, binds the port and starts accepting.
     *
     * @throws IOException missing / unreadable reference data or the port cannot be bound
     */
    public static GameServer start(ServerConfig config) throws IOException {
        if (!Files.isRegularFile(config.loginFixture())) {
            throw new IOException("capture fixture not found: " + config.loginFixture().toAbsolutePath().normalize()
                    + " (set --reference-root to the EverPlanet reference project)");
        }
        GameOptions game = config.game();
        RandomGenerator rng = game.seed() != null ? new Random(game.seed()) : new Random();
        GameServices services = new GameServices(config, rng);
        CharacterStore store = new CharacterStore(game.saveDir(), game.save());
        Path importFrom = game.importSaves() != null ? game.importSaves()
                : config.referenceRoot().resolve(Path.of("tools", "local_server", "saves"));
        int imported = store.importFrom(importFrom);
        if (imported > 0) {
            LOG.info("SAVE first run: " + imported + " save files copied from " + importFrom.toAbsolutePath().normalize() + " (source unchanged)");
        }
        ActiveCharacter character = new ActiveCharacter(services.data(), store, "local");

        ServerSocket socket = new ServerSocket(config.port(), 16, InetAddress.getByName(config.host()));
        try {
            ServerContext ctx = new ServerContext(config, services, character, new ServerClock(), rng, socket.getLocalPort());
            MessageDispatcher dispatcher = new MessageDispatcher();
            new EntryHandlers(ctx).register(dispatcher);
            new MovementHandlers().register(dispatcher);
            new NpcHandlers().register(dispatcher);
            new ItemHandlers().register(dispatcher);
            new SkillHandlers().register(dispatcher);
            new ProfessionHandlers().register(dispatcher);
            new CraftHandlers().register(dispatcher);
            new dev.everplanet.server.game.MagicStoneHandlers().register(dispatcher);
            new dev.everplanet.server.game.ScrollHandlers().register(dispatcher);
            new dev.everplanet.server.game.OfflineAnswers().register(dispatcher);
            new dev.everplanet.server.game.GmHandlers().register(dispatcher);
            new dev.everplanet.server.game.SafePinHandlers().register(dispatcher);
            new MailHandlers(ctx).register(dispatcher);
            new AchievementHandlers().register(dispatcher);
            new CashShopHandlers(ctx).register(dispatcher);
            new SocialHandlers().register(dispatcher);
            new EsaleHandlers().register(dispatcher);
            new MonsterCardHandlers().register(dispatcher);
            new PetHandlers().register(dispatcher);
            dispatcher.freeze();
            MessageNames names = Files.isRegularFile(config.protoCatalog())
                    ? MessageNames.load(config.protoCatalog(), dispatcher.handledNames())
                    : MessageNames.of(dispatcher.handledNames());
            GameServer server = new GameServer(socket, ctx, dispatcher, names);
            server.acceptThread.start();
            if (game.adminPort() > 0) {
                try {
                    server.admin = AdminServer.start(game.adminPort(), ctx);
                } catch (IOException e) {
                    LOG.warning("admin channel NOT started on port " + game.adminPort() + ": " + e.getMessage() + " (game server unaffected)");
                }
            }
            if (game.save() && game.autosaveSeconds() > 0) {
                long ms = (long) (game.autosaveSeconds() * 1000);
                server.autosave.scheduleWithFixedDelay(() -> {
                    try {
                        character.autosave();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();     // server stop (shutdownNow) while waiting for a game task
                    }
                }, ms, ms, TimeUnit.MILLISECONDS);
            }
            LOG.info(String.format("listening on %s:%d (plaintext, key 0), world/game advertised as %s:%d/%d, %d class names, %d handlers, character %d %s",
                    config.host(), socket.getLocalPort(), config.publicHost(), ctx.worldPort(), ctx.gamePort(), names.size(),
                    dispatcher.handledNames().size(), character.get().charId(), character.get().name()));
            return server;
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket s = serverSocket.accept();
                ClientConnection c = new ClientConnection(s, context, dispatcher, names);
                connections.add(c);
                Thread.ofVirtual().name("conn-" + c.id()).start(() -> {
                    try {
                        c.run();
                    } finally {
                        connections.remove(c);
                    }
                });
            } catch (IOException e) {
                if (!serverSocket.isClosed()) {
                    LOG.warning("accept failed: " + e.getMessage());
                }
            }
        }
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    /** the request classes this server answers or accepts. */
    public Set<String> handledNames() {
        return dispatcher.handledNames();
    }

    /** the admin channel, or null when it is off. */
    public AdminServer admin() {
        return admin;
    }

    public ServerContext context() {
        return context;
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        if (admin != null) {
            admin.close();
        }
        // the sockets first: a game task blocked in a send then fails and releases the game lock
        connections.forEach(ClientConnection::close);
        autosave.shutdownNow();
        context.character().saveFinal("server stop", STOP_SAVE_WAIT);
        LOG.info("milestones reached: " + context.reached());
    }
}
