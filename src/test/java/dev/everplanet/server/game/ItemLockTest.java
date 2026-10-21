package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.item.ItemRecord;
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
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** item lock devices (WORK.md 4.93): PqInvenItemLock, record flag 0x20, locked items not sold, PuTryUnlockItem. */
class ItemLockTest {

    private static final long DEVICE_7 = 253200003L;
    private static final long DAGGER = 201414709L;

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

    /** K form (check 2026-10-22): [target slot][device days][device slot][device serial]. */
    private static byte[] lockRequest(int device, long item, int slot) {
        return PacketWriter.message("PqInvenItemLock").u32(slot).u32(7).u32(device).u32(0).u32(0).toBytes();
    }

    @Test
    void lockDeviceLocksForItsDays() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + DEVICE_7 + "}}");
            int device = slotOf(game.barrier(), DEVICE_7);
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + DAGGER + "}}");
            int dagger = slotOf(game.barrier(), DAGGER);

            // a device used on itself (not equipment): 593
            byte[] bad = answer(game.exchange(lockRequest(device, DEVICE_7, device)), "PrInvenItemLock");
            assertEquals(593, new PacketReader(bad, 4).u32());

            byte[] ok = answer(game.exchange(lockRequest(device, DAGGER, dagger)), "PrInvenItemLock");
            assertEquals(0, new PacketReader(ok, 4).u32());
            String hex = HexFormat.of().formatHex(ok);
            Matcher m = Pattern.compile("07" + HexFormat.of().formatHex(new PacketWriter(2).u16(dagger).toBytes()) + "([0-9a-f]+)$").matcher(hex);
            assertTrue(m.find(), hex);
            Integer until = ItemRecord.lockUntil(HexFormat.of().parseHex(m.group(1)));
            assertNotNull(until, "record flag 0x20");
            long days = java.time.Duration.between(LocalDateTime.now(), ItemRecord.unpackDate(until)).toHours();
            assertTrue(days >= 7 * 24 - 1 && days <= 7 * 24, "7 days: " + days + " h");

            // the window repeats the request until the answer: a copy right after the lock is dropped
            assertTrue(game.exchange(lockRequest(device, DAGGER, dagger)).stream().noneMatch(f -> ClassHash.ofBody(f) == ClassHash.of("PrInvenItemLock")));
            // locked again (another device - one a slot): 594
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + DEVICE_7 + "}}");
            int device2 = slotOf(game.barrier(), DEVICE_7);
            byte[] again = answer(game.exchange(lockRequest(device2, DAGGER, dagger)), "PrInvenItemLock");
            assertEquals(594, new PacketReader(again, 4).u32());
            // a locked item is not sold (T2 failure form: 25 zero bytes)
            byte[] sell = answer(game.exchange(PacketWriter.message("PqShopSell").u32(dagger).u32(1).toBytes()), "PrShopSell");
            assertEquals("00".repeat(25), HexFormat.of().formatHex(sell, 4, sell.length));
            // nothing due yet
            assertTrue(game.exchange(PacketWriter.message("PuTryUnlockItem").toBytes()).stream()
                    .noneMatch(f -> ClassHash.ofBody(f) == ClassHash.of("PdStatArchive")));
        }
    }

    @Test
    void dueLocksEnd() {
        dev.everplanet.server.ReferenceData.require("analysis/dttb-json/ItemTable.json");
        var data = new dev.everplanet.server.item.ItemData(new dev.everplanet.server.data.DataRoot(dev.everplanet.server.ReferenceData.root()));
        assertEquals(7, data.lockDays(DEVICE_7));
        assertEquals(100, data.lockDays(253200001L));
        assertNull(data.lockDays(DAGGER));
        var inv = new dev.everplanet.server.item.Inventory(data, 24);
        inv.add(DAGGER, 1);
        int slot = inv.bagFor(DAGGER);
        inv.lock(slot, ItemRecord.packDate(LocalDateTime.now().minusMinutes(1)));
        assertNotNull(inv.lockAt(slot));
        List<byte[]> out = new java.util.ArrayList<>();
        assertEquals(List.of(slot), inv.unlockDue(LocalDateTime.now(), out));
        assertNull(inv.lockAt(slot));
        assertEquals(7, out.get(0)[0]);
    }
}
