package dev.everplanet.server;

import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.Frames;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal game client for integration tests.
 *
 * <p>{@link #exchange} knows exactly which answers belong to a request without sleeping: it sends the request
 * followed by a PqSyncTick "barrier" with a unique tick. The server handles one connection's requests in
 * order, so every frame received before the PrSyncTick echoing that tick is an answer to the request -
 * including "no answer at all".
 */
public final class TestClient implements AutoCloseable {

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private long barrierTick = 0x7e570000L;

    public TestClient(int port) throws IOException {
        socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(20_000);           // only bounds a hang: the first use of big tables takes seconds on a busy machine
        in = new BufferedInputStream(socket.getInputStream());
        out = socket.getOutputStream();
    }

    public void sendRaw(byte[] bytes) throws IOException {
        out.write(bytes);
        out.flush();
    }

    public void send(byte[] body) throws IOException {
        sendRaw(Frames.encode(body));
    }

    /** next frame body; {@code null} when the server closed the connection. */
    public byte[] read() throws IOException {
        return Frames.read(in);
    }

    /** sends {@code body} and returns every answer the server produced for it (possibly none). */
    public List<byte[]> exchange(byte[] body) throws IOException {
        send(body);
        return barrier();
    }

    /** the answers sent before the server handled a fresh PqSyncTick. */
    public List<byte[]> barrier() throws IOException {
        long tick = ++barrierTick;
        send(new PacketWriter().u32(ClassHash.of("PqSyncTick")).u32(tick).toBytes());
        List<byte[]> answers = new ArrayList<>();
        while (true) {
            byte[] f = read();
            if (f == null) {
                throw new IOException("server closed the connection before the barrier; answers so far: " + answers.size());
            }
            if (ClassHash.ofBody(f) == ClassHash.of("PrSyncTick") && new PacketReader(f, 4).u32() == tick) {
                return answers;
            }
            answers.add(f);
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
