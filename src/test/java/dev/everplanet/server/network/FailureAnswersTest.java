package dev.everplanet.server.network;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.MessageNames;
import dev.everplanet.server.protocol.PacketFormatException;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** a handler that fails before it answered: the client gets a refusal where the form is known (REVIEW 26.6, WORK.md 4.121). */
class FailureAnswersTest {

    private static final List<String> REQUESTS = List.of("PqPetSummon", "PqInvenMove", "PqShopBuy", "PqRepair", "PqQuestReport", "PqSyncTick");

    @TempDir
    Path saves;

    @Test
    @DisplayName("every refusal has exactly the fields the K reader reads")
    void forms() throws IOException {
        Map<String, String> skeletons = new HashMap<>();
        for (JsonNode r : new ObjectMapper().readTree(ReferenceData.require("analysis/catalog/korean-client-message-compare.json").toFile()).get("rows")) {
            if (r.path("status").asText().equals("CONFIRMED_SAME")) {
                skeletons.put(r.get("name").asText(), r.path("skeleton_t1").asText().replaceAll("^\\{\\w+ ?| *}$", ""));
            }
        }
        Map<String, Integer> zeros = Map.of("u32 b15 u8", 16, "u32 u8 b15 u8", 17, "u32 u8 b15 u8 u8 n", 22);
        int n = 0;
        for (String answer : skeletons.keySet()) {
            String request = "Pq" + answer.substring(2);
            if (answer.startsWith("Pr") && FailureAnswers.answerOf(request) != null) {
                assertEquals(8 + zeros.get(skeletons.get(answer)), FailureAnswers.refusal(request).length, answer);
                n++;
            }
        }
        assertEquals(38, n, "every entry is a K message with the same form in both clients");
        assertNull(FailureAnswers.answerOf("PqQuestReport"));
        assertNull(FailureAnswers.answerOf("PuGemSynth"));
    }

    @Test
    @DisplayName("refused once; not after an answer, not for an unknown form; the connection goes on")
    void behaviour() throws Exception {
        MessageDispatcher d = new MessageDispatcher()
                .register("PqSyncTick", (c, b) -> c.send("PrSyncTick", PacketWriter.message("PrSyncTick").u32(new PacketReader(b, 4).u32()).u32(0).toBytes(), "test"))
                .register("PqPetSummon", (c, b) -> {
                    throw new IllegalStateException("test");
                })
                .register("PqInvenMove", (c, b) -> {
                    c.send("PrInvenMove", PacketWriter.message("PrInvenMove").u32(0).zeros(16).toBytes(), "test");
                    throw new IllegalStateException("after the answer");
                })
                .register("PqShopBuy", (c, b) -> {
                    c.send("PdItemGet", PacketWriter.message("PdItemGet").u32(0).toBytes(), "test");
                    throw new PacketFormatException("broken item record");
                })
                .register("PqRepair", (c, b) -> { })
                .register("PqQuestReport", (c, b) -> {
                    throw new IllegalStateException("form not known");
                })
                .freeze();
        try (GameServer server = TestServers.start(saves); ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             TestClient c = new TestClient(ss.getLocalPort())) {
            ClientConnection conn = new ClientConnection(ss.accept(), server.context(), d, MessageNames.of(Set.copyOf(REQUESTS)));
            Thread t = Thread.ofVirtual().start(conn);
            c.read();                                              // PcFirstMessage
            assertEquals(List.of("PrPetSummon 01000000" + "00".repeat(16)), ask(c, "PqPetSummon"));
            assertEquals(List.of("PrPetSummon 01000000" + "00".repeat(16)), ask(c, "PqPetSummon"));
            assertEquals(List.of("PrInvenMove 00000000" + "00".repeat(16)), ask(c, "PqInvenMove"));
            assertEquals(List.of("PdItemGet 00000000", "PrShopBuy 01000000" + "00".repeat(17)), ask(c, "PqShopBuy"));
            assertEquals(List.of(), ask(c, "PqRepair"), "a handler that chose not to answer is left alone");
            assertEquals(List.of(), ask(c, "PqQuestReport"));
            conn.close();
            t.join(5000);
            assertTrue(!t.isAlive());
        }
    }

    private static List<String> ask(TestClient c, String request) throws IOException {
        Map<Integer, String> names = new HashMap<>();
        for (String n : List.of("PrPetSummon", "PrInvenMove", "PrShopBuy", "PdItemGet")) {
            names.put(ClassHash.of(n), n);
        }
        return c.exchange(PacketWriter.message(request).u32(0).toBytes()).stream()
                .map(f -> names.get(ClassHash.ofBody(f)) + " " + HexFormat.of().formatHex(f, 4, f.length)).toList();
    }
}
