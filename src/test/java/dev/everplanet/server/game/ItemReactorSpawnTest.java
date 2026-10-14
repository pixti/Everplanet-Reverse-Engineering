package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.MoveZone;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A quest item that spawns a reactor (T1-20261004-013539 8219: item 231005600 at Evergreen Pier -> PdReactorSpawn
 * 5010007 at the region 6010010 circle (359, 404)).
 */
class ItemReactorSpawnTest {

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
    void scriptArgumentBase() throws IOException {
        ObjectMapper m = new ObjectMapper();
        assertEquals(3, Reactors.argBase(m.readTree("[\"\", 0, 0, 2, 1019008, 0]")));
        assertEquals(4, Reactors.argBase(m.readTree("[\"\", 0, 1, 118, 1, 1117313, 1]")));
        assertEquals(5, Reactors.argBase(m.readTree("[\"\", 1, 393, \"*\", 0, 15000019, 120000]")));
        assertEquals(7, Reactors.argBase(m.readTree("[\"\", 2, 418, \"*\", 419, \"*\", 0, 5060230, \"cold\"]")));
    }

    @Test
    void questItemSpawnsItsReactor() throws IOException {
        ReferenceData.require("extracted/official/Map/Evergreen/T2.bml.xml");
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            call(in, out, "{\"op\": \"warp\", \"args\": {\"map\": \"263\", \"x\": 89.75, \"y\": 101.0}}");
            byte[] mz = game.barrier().get(0);
            assertEquals(263, MoveZone.mapId(mz));
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").bytes(MoveZone.zoneKey(mz)).toBytes());
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 231005600, \"count\": 1}}");
            byte[] archive = game.barrier().get(0);
            int slot = -1;
            for (int i = 0; i + 7 < archive.length; i++) {            // kind 3 entry [03][u16 slot][01][u32 item]
                if (archive[i] == 3 && archive[i + 3] == 1 && new PacketReader(archive, i + 4).u32() == 231005600L) {
                    slot = new PacketReader(archive, i + 1).u16();
                }
            }
            assertTrue(slot > 0, "item slot");
            List<byte[]> got = game.exchange(PacketWriter.message("PqInvenUse").u32(slot).toBytes());
            byte[] use = got.stream().filter(m -> ClassHash.ofBody(m) == ClassHash.of("PrInvenUse")).findFirst().orElseThrow();
            assertEquals(java.util.HexFormat.of().formatHex(PacketWriter.message("PrInvenUse").u8(1).u32(slot).u8(1).zeros(16).toBytes()),
                    java.util.HexFormat.of().formatHex(use), "reusable (b18): not consumed, empty archive (T1 8219 form)");
            byte[] spawn = got.stream().filter(m -> ClassHash.ofBody(m) == ClassHash.of("PdReactorSpawn")).findFirst().orElseThrow();
            PacketReader r = new PacketReader(spawn, 8);
            assertEquals(5010007L, r.u32());
            r.u32();
            r.u32();
            float x = r.f32();
            float y = r.f32();
            assertTrue(Math.abs(x * 4 - 359) < 2 && Math.abs(y * 4 - 404) < 2, "region circle nearest the player: " + x * 4 + "," + y * 4);

            // 231021800 needs region 6020003 (PiRegionCheck .., 1): not on this map -> refused, T3 form, the item stays
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 231021800, \"count\": 1}}");
            byte[] arch2 = game.barrier().get(0);
            int slot2 = -1;
            for (int i = 0; i + 7 < arch2.length; i++) {
                if (arch2[i] == 3 && arch2[i + 3] == 1 && new PacketReader(arch2, i + 4).u32() == 231021800L) {
                    slot2 = new PacketReader(arch2, i + 1).u16();
                }
            }
            List<byte[]> refused = game.exchange(PacketWriter.message("PqInvenUse").u32(slot2).toBytes());
            assertEquals(java.util.HexFormat.of().formatHex(PacketWriter.message("PrInvenUse").u8(0).u32(slot2).u8(1).zeros(16).toBytes()),
                    java.util.HexFormat.of().formatHex(refused.get(0)));
            assertEquals(1, refused.size(), "nothing else happens");
        }
    }
}
