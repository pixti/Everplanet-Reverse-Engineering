package dev.everplanet.server.network;

import dev.everplanet.server.game.GameSession;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.Frames;
import dev.everplanet.server.protocol.LoginMessages;
import dev.everplanet.server.protocol.MessageNames;
import dev.everplanet.server.protocol.PacketFormatException;
import dev.everplanet.server.session.Milestone;
import dev.everplanet.server.session.ServerContext;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HexFormat;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One client TCP connection.
 *
 * <p>Threading - an actor per connection: the reader thread only reads frames and queues them; every request and every
 * timer of the connection (monster AI, buffs, respawns) runs on ONE single-threaded scheduler. Game state of the
 * connection is therefore only touched by one thread at a time and needs no locks. Each scheduler task also holds the
 * server-wide game lock (REVIEW 26.1, see ActiveCharacter): the WORLD and GAME connections share the character, so
 * their tasks - and the autosave snapshot - run one at a time. Sending is still guarded by a lock because the reader
 * thread sends PcFirstMessage before the scheduler takes over.
 *
 * <p>Error policy (same as the Python reference): a malformed or unexpected request is logged and the connection is
 * kept; socket errors, a timeout or an impossible frame length end the connection.
 */
public final class ClientConnection implements Runnable {

    private static final Logger LOG = Logger.getLogger(ClientConnection.class.getName());

    private final Socket socket;
    private final ServerContext context;
    private final MessageDispatcher dispatcher;
    private final MessageNames names;
    private final int id;
    private final ReentrantLock sendLock = new ReentrantLock();
    private final ScheduledExecutorService executor;
    private final GameSession game;
    private OutputStream out;
    private volatile boolean closed;
    /** the session close was handed to the scheduler (once, whoever ends the connection first). */
    private final java.util.concurrent.atomic.AtomicBoolean ended = new java.util.concurrent.atomic.AtomicBoolean();

    // read and written only on the connection's scheduler thread
    private ConnectionRole role;
    private int syncTicks;
    /** the answer class of the running request while it was not sent yet (only requests {@link FailureAnswers} knows). */
    private volatile String awaited;

    public ClientConnection(Socket socket, ServerContext context, MessageDispatcher dispatcher, MessageNames names) {
        this.socket = socket;
        this.context = context;
        this.dispatcher = dispatcher;
        this.names = names;
        this.id = context.newConnectionId();
        this.executor = new GameScheduler(Thread.ofVirtual().name("conn-" + id + "-game").factory(), context.gameLock());
        this.game = new GameSession(this, context);
    }

    /**
     * The connection's single-threaded scheduler; each task run (each run of a periodic task too) holds the server-wide
     * game lock ({@link dev.everplanet.server.game.ActiveCharacter#lock()}). The lock is taken at the task boundary,
     * outside every monitor. ThreadPoolExecutor.runWorker calls afterExecute on the same thread exactly when
     * beforeExecute returned (also when the task threw), so the hold taken here is always released.
     */
    private static final class GameScheduler extends ScheduledThreadPoolExecutor {

        private final ReentrantLock gameLock;

        GameScheduler(ThreadFactory factory, ReentrantLock gameLock) {
            super(1, factory);
            this.gameLock = gameLock;
        }

        @Override
        protected void beforeExecute(Thread t, Runnable r) {
            gameLock.lock();
        }

        @Override
        protected void afterExecute(Runnable r, Throwable x) {
            if (!gameLock.isHeldByCurrentThread()) {
                return;                 // runWorker calls afterExecute again when it threw: the hold is already gone
            }
            gameLock.unlock();
            if (gameLock.isHeldByCurrentThread()) {
                // a task took the lock without releasing it: release it, or every connection and the autosave stop
                LOG.severe("game lock still held after a task (" + gameLock.getHoldCount() + " holds) - released");
                while (gameLock.isHeldByCurrentThread()) {
                    gameLock.unlock();
                }
            }
        }
    }

    @Override
    public void run() {
        LOG.info(() -> String.format("c%d CONNECT from %s", id, socket.getRemoteSocketAddress()));
        try (Socket s = socket) {
            s.setSoTimeout(context.config().timeoutSeconds() * 1000);
            s.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(s.getInputStream());
            out = new BufferedOutputStream(s.getOutputStream());
            send("PcFirstMessage", LoginMessages.pcFirstMessage(context.config().country()), "gen");
            while (!closed) {
                byte[] body = Frames.read(in);
                if (body == null) {
                    LOG.info(() -> String.format("c%d CLIENT closed connection (role=%s)", id, role));
                    return;
                }
                execute(() -> handle(body));
            }
        } catch (SocketTimeoutException e) {
            LOG.info(() -> String.format("c%d TIMEOUT (%d s without client traffic) role=%s", id, context.config().timeoutSeconds(), role));
        } catch (IOException e) {
            if (!closed) {
                LOG.info(() -> String.format("c%d socket %s: %s (role=%s)", id, e.getClass().getSimpleName(), e.getMessage(), role));
            }
        } finally {
            shutdown();
        }
    }

