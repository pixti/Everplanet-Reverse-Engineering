package dev.everplanet.server.network;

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
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HexFormat;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One client TCP connection: reads frames, dispatches requests, sends answers.
 *
 * <p>Threading: {@link #run()} is the connection's own (virtual) thread and the only reader. Sending is
 * guarded by a lock because later features (monster AI, timers) send from other threads too, and two
 * interleaved {@code write} calls would corrupt the frame stream. {@link ReentrantLock} rather than
 * {@code synchronized}: on Java 21 a virtual thread blocked inside {@code synchronized} pins its carrier thread.
 *
 * <p>Error policy (same as the Python reference):
 * <ul>
 *   <li>a malformed or unexpected request is logged and the connection is kept;</li>
 *   <li>socket errors, a timeout or an impossible frame length end the connection.</li>
 * </ul>
 */
public final class ClientConnection implements Runnable {

    private static final Logger LOG = Logger.getLogger(ClientConnection.class.getName());

    private final Socket socket;
    private final ServerContext context;
    private final MessageDispatcher dispatcher;
    private final MessageNames names;
    private final int id;
    private final ReentrantLock sendLock = new ReentrantLock();
    private OutputStream out;

    // read and written only by the connection thread
    private ConnectionRole role;
    private int syncTicks;
    private byte[] lastMoveZone;

    public ClientConnection(Socket socket, ServerContext context, MessageDispatcher dispatcher, MessageNames names) {
        this.socket = socket;
        this.context = context;
        this.dispatcher = dispatcher;
        this.names = names;
        this.id = context.newConnectionId();
    }

    @Override
    public void run() {
        LOG.info(() -> String.format("c%d CONNECT from %s", id, socket.getRemoteSocketAddress()));
        // try-with-resources closes the socket on every exit path (normal end, exception, server shutdown)
        try (Socket s = socket) {
            s.setSoTimeout(context.config().timeoutSeconds() * 1000);
            s.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(s.getInputStream());
            out = new BufferedOutputStream(s.getOutputStream());
            send("PcFirstMessage", LoginMessages.pcFirstMessage(context.config().country()), "gen");
            while (true) {
                byte[] body = Frames.read(in);
                if (body == null) {
                    LOG.info(() -> String.format("c%d CLIENT closed connection (role=%s)", id, role));
                    return;
                }
                handle(body);
            }
        } catch (SocketTimeoutException e) {
            LOG.info(() -> String.format("c%d TIMEOUT (%d s without client traffic) role=%s", id,
                    context.config().timeoutSeconds(), role));
        } catch (IOException e) {
            LOG.info(() -> String.format("c%d socket %s: %s (role=%s)", id, e.getClass().getSimpleName(), e.getMessage(), role));
        }
    }

    private void handle(byte[] body) throws IOException {
        if (body.length < 4) {
            LOG.info(() -> String.format("c%d C->S <short %d B> %s", id, body.length, HexFormat.ofDelimiter(" ").formatHex(body)));
            return;
        }
        int hash = ClassHash.ofBody(body);
        String name = names.nameOf(hash);
        LOG.info(() -> String.format("c%d C->S %-20s %5d B           role=%s", id, name, body.length, role));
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
        try {
            h.handle(this, body);
        } catch (PacketFormatException | IllegalArgumentException | IllegalStateException e) {
            // one bad request must not drop the client's connection
            LOG.log(Level.WARNING, String.format("c%d ERROR in %s handler (connection kept)", id, name), e);
        }
    }

    /** frames and sends one message body; safe to call from any thread. */
    public void send(String className, byte[] body, String source) throws IOException {
        sendLock.lock();
        try {
            out.write(Frames.encode(body));
            out.flush();
        } finally {
            sendLock.unlock();
        }
        LOG.info(() -> String.format("c%d S->C %-20s %5d B  %-8s role=%s", id, className, body.length, source, role));
    }

    /** closes the socket; the connection thread then ends with a socket error. */
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            LOG.log(Level.FINE, "close", e);
        }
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

    public byte[] lastMoveZone() {
        return lastMoveZone;
    }

    public void setLastMoveZone(byte[] moveZone) {
        this.lastMoveZone = moveZone;
    }
}
