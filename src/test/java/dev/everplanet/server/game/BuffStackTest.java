package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** buff stacks (BuffTable b11 maxStackAmount): element +0x10 = the count, a new count = [old serial 0][new serial n] (WORK.md 4.90). */
class BuffStackTest {

    /** 반가움: max 5 stacks, 1 h. */
    private static final long STACKING = 1013053L;
    /** [이벤트]피에스타의 호흡법: max 2, kept over a relog (b16 0x2, no brokenByLogout). */
    private static final long KEPT = 1019138L;
    /** 빨간 토토 인력거 타기: no b11. */
    private static final long PLAIN = 1011001L;

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    private JsonNode call(BufferedReader in, OutputStream out, String request) throws IOException {
        out.write((request + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        return json.readTree(in.readLine());
    }

    @Test
    void stackCountIsTheElementByte() {
        String on = HexFormat.of().formatHex(StatArchive.buff(1, 0x10, STACKING, true, 0x11223344L));
        String three = HexFormat.of().formatHex(StatArchive.buffs(1, List.of(new StatArchive.BuffElement(0x10, STACKING, 3, 0x11223344L))));
        assertEquals(on.replace("0000000000000000000144332211", "0000000000000000000344332211"), three, "only the +0x10 byte differs");
    }

    /** the buff elements of {@code buff} in the frames: {serial, count}. */
    private static List<long[]> elements(List<byte[]> frames, long buff) {
        String id = HexFormat.of().formatHex(new PacketWriter(4).u32(buff).toBytes());
        List<long[]> out = new java.util.ArrayList<>();
        for (byte[] f : frames) {
            if (ClassHash.ofBody(f) != ClassHash.of("PdStatArchive")) {
                continue;
            }
            Matcher m = Pattern.compile("([0-9a-f]{8})" + id + "000000000000000000([0-9a-f]{2})").matcher(HexFormat.of().formatHex(f));
            while (m.find()) {
                if (m.start() % 2 == 0) {
                    out.add(new long[] {Long.reverseBytes(Long.parseLong(m.group(1), 16) << 32) & 0xffffffffL, Integer.parseInt(m.group(2), 16)});
                }
            }
        }
        return out;
    }

    @Test
    void attachedAgainTheBuffStacksUpToItsMaximum() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        b.game.save = true;
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            long serial = -1;
            for (int i = 1; i <= 6; i++) {
                JsonNode r = call(in, out, "{\"op\": \"buff\", \"args\": {\"id\": " + STACKING + "}}");
                assertEquals(Math.min(i, 5), r.path("data").asInt(), r.toString());
                List<long[]> el = elements(game.barrier(), STACKING);
                if (i == 1) {
                    assertEquals(1, el.size());
                    assertEquals(1, el.get(0)[1]);
                } else {
                    assertEquals(2, el.size(), "one message: old OFF then new ON");
                    assertEquals(serial, el.get(0)[0]);
                    assertEquals(0, el.get(0)[1]);
                    assertEquals(Math.min(i, 5), el.get(1)[1]);
                    assertTrue(el.get(1)[0] != serial, "a new serial (old timers end with the old one)");
                }
                serial = el.get(el.size() - 1)[0];
            }
            // no b11: attached again = plain replace, count stays 1
            call(in, out, "{\"op\": \"buff\", \"args\": {\"id\": " + PLAIN + "}}");
            game.barrier();
            JsonNode r = call(in, out, "{\"op\": \"buff\", \"args\": {\"id\": " + PLAIN + "}}");
            assertEquals(1, r.path("data").asInt(), r.toString());
            assertTrue(elements(game.barrier(), PLAIN).stream().noneMatch(e -> e[1] > 1));
            // the stacks survive the save
            call(in, out, "{\"op\": \"buff\", \"args\": {\"id\": " + KEPT + "}}");
            assertEquals(2, call(in, out, "{\"op\": \"buff\", \"args\": {\"id\": " + KEPT + "}}").path("data").asInt());
            call(in, out, "{\"op\": \"save\", \"args\": {}}");
        }
        String saved = java.nio.file.Files.walk(saves).filter(p -> p.toString().endsWith(".json")).map(p -> {
            try {
                return java.nio.file.Files.readString(p);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).reduce("", String::concat);
        assertTrue(saved.matches("(?s).*\"buff\"\\s*:\\s*" + KEPT + "[^}]*\"stacks\"\\s*:\\s*2.*"),
                () -> "saved stacks: " + saved.substring(Math.max(0, saved.indexOf("\"buffs\"")), Math.min(saved.length(), Math.max(0, saved.indexOf("\"buffs\"")) + 400)));
    }
}
