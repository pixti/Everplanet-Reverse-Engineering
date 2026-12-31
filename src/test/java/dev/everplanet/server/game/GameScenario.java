package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One server + one game connection + the admin channel, for the WORK.md 4.102 - 4.108 scenario tests (the setup of
 * MagicStoneTest / ItemLockTest in one place). The server loads the whole game data, so a test class starts one and runs
 * its cases on it in order.
 */
final class GameScenario implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();

    final GameServer server;
    final TestClient game;
    private final Socket admin;
    private final BufferedReader in;
    private final OutputStream out;

    private GameScenario(GameServer server) throws IOException {
        this.server = server;
        this.game = new TestClient(server.port());
        this.admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
        this.in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
        this.out = admin.getOutputStream();
    }

    /** starts the server with an admin port; the game connection has read PcFirstMessage (no session yet). */
    static GameScenario start(ServerConfig.Builder b) throws IOException {
        b.game.adminPort = freePort();
        GameScenario sc = new GameScenario(GameServer.start(b.build()));
        sc.game.read();                                                     // PcFirstMessage
        return sc;
    }

    /** start + enter the game (PuChaEnterServer, zone ack). */
    static GameScenario entered(ServerConfig.Builder b) throws IOException {
        GameScenario sc = start(b);
        sc.enter();
        return sc;
    }

    void enter() throws IOException {
        game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
        game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
        game.barrier();
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    /** one admin op; returns the JSON answer ({"ok", "lines", "data"}). */
    JsonNode admin(String op, Object... kv) throws IOException {
        Map<String, Object> args = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("op", op);
        req.put("args", args);
        out.write((JSON.writeValueAsString(req) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        return JSON.readTree(in.readLine());
    }

    /** the admin op, then the frames it sent to the game connection. */
    List<byte[]> adminFrames(String op, Object... kv) throws IOException {
        admin(op, kv);
        return game.barrier();
    }

    /** gives one item through the admin channel and returns its bag slot. */
    int give(long item) throws IOException {
        return give(item, 1);
    }

    int give(long item, int count) throws IOException {
        return slotOf(adminFrames("item", "id", item, "count", count), item);
    }

    List<byte[]> send(PacketWriter w) throws IOException {
        return game.exchange(w.toBytes());
    }

    @Override
    public void close() throws IOException {
        try {
            game.close();
            admin.close();
        } finally {
            server.close();
        }
    }

    // ---- frame helpers --------------------------------------------------------------------------------------------------

    static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    static byte[] unhex(String h) {
        return HexFormat.of().parseHex(h);
    }

    static String u32(long v) {
        return hex(new PacketWriter(4).u32(v).toBytes());
    }

    static String hash(String cls) {
        return u32(ClassHash.of(cls) & 0xffffffffL);
    }

    /** the 20-byte inventory block of a Pr answer without entries: 15 B mask (byte 12 = 0x04), u8 0, u32 n 0. */
    static final String EMPTY_INVENTORY = "00".repeat(12) + "04" + "0000" + "00" + "00000000";

    /** the slot of a kind 3 inventory entry [03][u16 slot][record flags][u32 item] of this item in the frames. */
    static int slotOf(List<byte[]> got, long item) {
        Pattern p = Pattern.compile("03([0-9a-f]{4})[0-9a-f]{2}" + u32(item));
        for (byte[] f : got) {
            Matcher m = p.matcher(hex(f));
            while (m.find()) {
                if (m.start() % 2 == 0) {
                    return new PacketReader(unhex(m.group(1)), 0).u16();
                }
            }
        }
        throw new AssertionError("no inventory entry for " + item);
    }

    static boolean has(List<byte[]> got, String cls) {
        return got.stream().anyMatch(f -> ClassHash.ofBody(f) == ClassHash.of(cls));
    }

    static byte[] answer(List<byte[]> got, String cls) {
        return got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of(cls)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + cls + " among " + got.size() + " frames"));
    }

    static List<byte[]> all(List<byte[]> got, String cls) {
        return got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of(cls)).toList();
    }

    /** the u32 after the class hash. */
    static long code(byte[] a) {
        return new PacketReader(a, 4).u32();
    }
}
