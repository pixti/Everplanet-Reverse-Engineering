package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.item.MonsterCardData;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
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

/** the monster card book (WORK.md 4.98): registering card items, enhancing with material cards. */
class MonsterCardTest {

    private static final long SLIME_CARD = 208101001L;

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void forms() {
        assertEquals("01" + "0300" + "0100" + "01000000", HexFormat.of().formatHex(StatArchive.cardPut(1, 3, 1, false, 0)));
        assertTrue(HexFormat.of().formatHex(StatArchive.cardPut(4, 3, 1, true, 150)).startsWith("04" + "0300" + "0b00" + "01000000" + "01"), "mask 1 | 2 | 8, gold byte, then the xp vint");
        assertEquals("020300", HexFormat.of().formatHex(StatArchive.cardRemove(3)));
        // T1 PrMonsterCardBookOpen elements [05 01 01][05 00 19]
        assertEquals("050101", HexFormat.of().formatHex(StatArchive.cardSetting(1, 1)));
        assertEquals("050019", HexFormat.of().formatHex(StatArchive.cardSetting(0, 25)));
        assertEquals("e2a4461d000000000000000000000000000000000800000001000000050101", HexFormat.of().formatHex(SocialHandlers.cardDeckSlot(1)));
    }

    @Test
    void enhanceRules() {
        ReferenceData.require("extracted/official/GameDb/@kr/MonsterCardSetup.bml.xml");
        MonsterCardData d = new MonsterCardData(new DataRoot(ReferenceData.root()));
        MonsterCardData.Card slime = d.cardById(1);
        assertEquals("normal", slime.rank());
        assertEquals(0, d.level(slime, false, 49));
        assertEquals(1, d.level(slime, false, 50));
        assertEquals(2, d.level(slime, false, 130));
        assertEquals(7, d.level(slime, false, 99_999), "normal cards stop at 7");
        assertEquals(10, d.level(slime, true, 99_999), "gold cards at 10");
        assertEquals(50.0, d.materialXp(slime, 0, true), 1e-9, "lv 0 base 100 x 0.5 (same card)");
        assertEquals(5.0, d.materialXp(slime, 0, false), 1e-9, "x 0.05 (another card)");
        assertEquals(5000, d.enhanceCost(slime, 0));
    }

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

    private static int slotOf(List<byte[]> got, long item) {
        String it = HexFormat.of().formatHex(new PacketWriter(4).u32(item).toBytes());
        for (byte[] f : got) {
            Matcher m = Pattern.compile("03([0-9a-f]{4})[0-9a-f]{2}" + it).matcher(HexFormat.of().formatHex(f));
            if (m.find()) {
                return new PacketReader(HexFormat.of().parseHex(m.group(1)), 0).u16();
            }
        }
        throw new AssertionError("no entry for " + item);
    }

    private static byte[] answer(List<byte[]> got, String cls) {
        return got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of(cls)).findFirst().orElseThrow(() -> new AssertionError("no " + cls));
    }

    @Test
    void registerAndEnhance() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            call(in, out, "{\"op\": \"marble\", \"args\": {\"n\": 100000}}");
            game.barrier();
            for (int i = 0; i < 2; i++) {
                call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + SLIME_CARD + "}}");
                int slot = slotOf(game.barrier(), SLIME_CARD);
                byte[] a = answer(game.exchange(PacketWriter.message("PuRequestMonsterCard").u32(slot).u32(SLIME_CARD).toBytes()), "PdRequestMonsterCard");
                assertEquals(0, new PacketReader(a, 4).u32());
                String hex = HexFormat.of().formatHex(a);
                assertTrue(hex.endsWith("01000000" + "01" + String.format("%02x00", i) + "0100" + "01000000"), "book slot " + i + ": " + hex);
            }
            byte[] e = answer(game.exchange(PacketWriter.message("PqEnhanceMonsterCard").u32(0).u32(1).u32(1).toBytes()), "PrEnhanceMonsterCard");
            assertEquals(0, new PacketReader(e, 4).u32());
            String hex = HexFormat.of().formatHex(e);
            assertTrue(hex.contains("020100"), "material slot 1 removed: " + hex);
            assertTrue(hex.contains("04" + "0000" + "0900" + "01000000"), "slot 0 updated with xp: " + hex);
        }
    }
}
