package dev.everplanet.server.network;

import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Random bodies (0..64 B, seeded) for every handled request class after a normal entry: the connection must stay up
 * and no handler may fail with an exception - malformed input is logged and ignored, never thrown.
 */
class FuzzRequestsTest {

    @TempDir
    Path saves;

    @Test
    void randomBodiesNeverFailAHandler() throws IOException {
        List<LogRecord> problems = new ArrayList<>();
        Handler h = new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.WARNING.intValue() && r.getThrown() != null) {
                    synchronized (problems) {
                        problems.add(r);
                    }
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger root = Logger.getLogger("dev.everplanet");
        root.addHandler(h);
        Random rnd = new Random(7);
        Set<String> skip = Set.of("PuChaEnterServer", "PqChaOut", "PqChaSelect", "PqChaDelete", "PqChaCreate", "PqChaRestore", "PqLogin",
                "PqWorldList", "PqWorldSelect", "PqWorldMoveIn", "PqAuthLogin", "PqUserPin2Check", "PqUserPin2Register");
        try (GameServer server = TestServers.start(saves); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            List<String> names = new ArrayList<>(server.handledNames());
            names.sort(null);
            for (int round = 0; round < 6; round++) {
                for (String n : names) {
                    if (skip.contains(n)) {
                        continue;
                    }
                    byte[] payload = new byte[rnd.nextInt(65)];
                    rnd.nextBytes(payload);
                    c.exchange(new PacketWriter().u32(ClassHash.of(n)).bytes(payload).toBytes());
                }
            }
            assertEquals(0, c.exchange(new byte[] {1, 2}).size(), "connection still answers");
        } finally {
            root.removeHandler(h);
        }
        Set<String> where = new TreeSet<>();
        for (LogRecord r : problems) {
            StackTraceElement top = r.getThrown().getStackTrace().length > 0 ? r.getThrown().getStackTrace()[0] : null;
            where.add(r.getMessage() + " " + r.getThrown() + " @ " + top);
        }
        assertEquals(Set.of(), where);
    }
}
