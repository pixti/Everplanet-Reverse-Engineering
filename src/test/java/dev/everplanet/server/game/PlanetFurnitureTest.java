package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.planet.PlanetData;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** my planet furniture lift / move / recall and grade-up refusals in a session (K request forms, WORK.md 4.82). */
class PlanetFurnitureTest {

    private static final long FURNI = 207000054L;    // a furniture of the 레드리프 가구 구슬

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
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

    private static byte[] only(List<byte[]> got, String cls) {
        return got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of(cls)).findFirst().orElse(null);
    }

    private static long count(List<byte[]> got, String cls) {
        return got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of(cls)).count();
    }

    /** the bag slot of an inventory 'set' entry [03][u16 slot][01 | 03][u32 item].. in a PdStatArchive. */
    private static int slotOf(byte[] archive, long item) {
        String h = hex(archive);
        String it = hex(new PacketWriter(4).u32(item).toBytes());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("03([0-9a-f]{4})0[13]" + it).matcher(h);
        assertTrue(m.find(), "item entry in " + h);
        return new PacketReader(HexFormat.of().parseHex(m.group(1)), 0).u16();
    }

    /** one furniture into the bag (admin channel): its slot (the furniture does not stack). */
    private int give(TestClient game, BufferedReader in, OutputStream out) throws IOException {
        assertEquals(1, call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + FURNI + ", \"count\": 1}}").path("data").asInt());
        return slotOf(only(game.barrier(), "PdStatArchive"), FURNI);
    }

    @Test
    void liftMoveRecallAndGradeRefusal() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            call(in, out, "{\"op\": \"planet_enter\"}");
            byte[] mz = only(game.barrier(), "PdChaMoveZone");
            assertNotNull(mz);
            long owner = new PacketReader(mz, 8).u32();
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(3).toBytes());      // zone kind 3 = planet

            // two placed: numbers 1 and 2
            for (int i = 0; i < 2; i++) {
                int slot = give(game, in, out);
                List<byte[]> got = game.exchange(PacketWriter.message("PqPlanetFurniAdd").u32(slot).u32(FURNI).u32(0x62 + i).u32(0x3f).u32(0).u16(0x010b).u16(0).toBytes());
                assertEquals(hex(PlanetData.furnitureOp(owner, i + 1, FURNI, 0x62 + i, 0x3f, 0x010b)), hex(only(got, "PdPlanetOp")));
            }
            // lift 2 -> hidden; put down at (0x70, 0x40), rotation 3, size 1 -> update
            List<byte[]> lift = game.exchange(PacketWriter.message("PuPlanetFurniLift").u16(2).u16(0).toBytes());
            assertEquals(hex(PlanetData.furnitureOp(owner, PlanetData.FURNI_HIDE, 2, FURNI, 0x63, 0x3f, 0x010b)), hex(only(lift, "PdPlanetOp")));
            List<byte[]> put = game.exchange(PacketWriter.message("PuPlanetFurniChange").u8(1).zeros(3).u32(0x70).u32(0x40).u32(0).u8(3).u8(1).u16(0).toBytes());
            assertEquals(hex(PlanetData.furnitureOp(owner, PlanetData.FURNI_UPDATE, 2, FURNI, 0x70, 0x40, 0x0103)), hex(only(put, "PdPlanetOp")));
            assertEquals(0, game.exchange(PacketWriter.message("PuPlanetFurniChange").u8(1).zeros(19).toBytes()).size(), "nothing lifted: no answer");

            // lift 1 and put it in the bag while placing it
            game.exchange(PacketWriter.message("PuPlanetFurniLift").u16(1).u16(0).toBytes());
            List<byte[]> rec = game.exchange(PacketWriter.message("PqPlanetDeployingFurniRecall").u16(1).u16(0).toBytes());
            assertEquals(hex(PlanetData.furnitureOp(owner, PlanetData.FURNI_DELETE, 1, FURNI, 0x62, 0x3f, 0x010b)), hex(only(rec, "PdPlanetOp")));
            byte[] pr = only(rec, "PrPlanetDeployingFurniRecall");
            assertEquals(0, new PacketReader(pr, 4).u32());
            assertTrue(hex(pr).contains(hex(new PacketWriter(4).u32(FURNI).toBytes())), "the item back in the bag: " + hex(pr));

            // batch recall of 2 (and a number that is not there)
            List<byte[]> batch = game.exchange(PacketWriter.message("PqPlanetFurniBatchRecall").u32(2).u16(2).u16(9).toBytes());
            assertEquals(1, count(batch, "PdPlanetOp"));
            assertEquals(0, new PacketReader(only(batch, "PrPlanetFurniBatchRecall"), 4).u32());

            // a new furniture after the recalls is number 1 again
            int slot = give(game, in, out);
            List<byte[]> again = game.exchange(PacketWriter.message("PqPlanetFurniAdd").u32(slot).u32(FURNI).u32(0x50).u32(0x50).u32(0).u16(0).u16(0).toBytes());
            assertEquals(hex(PlanetData.furnitureOp(owner, 1, FURNI, 0x50, 0x50, 0)), hex(only(again, "PdPlanetOp")));

            // furniture action on 1 -> state echo [0][no][0][value][time]; on a missing one -> 311
            List<byte[]> act = game.exchange(PacketWriter.message("PuPlanetFurniAction").u16(1).u16(0).u32(2).toBytes());
            assertEquals("0000000001000000" + "02000000", hex(only(act, "PdPlanetFurniAction")).substring(8, 32));
            assertEquals(311, new PacketReader(only(game.exchange(PacketWriter.message("PuPlanetFurniAction").u16(7).u16(0).u32(2).toBytes()),
                    "PdPlanetFurniAction"), 4).u32());

            // guestbook: the owner's welcome (number 1) and a post (2); delete 2
            game.exchange(PacketWriter.message("PqPlanetBoardPost").u32(owner).u32(1).wstr("안녕").u16(0).toBytes());
            game.exchange(PacketWriter.message("PqPlanetBoardPost").u32(owner).u32(0).wstr("글").u16(0).toBytes());
            assertEquals(hex(PacketWriter.message("PrPlanetBoardDelete").u32(0).u32(owner).u32(2).toBytes()),
                    hex(only(game.exchange(PacketWriter.message("PqPlanetBoardDelete").u32(owner).u32(2).toBytes()), "PrPlanetBoardDelete")));
            byte[] load = only(game.exchange(PacketWriter.message("PqPlanetBoardLoad").u32(owner).toBytes()), "PrPlanetBoardLoad");
            assertEquals(1, new PacketReader(load, 12).u32(), "one post left");
            assertEquals(304, new PacketReader(only(game.exchange(PacketWriter.message("PqPlanetBoardDelete").u32(owner).u32(2).toBytes()),
                    "PrPlanetBoardDelete"), 4).u32());

            // another player's planet: PdPlanetEnter [283 charNotFound][owner]
            assertEquals(hex(PacketWriter.message("PdPlanetEnter").u32(283).u32(12345).toBytes()),
                    hex(only(game.exchange(PacketWriter.message("PuPlanetEnter").u32(12345).u32(0).toBytes()), "PdPlanetEnter")));

            // grade up: planet level 5 < 40 -> PdPlanetGradeUp [290]
            List<byte[]> grade = game.exchange(PacketWriter.message("PuPlanetGradeUp").toBytes());
            assertEquals(1, grade.size());
            assertEquals(hex(PacketWriter.message("PdPlanetGradeUp").u32(290).toBytes()), hex(grade.get(0)));
            // level up: the template character (L1) is below the planet level 5 -> [289]
            assertEquals(hex(PacketWriter.message("PrPlanetLevelUp").u32(289).toBytes()),
                    hex(only(game.exchange(PacketWriter.message("PqPlanetLevelUp").toBytes()), "PrPlanetLevelUp")));
        }
    }
}
