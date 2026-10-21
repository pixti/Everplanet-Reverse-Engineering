package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemData;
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
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** the item flags word (record flag 0x40) and unbinding (WORK.md 4.94). */
class UnbindTest {

    /** 무른 전투 번개망치: bindType 3, sellable (b53 1500), rare. */
    private static final long HAMMER = 201526201L;
    /** 구리 번개망치: bindType 3, L10, hammer jobs 31..36, common. */
    private static final long HAMMER_10 = 201526801L;
    /** 의적 임대 단검: bindType 2 (bound when acquired). */
    private static final long DAGGER = 201414709L;

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void flagsWord() {
        // T3 bound cash record [49][item][serial][0x40: 1]
        byte[] cash = HexFormat.of().parseHex("495111170fe90000000000010001000000");
        assertEquals(1, ItemRecord.flagsWord(cash));
        byte[] locked = ItemRecord.withFlagsWord(cash, 1 | ItemRecord.FLAG_LOCKED | 2 << 1);
        assertEquals("495111170fe9000000000001002500000" + "0", HexFormat.of().formatHex(locked));
        assertEquals(2, ItemRecord.unbindCount(locked));
        // a word after both dates: [35 + 40][item][equip][date][lock][word]
        byte[] dated = HexFormat.of().parseHex("353558010c04005a00f2b4e71beeb4fa1c");
        byte[] w = ItemRecord.withFlagsWord(dated, ItemRecord.FLAG_BOUND);
        assertEquals("753558010c04005a00f2b4e71beeb4fa1c01000000", HexFormat.of().formatHex(w));
        assertEquals(ItemRecord.expiry(dated), ItemRecord.expiry(w));
        assertEquals(ItemRecord.lockUntil(dated), ItemRecord.lockUntil(w));
    }

    @Test
    void lockSetsTheLockedBit() {
        ReferenceData.require("analysis/dttb-json/ItemTable.json");
        ItemData data = new ItemData(new DataRoot(ReferenceData.root()));
        assertEquals(3, data.bindType(HAMMER));
        assertEquals(2, data.bindType(DAGGER));
        assertTrue(data.sellable(HAMMER));
        assertFalse(data.sellable(253200004L), "cash lock device");
        Inventory inv = new Inventory(data, 24);
        inv.add(HAMMER, 1);
        int slot = inv.bagFor(HAMMER);
        inv.lock(slot, ItemRecord.packDate(java.time.LocalDateTime.now().plusDays(3)));
        assertEquals(ItemRecord.FLAG_LOCKED, ItemRecord.flagsWord(inv.recordAt(slot)) & ItemRecord.FLAG_LOCKED, "K 0x4a7b00 reads this bit");
        assertTrue(inv.locked(slot, java.time.LocalDateTime.now()));
        inv.unlockDue(java.time.LocalDateTime.now().plusDays(4), new java.util.ArrayList<>());
        assertEquals(0, ItemRecord.flagsWord(inv.recordAt(slot)) & ItemRecord.FLAG_LOCKED);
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

    private static long unbind(TestClient game, int slot) throws IOException {
        byte[] a = game.exchange(PacketWriter.message("PqUnbindItem").u32(slot).toBytes()).stream()
                .filter(f -> ClassHash.ofBody(f) == ClassHash.of("PrUnbindItem")).findFirst().orElseThrow();
        return new PacketReader(a, 4).u32();
    }

    @Test
    void refusalsInTheClientOrder() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + HAMMER + "}}");
            int hammer = slotOf(game.barrier(), HAMMER);
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + DAGGER + "}}");
            int dagger = slotOf(game.barrier(), DAGGER);
            assertEquals(540, unbind(game, 5), "worn slot");
            assertEquals(541, unbind(game, 400), "not equipment / empty");
            assertEquals(543, unbind(game, dagger), "bound when acquired");
            assertEquals(545, unbind(game, hammer), "not bound yet");

            // a level-10 hammer the character can wear (job 31 = a hammer job of b40, L10): worn in weapon slot 16
            // (the K form [worn][bag][-1]) -> bound; taken off again
            call(in, out, "{\"op\": \"job\", \"args\": {\"job\": 31}}");
            for (int i = 0; i < 12; i++) {
                call(in, out, "{\"op\": \"exp\", \"args\": {\"percent\": 100}}");
            }
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + HAMMER_10 + "}}");
            hammer = slotOf(game.barrier(), HAMMER_10);
            List<byte[]> on = game.exchange(PacketWriter.message("PqInvenMove").u32(16).u32(hammer).i32(-1).toBytes());
            byte[] onMsg = on.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of("PrInvenMove")).findFirst().orElseThrow();
            String onHex = HexFormat.of().formatHex(onMsg);
            org.junit.jupiter.api.Assumptions.assumeTrue(new PacketReader(onMsg, 4).u32() == 0, "the test character cannot wear the hammer: " + onHex);
            assertTrue(onHex.contains("071000"), "kind 7 record of slot 16 (bound): " + onHex);
            game.exchange(PacketWriter.message("PqInvenMove").u32(16).u32(hammer).i32(-1).toBytes());
            assertEquals(547, unbind(game, hammer), "no 헤르메스의 주문서");
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 253130001, \"count\": 2}}");
            game.barrier();
            byte[] ok = game.exchange(PacketWriter.message("PqUnbindItem").u32(hammer).toBytes()).stream()
                    .filter(f -> ClassHash.ofBody(f) == ClassHash.of("PrUnbindItem")).findFirst().orElseThrow();
            assertEquals(0, new PacketReader(ok, 4).u32());
            Matcher m = Pattern.compile("07" + HexFormat.of().formatHex(new PacketWriter(2).u16(hammer).toBytes()) + "([0-9a-f]+)$").matcher(HexFormat.of().formatHex(ok));
            assertTrue(m.find());
            int word = ItemRecord.flagsWord(HexFormat.of().parseHex(m.group(1)));
            assertEquals(0, word & ItemRecord.FLAG_BOUND, "unbound");
            assertEquals(1, word >> 1 & 7, "unbound once");
            assertEquals(545, unbind(game, hammer), "not bound any more");
        }
    }
}
