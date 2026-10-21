package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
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
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loopback replay of the real T1 client (Java port of the Python ep_selftest part 3): the captured T1-1 client
 * requests are sent in capture order, replacing only the hand-over tokens, and every answer is compared with the Python
 * reference - original T1-1 bytes for replayed answers, golden values of the Python builders for generated ones
 * (character list / select of the template character, the map 257 entry batch).
 */
class EntryFlowReplayTest {

    private static final int LOGIN = 0;
    private static final int WORLD_FIRST = 1;
    private static final int WORLD_SELECT = 3;
    private static final int GAME = 4;
    private static final int GAME_RETURN = 5;

    @TempDir
    Path saves;
    private CaptureFixture fx;
    private GameServer server;
    private JsonNode character;
    private JsonNode world;
    private final Map<TestClient, List<byte[]>> received = new HashMap<>();

    @BeforeEach
    void start() throws IOException {
        fx = CaptureFixture.load(ReferenceData.require("tools/local_server/fixtures/T1-1.json"));
        character = ReferenceData.goldenFile("python-character.json");
        world = ReferenceData.goldenFile("python-world.json");
        server = TestServers.start(saves);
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
        try (TestClient w = connect()) {
            replay(w, WORLD_SELECT, List.of(), p -> substitute(p, "PqWorldMoveIn", 13, tokenA));
            moveServer = last(w, "PdChaMoveServer");
            assertWorldAddress(moveServer, 4);
        }
        byte[] tokenB = Arrays.copyOfRange(moveServer, 4 + 8 + 5, 4 + 8 + 5 + 32);
        byte[] reselectToken;
        try (TestClient game = connect()) {
            replay(game, GAME, List.of("PqEsaleQueryMySales"), p -> substitute(p, "PuChaEnterServer", 9, tokenB));
            byte[] mz = last(game, "PdChaMoveZone");
            byte[] captured = fx.s2c(GAME, "PdChaMoveZone", 0);
            assertEquals(257, MoveZone.mapId(mz));
            assertTrue(List.of(24, 25, 26, 27).containsAll(differingOffsets(captured, mz)), "only field2 (zone tick) differs from T1-1");
            assertTrue(MoveZone.field2(mz) != MoveZone.field2(captured), "field2 is this server's tick, not the T1 value");
            assertTrue(MoveZone.field2(mz) <= server.context().clock().tickMs());

            // return to character select on the game connection (T1-1 c5 request), then select again
            expect(game.exchange(fx.c2s(GAME_RETURN, "PqChaOut", 0)), fx.s2c(GAME, "PrChaOut", 0));
            expect(game.exchange(fx.c2s(GAME_RETURN, "PqChaList", 0)), hex(character.path("prChaList_template").asText()));
            List<byte[]> sel = game.exchange(fx.c2s(WORLD_SELECT, "PqChaSelect", 0));
            assertEquals(2, sel.size());
            var root = new dev.everplanet.server.data.DataRoot(ReferenceData.root());
            var kr = new dev.everplanet.server.character.ChaSelectSerializer(root, 24)
                    .hidingAchievements(new java.util.HashSet<>(dev.everplanet.server.protocol.LoginContent.korean(root).achievements()));
            assertArrayEquals(kr.serialize(kr.defaultSave()), sel.get(0), "the template without the Korean hidden achievements (4.78)");
            reselectToken = Arrays.copyOfRange(sel.get(1), 4 + 8 + 5, 4 + 8 + 5 + 32);
        }
        try (TestClient again = connect()) {
            byte[] enter = fx.c2s(GAME, "PuChaEnterServer", 0);
            System.arraycopy(reselectToken, 0, enter, 9, 32);
            List<byte[]> mz = again.exchange(enter);
            assertEquals(1, mz.size());
            assertEquals(MoveZone.field2(mz.get(0)), server.context().clock().zoneTick(257), "same zone, same tick");
            assertEntryBatch(again.exchange(fx.c2s(GAME, "PuChaMoveZoneAck", 0)), true);     // revive uses: once per game connection
        }
        List<String> flow = new ArrayList<>();
        for (Milestone m : Milestone.values()) {
            flow.add(m.name());
        }
        assertEquals(flow, server.context().reached().stream().filter(flow::contains).toList());
    }

    /**
     * the map 257 entry batch: the Python reference's packets in order (reactor clock field excluded, monsters rolled
     * for empty slots compared by class), then the login-only revive-uses PdChangeLevel.
     */
    private void assertEntryBatch(List<byte[]> got, boolean firstEntry) {
        JsonNode want = world.path("maps").path("257").path("entryBatch");
        int extra = firstEntry ? 1 : 0;
        assertEquals(want.size() + extra, got.size(), "entry batch of map 257");
        for (int i = 0; i < want.size(); i++) {
            JsonNode w = want.get(i);
            assertEquals(ClassHash.of(w.get(0).asText()), ClassHash.ofBody(got.get(i)), "entry #" + i + " class");
            if (!w.get(1).isNull()) {
                byte[] exp = hex(w.get(1).asText());
                byte[] act = got.get(i).clone();
                if (w.get(0).asText().equals("PdReactorAppear")) {
                    System.arraycopy(exp, 56, act, 56, 4);                  // clock = the sending server's tick
                }
                assertArrayEquals(exp, act, "entry #" + i + " " + w.get(0).asText());
            }
        }
        if (firstEntry) {
            byte[] uses = got.get(got.size() - 1);
            assertEquals(ClassHash.of("PdChangeLevel"), ClassHash.ofBody(uses));
            assertEquals(5, uses[uses.length - 1], "revive-nearby uses 5");
        }
    }

