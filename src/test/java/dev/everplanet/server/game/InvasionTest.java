package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 몬스터 침공 (MonsterInvasionTable): the notice, then the four summoner reactors in the invaded map (WORK.md 4.89). */
class InvasionTest {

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
    void table() {
        List<Invasions.Invasion> t = Invasions.table(new DataRoot(ReferenceData.root()));
        assertEquals(21, t.size());
        Invasions.Invasion farm = t.stream().filter(i -> i.id() == 7).findFirst().orElseThrow();
        assertEquals("n2:7", farm.mapKey());
        assertEquals(15000215, farm.boss());
        assertEquals(54.0, farm.x());
    }

    @Test
    void summonersInTheInvadedMap() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            assertEquals("n2:7", call(in, out, "{\"op\": \"invasion\", \"args\": {\"id\": 7}}").path("data").asText());
            List<byte[]> notice = game.barrier();
            assertTrue(notice.stream().anyMatch(f -> ClassHash.ofBody(f) == ClassHash.of("PdZoneEffect")), "the start notice");
            assertTrue(notice.stream().noneMatch(f -> ClassHash.ofBody(f) == ClassHash.of("PdReactorSpawn")), "not in that map yet");
            JsonNode w = call(in, out, "{\"op\": \"warp\", \"args\": {\"map\": \"519\"}}");
            assertTrue(w.path("data").asBoolean(), w.toString());
            game.barrier();
            List<byte[]> ack = game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            assertEquals(4, ack.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of("PdReactorSpawn")).count(), "fx + boss + mini boss + veteran summoners");
        }
    }
}