    /**
     * ends the connection: the queued work still runs, then the session is closed (saved) on the scheduler and its
     * remaining timers (buff ends, respawns, summon lives - up to an hour) are dropped: after shutdown() alone they kept
     * the closed session and the game data alive until they fired.
     */
    private void shutdown() {
        closed = true;
        // not '!closed': close() (server stop) sets closed first, and the session was then never closed - its timers
        // kept it and the whole game data alive
        if (ended.compareAndSet(false, true)) {
            try {
                executor.execute(() -> {
                    try {
                        game.closed(role);
                    } catch (RuntimeException e) {
                        LOG.log(Level.WARNING, "c" + id + " close", e);
                    } finally {
                        executor.shutdownNow();
                    }
                });
            } catch (RejectedExecutionException ignored) {
                executor.shutdownNow();
            }
        }
        executor.shutdown();
        try {
            socket.close();
        } catch (IOException e) {
            LOG.log(Level.FINE, "close", e);
        }
    }

    private void handle(byte[] body) {
        if (body.length < 4) {
            LOG.info(() -> String.format("c%d C->S <short %d B> %s", id, body.length, HexFormat.ofDelimiter(" ").formatHex(body)));
            return;
        }
        int hash = ClassHash.ofBody(body);
        String name = names.nameOf(hash);
        if (!name.equals("PuChaPosNotify") && !name.equals("PuLeaveLog_Position")) {
            LOG.info(() -> String.format("c%d C->S %-20s %5d B           role=%s", id, name, body.length, role));
        }
        if (name.equals("PqSyncTick")) {
            syncTicks++;
        } else if (!name.equals("PqSyncDateTime") && role == null) {
            role = ConnectionRole.fromFirstRequest(name);
            LOG.info(() -> String.format("c%d role = %s (first request %s, after %d SyncTick)", id, role, name, syncTicks));
            if (role == ConnectionRole.WORLD) {
                context.mark(Milestone.WORLD_CONNECT, id);
            } else if (role == ConnectionRole.GAME) {
                context.mark(Milestone.GAME_CONNECT, id);
            }
        }
        MessageHandler h = dispatcher.handlerFor(hash);
        if (h == null) {
            LOG.info(() -> String.format("c%d    (not handled: %s, payload %s)", id, name,
                    HexFormat.ofDelimiter(" ").formatHex(body, 4, Math.min(body.length, 36))));
            return;
        }
        awaited = FailureAnswers.answerOf(name);
        try {
            h.handle(this, body);
        } catch (IOException | UncheckedIOException e) {
            LOG.info(() -> String.format("c%d send failed in %s: %s", id, name, e.getMessage()));
            close();
        } catch (PacketFormatException e) {
            // a malformed request (cut short, impossible length): the client's fault, not a server error
            LOG.info(() -> String.format("c%d malformed %s: %s (connection kept)", id, name, e.getMessage()));
            refuseUnanswered(name);
        } catch (RuntimeException e) {
            // one bad request must not drop the client's connection
            LOG.log(Level.WARNING, String.format("c%d ERROR in %s handler (connection kept)", id, name), e);
            refuseUnanswered(name);
        } finally {
            awaited = null;
        }
    }

    /** the handler failed: a client still waiting for the answer gets a refusal where its form is known (REVIEW 26.6). */
    private void refuseUnanswered(String request) {
        String answer = awaited;
        if (answer == null) {
            return;
        }
        try {
            send(answer, FailureAnswers.refusal(request), "gen(refused 1: the handler failed)");
        } catch (IOException e) {
            LOG.info(() -> String.format("c%d send failed after %s: %s", id, request, e.getMessage()));
            close();
        }
    }

    /** runs a task on the connection's scheduler (requests and timers are never concurrent). */
    public void execute(Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            LOG.log(Level.FINE, "c" + id + " task after close", e);
        }
    }

    /** runs a task later on the connection's scheduler; errors are logged, a failed send closes the connection. */
    public ScheduledFuture<?> schedule(double seconds, Runnable task) {
        try {
            return executor.schedule(() -> guard(task), Math.max(0, (long) (seconds * 1000)), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            return null;
        }
    }

    /** a periodic task (first run after {@code seconds}). */
    public ScheduledFuture<?> every(double seconds, Runnable task) {
        try {
            long ms = Math.max(1, (long) (seconds * 1000));
            return executor.scheduleWithFixedDelay(() -> guard(task), ms, ms, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            return null;
        }
    }

    private void guard(Runnable task) {
        if (closed) {
            return;
        }
        try {
            task.run();
        } catch (UncheckedIOException e) {
            close();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "c" + id + " timer task failed", e);
        }
    }

    /** frames and sends one message body; safe to call from any thread. */
    public void send(String className, byte[] body, String source) throws IOException {
        sendQuiet(className, body);
        LOG.info(() -> String.format("c%d S->C %-20s %5d B  %-8s role=%s", id, className, body.length, source, role));
    }

    /** send without a log line (high-volume monster moves). */
    public void sendQuiet(String className, byte[] body) throws IOException {
        if (closed && out == null) {
            throw new IOException("connection closed");
        }
        sendLock.lock();
        try {
            if (className.equals(awaited)) {
                awaited = null;
            }
            out.write(Frames.encode(body));
            out.flush();
        } finally {
            sendLock.unlock();
        }
    }

    /** closes the socket; the reader then ends and the session is closed. */
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException e) {
            LOG.log(Level.FINE, "close", e);
        }
    }

    public boolean isClosed() {
        return closed;
    }

    public int id() {
        return id;
    }

    public ConnectionRole role() {
        return role;
    }

    public ServerContext context() {
        return context;
    }

    public GameSession game() {
        return game;
    }
}