    // ---- helpers -------------------------------------------------------------------------------------------------------

    private static byte[] hex(String h) {
        return HexFormat.of().parseHex(h);
    }

    private TestClient connect() throws IOException {
        TestClient c = new TestClient(server.port());
        assertArrayEquals(ReferenceData.goldenMessage("pcFirstMessage_209"), c.read(), "server speaks first");
        return c;
    }

    private void replay(TestClient c, int conn, List<String> stopAfter, UnaryOperator<CaptureFixture.Packet> edit) throws IOException {
        List<byte[]> all = new ArrayList<>();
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
                case "PqSyncDateTime" -> {
                    // generated from the local clock (WORK.md 4.92): the client date of today, not the capture's
                    byte[] dt = single(got, "PrSyncDateTime");
                    assertEquals(8, dt.length);
                    java.time.LocalDateTime sent = dev.everplanet.server.item.ItemRecord.unpackDate((int) new PacketReader(dt, 4).u32());
                    assertTrue(Math.abs(java.time.Duration.between(sent, java.time.LocalDateTime.now()).toSeconds()) < 60, "now: " + sent);
                }
                case "PqLogin" -> expect(got, dev.everplanet.server.protocol.LoginContent.withLists(fx.s2c(LOGIN, "PrLogin", 0),
                        dev.everplanet.server.protocol.LoginContent.korean(new dev.everplanet.server.data.DataRoot(ReferenceData.root()))));
                case "PqWorldList" -> expect(got, fx.s2c(LOGIN, "PrWorldList", 0));
                case "PqWorldSelect" -> assertEquals(53, single(got, "PrWorldSelect").length);
                case "PqWorldMoveIn" -> expect(got, fx.s2c(WORLD_SELECT, "PrWorldMoveIn", 0));
                case "PqAuthLogin" -> expect(got, fx.s2c(WORLD_SELECT, "PrAuthLogin", 0), fx.s2c(WORLD_SELECT, "PrUserPin2Check", 0));
                case "PqChaList" -> expect(got, hex(character.path("prChaList_template").asText()));
                case "PqUserPin2Check" -> {
                    expect(got, fx.s2c(WORLD_SELECT, "PrUserPin2Check", 1));
                    pin2Checks++;
                }
                case "PqUserPin2Register" -> expect(got, fx.s2c(WORLD_FIRST, "PrUserPin2Register", 0));
                case "PqChaSelect" -> {
                    assertEquals(2, got.size());
                    // the template without the achievements Korea hides (WORK.md 4.78); the unfiltered bytes = Python
                    var root = new dev.everplanet.server.data.DataRoot(ReferenceData.root());
                    var plain = new dev.everplanet.server.character.ChaSelectSerializer(root, 24);
                    var kr = new dev.everplanet.server.character.ChaSelectSerializer(root, 24)
                            .hidingAchievements(new java.util.HashSet<>(dev.everplanet.server.protocol.LoginContent.korean(root).achievements()));
                    assertArrayEquals(hex(character.path("prChaSelect_template_bag24").asText()), plain.serialize(plain.defaultSave()));
                    assertArrayEquals(kr.serialize(kr.defaultSave()), got.get(0));
                    assertEquals(49, got.get(1).length);
                }
                case "PuChaEnterServer" -> assertEquals(62, single(got, "PdChaMoveZone").length);
                case "PuChaMoveZoneAck" -> assertEntryBatch(got, true);
                case "PqAchvInit" -> {
                    // T1-1: PrAchvInit, then 98 PdAchvUpdateMission [head][0][0]; Java sends all 102 client-judged heads
                    assertArrayEquals(fx.s2c(GAME, "PrAchvInit", 0), got.get(0));
                    assertEquals(102, got.size() - 1);
                    for (byte[] u : got.subList(1, got.size())) {
                        assertEquals("ff4b8318", java.util.HexFormat.of().formatHex(u, 0, 4));
                        assertEquals(0, new PacketReader(u, 8).u32() | new PacketReader(u, 12).u32());
                    }
                }
                // consignment: generated (T3 form) - no listings of this character, T1 listed its live market
                case "PqEsaleQueryMySales" -> assertEquals("426e723600000000", java.util.HexFormat.of().formatHex(got.get(0)));
                case "PqEsaleSearch" -> assertEquals("b23e612f", java.util.HexFormat.of().formatHex(got.get(0), 0, 4));
                // PuNpcMapPosNotify: no answer (T1-1 / Python reference)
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
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                out.add(i);
            }
        }
        return out;
    }
}
