package dev.everplanet.server.network;

import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.fixture.CaptureFixture;
import dev.everplanet.server.fixture.T1LoginProfile;
import dev.everplanet.server.flow.EntryFlow;
import dev.everplanet.server.protocol.MessageNames;
import dev.everplanet.server.session.ServerClock;
import dev.everplanet.server.session.ServerContext;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * TCP listener: one accept thread, one virtual thread per client connection.
 *
 * <p>Why blocking sockets + virtual threads (Java 21) instead of NIO selectors or Netty: the protocol is a
 * simple length-prefixed stream, the server has one local player, and game handlers block (timers, file
 * saves). Thread-per-connection keeps each connection's code sequential and readable; virtual threads make
 * a blocked thread cheap. Netty would add a dependency and callback-style code without a benefit at this scale.
 *
 * <p>{@link AutoCloseable}: tests start a server in try-with-resources and it is always shut down.
 */
public final class GameServer implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(GameServer.class.getName());

    private final ServerSocket serverSocket;
    private final ServerContext context;
    private final MessageDispatcher dispatcher;
    private final MessageNames names;
    private final Set<ClientConnection> connections = ConcurrentHashMap.newKeySet();
    private final Thread acceptThread;

    private GameServer(ServerSocket serverSocket, ServerContext context, MessageDispatcher dispatcher, MessageNames names) {
        this.serverSocket = serverSocket;
        this.context = context;
        this.dispatcher = dispatcher;
        this.names = names;
        this.acceptThread = Thread.ofPlatform().name("accept").daemon(true).unstarted(this::acceptLoop);
    }

    /**
     * Loads the required data, binds the port and starts accepting.
     *
     * @throws IOException missing / unreadable reference data or the port cannot be bound - the server does
     *                     not start half-configured
     */
    public static GameServer start(ServerConfig config) throws IOException {
        if (!Files.isRegularFile(config.loginFixture())) {
            throw new IOException("capture fixture not found: " + config.loginFixture().toAbsolutePath().normalize()
                    + " (set --reference-root to the EverPlanet reference project)");
        }
        T1LoginProfile profile = new T1LoginProfile(CaptureFixture.load(config.loginFixture()), config.pin2());

        ServerSocket socket = new ServerSocket(config.port(), 16, InetAddress.getByName(config.host()));
        try {
            ServerContext ctx = new ServerContext(config, profile, new ServerClock(), socket.getLocalPort());
            MessageDispatcher dispatcher = new MessageDispatcher();
            new EntryFlow(ctx).register(dispatcher);
            dispatcher.freeze();
            MessageNames names = Files.isRegularFile(config.protoCatalog())
                    ? MessageNames.load(config.protoCatalog(), dispatcher.handledNames())
                    : MessageNames.of(dispatcher.handledNames());
            GameServer server = new GameServer(socket, ctx, dispatcher, names);
            server.acceptThread.start();
            LOG.info(String.format("listening on %s:%d (plaintext, key 0), world/game advertised as %s:%d/%d, %d class names",
                    config.host(), socket.getLocalPort(), config.publicHost(), ctx.worldPort(), ctx.gamePort(), names.size()));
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

    public ServerContext context() {
        return context;
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        connections.forEach(ClientConnection::close);
        LOG.info("milestones reached: " + context.reached());
    }
}
