package dev.everplanet.server.flow;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.fixture.CaptureFixture;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.LoginMessages;
import dev.everplanet.server.protocol.MoveZone;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.session.Milestone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loopback replay of the real T1 client (Java port of the Python ep_selftest part 3, entry part): the
 * captured T1-1 client requests are sent to this server in capture order, replacing only the hand-over
 * tokens with the ones this server issued, and every answer is compared with what the Python reference
 * sends - the original T1-1 bytes for replayed answers, the Python builders for generated ones.
 *
 * <p>Limits: this shows the server answers the captured client consistently; it does not run the real
 * client (that is the manual Korean-client test, see WORK.md).
 */
class EntryFlowReplayTest {

    private static final int LOGIN = 0;
    private static final int WORLD_FIRST = 1;
    private static final int WORLD_SELECT = 3;
    private static final int GAME = 4;
    private static final int GAME_RETURN = 5;

    private CaptureFixture fx;
    private GameServer server;

    @BeforeEach
    void start() throws IOException {
        fx = CaptureFixture.load(ReferenceData.require("tools/local_server/fixtures/T1-1.json"));
        ServerConfig.Builder b = ServerConfig.builder();
        b.port = 0;
        b.timeoutSeconds = 20;
        b.referenceRoot = ReferenceData.root();
        server = GameServer.start(b.build());
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    @Test
    void capturedClientReachesTheMapAndReturnsToCharacterSelect() throws IOException {
        byte[] tokenA;
        try (TestClient login = connect()) {
            replay(login, LOGIN, List.of(), null);
            byte[] ws = last(login, "PrWorldSelect");
            assertWorldAddress(ws, 8);
            tokenA = Arrays.copyOfRange(ws, 8 + 8 + 5, 8 + 8 + 5 + 32);
        }
        byte[] moveServer;
        try (TestClient world = connect()) {
            replay(world, WORLD_SELECT, List.of(), packet -> substitute(packet, "PqWorldMoveIn", 13, tokenA));
            moveServer = last(world, "PdChaMoveServer");
            assertWorldAddress(moveServer, 4);
        }
        byte[] tokenB = Arrays.copyOfRange(moveServer, 4 + 8 + 5, 4 + 8 + 5 + 32);
        byte[] reselectToken;
        try (TestClient game = connect()) {
            // first game-server entry, up to the two requests the client sends after PuChaMoveZoneAck
            replay(game, GAME, List.of("PqEsaleQueryMySales"), packet -> substitute(packet, "PuChaEnterServer", 9, tokenB));
            byte[] mz = last(game, "PdChaMoveZone");
            byte[] captured = fx.s2c(GAME, "PdChaMoveZone", 0);
            assertEquals(257, MoveZone.mapId(mz));
            assertTrue(List.of(24, 25, 26, 27).containsAll(differingOffsets(captured, mz)), "only field2 (zone tick) differs from T1-1");
            assertTrue(MoveZone.field2(mz) != MoveZone.field2(captured), "field2 is this server's tick, not the T1 value");
            assertTrue(MoveZone.field2(mz) <= server.context().clock().tickMs());

            // return to character select on the game connection (T1-1 c5 request), then select again
            expect(game.exchange(fx.c2s(GAME_RETURN, "PqChaOut", 0)), fx.s2c(GAME, "PrChaOut", 0));
            expect(game.exchange(fx.c2s(GAME_RETURN, "PqChaList", 0)), fx.s2c(WORLD_SELECT, "PrChaList", 0));
            List<byte[]> sel = game.exchange(fx.c2s(WORLD_SELECT, "PqChaSelect", 0));
            assertEquals(2, sel.size());
            assertArrayEquals(fx.s2c(WORLD_SELECT, "PrChaSelect", 0), sel.get(0));
            reselectToken = Arrays.copyOfRange(sel.get(1), 4 + 8 + 5, 4 + 8 + 5 + 32);
        }
        try (TestClient again = connect()) {
            byte[] enter = fx.c2s(GAME, "PuChaEnterServer", 0);
            System.arraycopy(reselectToken, 0, enter, 9, 32);
            List<byte[]> mz = again.exchange(enter);
            assertEquals(1, mz.size());
            assertEquals(MoveZone.field2(mz.get(0)), server.context().clock().zoneTick(257), "same zone, same tick");
            assertEquals(0, again.exchange(fx.c2s(GAME, "PuChaMoveZoneAck", 0)).size());
        }
        assertEquals(List.of(Milestone.values()), server.context().reached());
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private TestClient connect() throws IOException {
        TestClient c = new TestClient(server.port());
        assertArrayEquals(ReferenceData.goldenMessage("pcFirstMessage_209"), c.read(), "server speaks first");
        return c;
    }

    /** answers received for the current connection, kept by {@link #replay} for {@link #last}. */
    private final java.util.Map<TestClient, List<byte[]>> received = new java.util.HashMap<>();

    /**
     * replays the C2S packets of a captured connection (all of them, or up to the class in {@code stopAfter})
     * and checks each answer against the expected T1-1 / Python reference bytes.
     */
    private void replay(TestClient c, int conn, List<String> stopAfter, java.util.function.UnaryOperator<CaptureFixture.Packet> edit)
            throws IOException {
        List<byte[]> all = new java.util.ArrayList<>();
        int pin2Checks = 0;
        for (CaptureFixture.Packet p : fx.c2sSequence(conn)) {
            CaptureFixture.Packet req = edit == null ? p : edit.apply(p);
            List<byte[]> got = c.exchange(req.body());
            all.addAll(got);
            switch (req.className()) {
                case "PqSyncTick" -> {
                    assertEquals(1, got.size());
                    assertEquals(ClassHash.of("PrSyncTick"), ClassHash.ofBody(got.get(0)));
                    assertEquals(LoginMessages.syncTickClientTick(req.body()), new PacketReader(got.get(0), 4).u32(), "tick echo");
                }
                case "PqSyncDateTime" -> expect(got, fx.s2c(LOGIN, "PrSyncDateTime", 0));
                case "PqLogin" -> expect(got, fx.s2c(LOGIN, "PrLogin", 0));
                case "PqWorldList" -> expect(got, fx.s2c(LOGIN, "PrWorldList", 0));
                case "PqWorldSelect" -> assertEquals(53, single(got, "PrWorldSelect").length);
                case "PqWorldMoveIn" -> expect(got, fx.s2c(WORLD_SELECT, "PrWorldMoveIn", 0));
                case "PqAuthLogin" -> expect(got, fx.s2c(WORLD_SELECT, "PrAuthLogin", 0), fx.s2c(WORLD_SELECT, "PrUserPin2Check", 0));
                case "PqChaList" -> expect(got, fx.s2c(WORLD_SELECT, "PrChaList", 0));
                case "PqUserPin2Check" -> {
                    expect(got, fx.s2c(WORLD_SELECT, "PrUserPin2Check", 1));
                    pin2Checks++;
                }
                case "PqUserPin2Register" -> expect(got, fx.s2c(WORLD_FIRST, "PrUserPin2Register", 0));
                case "PqChaSelect" -> {
                    assertEquals(2, got.size());
                    assertArrayEquals(fx.s2c(WORLD_SELECT, "PrChaSelect", 0), got.get(0));
                    assertEquals(49, got.get(1).length);
                }
                case "PuChaEnterServer" -> assertEquals(62, single(got, "PdChaMoveZone").length);
                case "PqAchvInit" -> expect(got, fx.s2c(GAME, "PrAchvInit", 0));
                case "PqEsaleQueryMySales" -> expect(got, fx.s2c(GAME, "PrEsaleQueryMySales", 0));
                // PqEsaleSearch, PuNpcMapPosNotify, PuChaMoveZoneAck: no answer (T1-1 / Python reference)
                default -> assertEquals(0, got.size(), req.className() + " must not be answered");
            }
            if (stopAfter.contains(req.className())) {
                break;
            }
        }
        if (conn == WORLD_SELECT) {
            assertEquals(2, pin2Checks);
        }
        received.put(c, all);
    }

    private byte[] last(TestClient c, String className) {
        List<byte[]> all = received.get(c);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (ClassHash.ofBody(all.get(i)) == ClassHash.of(className)) {
                return all.get(i);
            }
        }
        throw new AssertionError("no " + className + " received");
    }

    private static byte[] single(List<byte[]> got, String className) {
        assertEquals(1, got.size(), className);
        assertEquals(ClassHash.of(className), ClassHash.ofBody(got.get(0)), className);
        return got.get(0);
    }

    private static void expect(List<byte[]> got, byte[]... expected) {
        assertEquals(expected.length, got.size());
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals(expected[i], got.get(i));
        }
    }

    /** the advertised address must be this server: 127.0.0.1 and the bound port. */
    private void assertWorldAddress(byte[] msg, int at) {
        PacketReader r = new PacketReader(msg, at);
        assertArrayEquals(new byte[] {127, 0, 0, 1}, r.bytes(4));
        assertEquals(server.port(), r.u16());
    }

    private static CaptureFixture.Packet substitute(CaptureFixture.Packet p, String className, int at, byte[] token) {
        if (!p.className().equals(className)) {
            return p;
        }
        byte[] body = p.body().clone();
        System.arraycopy(token, 0, body, at, token.length);
        return new CaptureFixture.Packet(p.direction(), p.className(), body);
    }

    private static List<Integer> differingOffsets(byte[] a, byte[] b) {
        assertEquals(a.length, b.length);
        List<Integer> out = new java.util.ArrayList<>();
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                out.add(i);
            }
        }
        return out;
    }
}
