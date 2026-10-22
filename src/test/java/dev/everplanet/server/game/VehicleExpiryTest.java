package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.GameMessages;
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
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** vehicle periods (WORK.md 4.95): PdVehicleAcquired dates, capsule b63 days, PdVehicleExpired. */
class VehicleExpiryTest {

    /** 길들인 황금 토토 소환권: b63 30 days. */
    private static final long CAPSULE_30 = 203080036L;

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void forms() {
        // T2 2026-09-28: vehicle 0x016e38c7 until f2b4 9a2e (2026-10-29 13:15:20)
        assertEquals("6681340001c7386e01f2b49a2e", HexFormat.of().formatHex(GameMessages.vehicleAcquired(0x016e38c7L, 0x2e9ab4f2)));
        assertEquals(LocalDateTime.of(2026, 10, 29, 13, 15, 20), ItemRecord.unpackDate(0x2e9ab4f2));
        assertEquals("0d33047f" + "02000000" + "c7386e01" + "c8386e01",
                HexFormat.of().formatHex(GameMessages.vehicleExpired(List.of(0x016e38c7L, 0x016e38c8L))));
        ReferenceData.require("analysis/dttb-json/ItemTable.json");
        ItemData d = new ItemData(new DataRoot(ReferenceData.root()));
        assertEquals(30, d.vehicleDays(CAPSULE_30));
        assertNull(d.vehicleDays(203080001L), "no b63");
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

    @Test
    void capsuleGivesItsDaysAndASecondOneExtends() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            LocalDateTime[] until = new LocalDateTime[2];
            for (int i = 0; i < 2; i++) {
                call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + CAPSULE_30 + "}}");
                int slot = slotOf(game.barrier(), CAPSULE_30);
                byte[] acq = game.exchange(PacketWriter.message("PuInvenUseFuncItem").u32(slot).u32(CAPSULE_30).u64(0).u32(0).toBytes()).stream()
                        .filter(f -> ClassHash.ofBody(f) == ClassHash.of("PdVehicleAcquired")).findFirst().orElseThrow();
                until[i] = ItemRecord.unpackDate((int) new PacketReader(acq, 9).u32());
            }
            long h0 = Duration.between(LocalDateTime.now(), until[0]).toHours();
            assertTrue(h0 >= 30 * 24 - 1 && h0 <= 30 * 24, "30 days: " + h0 + " h");
            long h1 = Duration.between(until[0], until[1]).toHours();
            assertTrue(h1 >= 30 * 24 - 1 && h1 <= 30 * 24, "the second capsule adds 30 days: " + h1 + " h");
            // a 10-day feed on that vehicle (24000036 = capsule % 10000 + 24000000): 10 more days
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 203054023}}");
            int feed = slotOf(game.barrier(), 203054023L);
            byte[] fed = game.exchange(PacketWriter.message("PuExtendVehicle").u32(24000036L).u32(203054023L).u32(feed).toBytes()).stream()
                    .filter(f -> ClassHash.ofBody(f) == ClassHash.of("PdVehicleAcquired")).findFirst().orElseThrow();
            long h2 = Duration.between(until[1], ItemRecord.unpackDate((int) new PacketReader(fed, 9).u32())).toHours();
            assertTrue(h2 >= 10 * 24 - 1 && h2 <= 10 * 24, "the feed adds 10 days: " + h2 + " h");
            // not due: nothing expires
            assertTrue(game.exchange(PacketWriter.message("PuTryExpireVehicle").toBytes()).stream()
                    .noneMatch(f -> ClassHash.ofBody(f) == ClassHash.of("PdVehicleExpired")));
        }
    }
}
