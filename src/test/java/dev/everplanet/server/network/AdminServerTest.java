package dev.everplanet.server.network;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.MoveZone;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** the GameConsole admin channel (the reference's JSON-lines protocol) driving a connected game session. */
class AdminServerTest {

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
    void consoleOpsReachTheGameSession() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            JsonNode ping = call(in, out, "{\"op\": \"ping\"}");
            assertTrue(ping.path("ok").asBoolean());
            assertFalse(ping.path("data").path("game_connected").asBoolean());
            JsonNode noGame = call(in, out, "{\"op\": \"status\"}");
            assertFalse(noGame.path("ok").asBoolean(), "game ops need a game connection");

            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());

            JsonNode st = call(in, out, "{\"op\": \"status\"}");
            assertTrue(st.path("ok").asBoolean(), st.toString());
            assertEquals(257, st.path("data").path("map").asInt());

            JsonNode item = call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 203010001, \"count\": 3}}");
            assertEquals(3, item.path("data").asInt(), item.toString());
            List<byte[]> got = game.barrier();
            assertEquals(ClassHash.of("PdStatArchive"), ClassHash.ofBody(got.get(0)), "the item reaches the game client");

            JsonNode warp = call(in, out, "{\"op\": \"warp\", \"args\": {\"map\": \"258\"}}");
            assertTrue(warp.path("data").asBoolean(), warp.toString());
            byte[] mz = game.barrier().get(0);
            assertEquals(258, MoveZone.mapId(mz));

            JsonNode town = call(in, out, "{\"op\": \"warp\", \"args\": {\"map\": \"없는맵\"}}");
            assertFalse(town.path("data").asBoolean());
            assertTrue(town.path("lines").get(1).asText().startsWith("마을:"));

            assertTrue(call(in, out, "{\"op\": \"heal\"}").path("data").asBoolean());
            assertTrue(call(in, out, "{\"op\": \"live\"}").path("data").has("regions"));
            assertFalse(call(in, out, "{\"op\": \"nope\"}").path("ok").asBoolean());
        }
    }
}
