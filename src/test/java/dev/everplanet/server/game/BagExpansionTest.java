package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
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

/** the bag expansion tickets (ItemClass 75 .. 79): + 6 slots a tab, entry kind 8, at most 60 (WORK.md 4.89). */
class BagExpansionTest {

    private static final long EQUIP_TICKET = 253030001L;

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

    private static int slotOf(List<byte[]> got, long item) {
        String it = HexFormat.of().formatHex(new PacketWriter(4).u32(item).toBytes());
        for (byte[] f : got) {
            Matcher m = Pattern.compile("03([0-9a-f]{4})0[13]" + it).matcher(HexFormat.of().formatHex(f));
            if (m.find()) {
                return new PacketReader(HexFormat.of().parseHex(m.group(1)), 0).u16();
            }
        }
        throw new AssertionError("no entry for " + item);
    }

    @Test
    void chaSelectCarriesTheTabSizes() {
        var ser = new dev.everplanet.server.character.ChaSelectSerializer(new dev.everplanet.server.data.DataRoot(dev.everplanet.server.ReferenceData.root()), 24);
        var save = ser.defaultSave();
        int plain = ser.totalRecords(save);
        save.bagSlots = new java.util.TreeMap<>(java.util.Map.of("200", 12, "1000", 6));
        assertEquals(plain + 18, ser.totalRecords(save));
        assertEquals(235, ser.slotOf(save, 30 + 35), "tab 200 now 36 slots");
        assertEquals(400, ser.slotOf(save, 30 + 36));
        assertEquals(1400, ser.slotOf(save, ser.totalRecords(save) - 24), "the vault after the six tabs");
        String hex = HexFormat.of().formatHex(ser.serialize(save));
        assertTrue(hex.contains("24000000" + "42000000" + "18000000" + "5a000000"), "layout: tab 0 36 slots ends at 66, tab 1 24 ends at 90");
    }

    @Test
    void ticketGrowsTheEquipmentTab() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            // 24 (test bag size) + 6 x 6 = 60, the seventh is refused (the tickets stack by 3: one at a time)
            int slot = 0;
            for (int i = 0; i < 7; i++) {
                call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + EQUIP_TICKET + ", \"count\": 1}}");
                slot = slotOf(game.barrier(), EQUIP_TICKET);
                if (i == 6) {
                    break;
                }
                List<byte[]> got = game.exchange(PacketWriter.message("PqInvenUse").u32(slot).toBytes());
                byte[] use = got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of("PrInvenUse")).findFirst().orElseThrow();
                assertTrue(HexFormat.of().formatHex(use).endsWith("08020006"), HexFormat.of().formatHex(use));
            }
            List<byte[]> full = game.exchange(PacketWriter.message("PqInvenUse").u32(slot).toBytes());
            assertEquals(0, full.get(0)[4], "refused: [u8 0][slot]..");
            // the new slots hold items: 60 pieces of non-stacking equipment fill 200 .. 259
            JsonNode r = call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 201031201, \"count\": 60}}");
            assertEquals(60, r.path("data").asInt(), r.toString());
        }
    }
}
