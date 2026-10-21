package dev.everplanet.server.game;

import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** requests that used to go unanswered when refused (WORK.md 4.91): identify, skill learning. */
class RefusalAnswersTest {

    @TempDir
    Path saves;

    private static byte[] answer(List<byte[]> got, String cls) {
        return got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of(cls)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + cls));
    }

    @Test
    void refusalsAreAnswered() throws IOException {
        try (GameServer server = TestServers.start(saves); TestClient game = new TestClient(server.port())) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            // identify of an empty slot: [0][0][slot] + empty archive
            byte[] id = answer(game.exchange(PacketWriter.message("PqItemIdentify").u32(299).toBytes()), "PrItemIdentify");
            assertEquals("0000" + "2b010000" + "00".repeat(16), HexFormat.of().formatHex(id, 4, id.length));
            // a skill id that is not in the table: code 1 + empty archive
            byte[] sk = answer(game.exchange(PacketWriter.message("PqSchoolSkillLearn").u32(1).toBytes()), "PrSchoolSkillLearn");
            assertEquals("01000000" + "00".repeat(16), HexFormat.of().formatHex(sk, 4, sk.length));
        }
    }
}
