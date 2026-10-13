package dev.everplanet.server.network;

import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.Frames;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.SocketException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** malformed input must never stop the server, and a bad request must not drop an otherwise healthy connection. */
class ConnectionRobustnessTest {

    @TempDir
    Path saves;
    private GameServer server;

    @BeforeEach
    void start() throws IOException {
        server = TestServers.start(saves);
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    private TestClient connect() throws IOException {
        TestClient c = new TestClient(server.port());
        assertEquals(ClassHash.of("PcFirstMessage"), ClassHash.ofBody(c.read()));
        return c;
    }

    @Test
    void badRequestsKeepTheConnection() throws IOException {
        try (TestClient c = connect()) {
            // PuChaEnterServer without a token: answered (localhost policy), connection becomes a game connection
            assertEquals(1, c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes()).size());
            assertEquals(0, c.exchange(new byte[0]).size(), "empty body");
            assertEquals(0, c.exchange(new byte[] {1, 2}).size(), "body shorter than a class hash");
            assertEquals(0, c.exchange(new PacketWriter().u32(0x12345678).u32(1).toBytes()).size(), "unknown class");
            // truncated PuChaMoveZoneAck: answered like the reference (zoneKey DIFFERENT, map content sent), connection kept
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(3).toBytes());
            // requests whose fields are cut short: logged, connection kept
            assertEquals(0, c.exchange(PacketWriter.message("PuCharUseSkill_Dd").u32(1).toBytes()).size());
            assertEquals(0, c.exchange(PacketWriter.message("PqShopBuy").u32(1).toBytes()).size());
            // truncated PqWorldMoveIn: token treated as absent, still answered
            assertEquals(1, c.exchange(PacketWriter.message("PqWorldMoveIn").u32(1).toBytes()).size());
        }
    }

    @Test
    void requestSplitIntoSingleBytes() throws IOException {
        try (TestClient c = connect()) {
            byte[] frame = Frames.encode(new PacketWriter().u32(ClassHash.of("PqSyncTick")).u32(0xabcdefL).toBytes());
            for (byte b : frame) {
                c.sendRaw(new byte[] {b});
            }
            byte[] answer = c.read();
            assertEquals(ClassHash.of("PrSyncTick"), ClassHash.ofBody(answer));
            assertEquals(0xabcdefL, new PacketReader(answer, 4).u32());
        }
    }

    @Test
    void impossibleFrameLengthClosesOnlyThatConnection() throws IOException {
        try (TestClient bad = connect()) {
            bad.sendRaw(new PacketWriter().u32(Frames.MAX_BODY + 1L).toBytes());
            assertClosed(bad);
        }
        try (TestClient bad = connect()) {
            bad.sendRaw(new byte[] {10, 0, 0, 0, 1, 2});        // closes in the middle of a frame
        }
        try (TestClient good = connect()) {                     // the server still accepts and answers
            assertEquals(0, good.barrier().size());
        }
    }

    private static void assertClosed(TestClient c) throws IOException {
        try {
            assertNull(c.read());
        } catch (SocketException e) {
            assertTrue(e.getMessage() != null, "connection reset by the server");
        }
    }
}
