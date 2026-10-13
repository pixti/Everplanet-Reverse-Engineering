package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.profession.ProfessionData;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** professions against the T3 2nd capture (analysis/net/T3-20261008-232823): data, answer bytes, a socket session. */
class ProfessionHandlersTest {

    @TempDir
    Path saves;

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    private static byte[] bytes(String h) {
        return HexFormat.of().parseHex(h);
    }

    @Test
    void professionDbAndRecipeTable() {
        ReferenceData.require("extracted/official/GameDb/@kr/ProfessionDb.bml.xml");
        ProfessionData d = new ProfessionData(new DataRoot(ReferenceData.root()));
        assertEquals("herbalism", d.profession(1).type());
        assertEquals("metalsmithing", d.profession(7).type());
        assertEquals("farming", d.profession(9).type());
        assertEquals(100, d.grade(1).cost());
        assertEquals(20, d.grade(2).requiredLevel());
        assertEquals(7, d.recipeProfession(10136012));         // T3 success after learning 7
        assertEquals(2, d.recipeProfession(10310001));
    }

    @Test
    void answersMatchT3() {
        assertEquals("7ebfa83b010000000100000001000000", hex(ProfessionHandlers.learnAnswer(1, 1)));
        assertEquals("7ebfa83b010000000900000001000000", hex(ProfessionHandlers.learnAnswer(9, 1)));
        assertEquals("0569887202000000", hex(ProfessionHandlers.unlearnAnswer(2)));
        assertEquals("b0823c670000000071519d00", hex(ProfessionHandlers.recipeAnswer(false, 10310001)));
        assertEquals("b0823c6701000000cca99a00", hex(ProfessionHandlers.recipeAnswer(true, 10136012)));
    }

    /** T3 requests replayed on the saved character 899: learn 금속세공술 (money -100, T3 bytes), its recipe (1), a recipe of another profession (0), unlearn. */
    @Test
    void learnRecipeUnlearnSession() throws IOException {
        var cfg = TestServers.config(saves);
        cfg.game.importSaves = ReferenceData.require("tools/local_server/saves");      // character 899 (money 54 M)
        cfg.game.save = true;                // reads the copied saves (writes go to the temp folder)
        try (GameServer server = GameServer.start(cfg.build()); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            List<byte[]> got = c.exchange(bytes("bf4b042e07000000014c141076000030"));
            assertEquals(2, got.size());
            assertEquals("e0958b2700000000000000000000000004000000010000000163" + "03", hex(got.get(0)));
            assertEquals("7ebfa83b010000000700000001000000", hex(got.get(1)));
            assertEquals(List.of("b0823c6701000000cca99a00"), c.exchange(bytes("f1ef205acca99a0076000030")).stream().map(ProfessionHandlersTest::hex).toList());
            assertEquals(List.of("b0823c670000000071519d00"), c.exchange(bytes("f1ef205a71519d006a000030")).stream().map(ProfessionHandlersTest::hex).toList());
            assertEquals(List.of("0569887207000000"), c.exchange(bytes("c6e4df7707000000")).stream().map(ProfessionHandlersTest::hex).toList());
            // learning again after the unlearn charges again
            assertEquals(2, c.exchange(bytes("bf4b042e07000000014c141076000030")).size());
        }
    }
}
