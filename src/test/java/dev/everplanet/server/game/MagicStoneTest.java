package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.item.MagicStoneData;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 마석 (WORK.md 4.101): record forms, GameConstDbLocal rules, attach / upgrade / decompose / move over a socket. */
class MagicStoneTest {

    private static final long CHICK = 201010004L;      // 병아리 한 벌 (overlay 상의, b24)
    private static final long COW = 201010005L;        // 젖소 한 벌
    private static final long RED_TOP_1 = 206100112L;  // 1급 적마석 (상의)
    private static final long RED_CAP_1 = 206100111L;  // 1급 적마석 (모자)

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    private static String u32(long v) {
        return HexFormat.of().formatHex(new PacketWriter(4).u32(v).toBytes());
    }

    @Test
    void records() {
        byte[] plain = HexFormat.of().parseHex("01" + u32(CHICK));
        byte[] obj = ItemRecord.withEmptyObject(plain);
        assertEquals("05" + u32(CHICK) + "0000", HexFormat.of().formatHex(obj));
        byte[] st = ItemRecord.withMagicStone(obj, RED_TOP_1);
        assertEquals(RED_TOP_1, ItemRecord.magicStone(st));
        assertEquals("05" + u32(CHICK) + "4000" + "08" + "01" + "00" + u32(RED_TOP_1), HexFormat.of().formatHex(st));
        assertNull(ItemRecord.magicStone(ItemRecord.withMagicStone(st, 0)));
        assertEquals(3, MagicStoneData.grade(206100311L));
        assertEquals(206100511L, MagicStoneData.withGrade(206100311L, 5));
    }

    @Test
    void rules() {
        ReferenceData.require("extracted/official/GameDb/@kr/GameConstDbLocal.bml.xml");
        MagicStoneData d = new MagicStoneData(new DataRoot(ReferenceData.root()));
        assertEquals(0.92, d.upgrade(1).up(), 1e-9);
        assertEquals(0.28, d.upgrade(7).broken(), 1e-9);
        assertEquals(5, d.upgrade(9).downLevels());
        assertNull(d.upgrade(10));
        assertEquals(204890003L, d.decomposeReward());
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    private void call(BufferedReader in, OutputStream out, String request) throws IOException {
        out.write((request + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        json.readTree(in.readLine());
    }

    private static int slotOf(List<byte[]> got, long item) {
        String it = u32(item);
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

    private static long code(byte[] a) {
        return new PacketReader(a, 4).u32();
    }

    private int give(BufferedReader in, OutputStream out, TestClient game, long item) throws IOException {
        call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + item + "}}");
        return slotOf(game.barrier(), item);
    }

    @Test
    void attachUpgradeDecomposeMove() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            game.barrier();
            int chick = give(in, out, game, CHICK);
            int cow = give(in, out, game, COW);
            int cap = give(in, out, game, RED_CAP_1);
            int top = give(in, out, game, RED_TOP_1);

            assertEquals(MagicStoneHandlers.STONE_TYPE_NOT_MATCH, code(answer(game.exchange(PacketWriter.message("PqMagicStoneAttach").u32(chick).u32(1).u8(0)
                    .u32(cap).toBytes()), "PrMagicStoneAttach")), "a 모자 stone on a 상의");
            byte[] a = answer(game.exchange(PacketWriter.message("PqMagicStoneAttach").u32(chick).u32(1).u8(0).u32(top).toBytes()), "PrMagicStoneAttach");
            assertEquals(0, code(a));
            assertTrue(HexFormat.of().formatHex(a).contains("4000" + "08" + "01" + "00" + u32(RED_TOP_1)), "the stone socket in the overlay record");

            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 204890003, \"count\": 5}}");
            game.barrier();
            a = answer(game.exchange(PacketWriter.message("PqMagicStoneUpgrade").u32(cap).toBytes()), "PrMagicStoneUpgrade");
            assertEquals(0, code(a));
            PacketReader r = new PacketReader(a, 8);
            long result = r.u32();
            assertTrue(result >= MagicStoneHandlers.UPGRADE_UP && result <= MagicStoneHandlers.UPGRADE_BREAK, "result " + result);
            assertEquals(cap, r.u32(), "the stone's slot (the K window reads the stone from it)");

            if (result != MagicStoneHandlers.UPGRADE_BREAK) {
                a = answer(game.exchange(PacketWriter.message("PqDecomposeMagicStone").u32(cap).toBytes()), "PrDecomposeMagicStone");
                assertEquals(0, code(a));
            }

            int mover = give(in, out, game, 203051059L);
            a = answer(game.exchange(PacketWriter.message("PqMagicStoneMove").u32(mover).u32(chick).u32(cow).toBytes()), "PrMagicStoneMove");
            assertEquals(0, code(a));
            String hex = HexFormat.of().formatHex(a);
            assertTrue(hex.contains("4000" + "08" + "01" + "00" + "00000000"), "the source socket emptied: " + hex);
            assertEquals(MagicStoneHandlers.CANNOT_ATTACH, code(answer(game.exchange(PacketWriter.message("PqMagicStoneMove").u32(mover).u32(chick).u32(cow)
                    .toBytes()), "PrMagicStoneMove")), "the mover is used up");
        }
    }
}
