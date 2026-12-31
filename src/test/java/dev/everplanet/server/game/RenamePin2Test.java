package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.character.CharacterIdCodec;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WORK.md 4.103: PqChaRename [4 B S-box cid][wstr name] -> PrChaRename [u32 code] (K 0x77a2c0, msg-schema), the PIN2
 * change / unregister / init acknowledgements and the OfflineAnswers refusal forms (msg-schema = T1 serializers).
 */
class RenamePin2Test {

    @TempDir
    Path saves;

    private static final long OTHER = 5000;            // a second character file (the new roster takes the existing saves)

    private static String ok(long code) {
        return hash("PrChaRename") + GameScenario.u32(code);
    }

    private static String rename(GameScenario sc, long cid, String name) throws IOException {
        return rename(sc, PacketWriter.message("PqChaRename").bytes(CharacterIdCodec.encode(cid)).wstr(name));
    }

    private static String rename(GameScenario sc, PacketWriter w) throws IOException {
        List<byte[]> got = sc.send(w);
        assertEquals(1, got.size());
        return hex(answer(got, "PrChaRename"));
    }

    private static String wstr(String s) {
        return hex(new PacketWriter(64).wstr(s).toBytes());
    }

    private String savedName(long cid) throws IOException {
        return new ObjectMapper().readTree(saves.resolve("character-" + cid + ".json").toFile()).path("name").asText();
    }

    @Test
    @DisplayName("[K 0x77a2c0 form / REGRESSION-LOCK codes] rename: roster, blank, taken (case-insensitive), 12-character limit, short bodies")
    void rename() throws IOException {
        Files.writeString(saves.resolve("character-" + OTHER + ".json"), "{\"char_id\": " + OTHER + ", \"name\": \"Taken\"}");
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.save = true;
        try (GameScenario sc = GameScenario.entered(b)) {
            long cid = sc.server.context().character().get().charId();

            // R4 [REGRESSION-LOCK] the name of another character file, in any case -> NAME_TAKEN 1
            assertEquals(ok(1), rename(sc, cid, "tAKEN"));
            // R1 [form CONFIRMED msg-schema; handling REGRESSION-LOCK] the current character: 0, the list and the save have the name
            assertEquals(ok(0), rename(sc, cid, "새이름"));
            assertEquals("새이름", sc.server.context().character().get().name());
            assertEquals("새이름", savedName(cid));
            byte[] list = answer(sc.send(PacketWriter.message("PqChaList")), "PrChaList");
            assertTrue(hex(list).contains(wstr("새이름")), "PrChaList carries the new name");

            // R2 [REGRESSION-LOCK] not on the roster -> 1; another roster character is renamed in its file
            assertEquals(ok(1), rename(sc, 123456, "Somebody"));
            assertEquals(ok(0), rename(sc, OTHER, "Second"));
            assertEquals("Second", savedName(OTHER));
            assertEquals(ok(1), rename(sc, OTHER, "가나다라마바사아자차카타파"), "13 characters for the other character too");
            // R3 blank / spaces only -> NAME_TAKEN 1
            assertEquals(ok(1), rename(sc, cid, ""));
            assertEquals(ok(1), rename(sc, cid, "   "));
            // R4 a name another character file has, any case; the own current name counts as taken too
            assertEquals(ok(1), rename(sc, cid, "second"));
            assertEquals(ok(1), rename(sc, cid, "SECOND"));
            assertEquals(ok(1), rename(sc, cid, "새이름"));
            assertEquals("새이름", savedName(cid), "refusals leave the name");

            // R7 [Account.MAX_NAME_LENGTH = 12, as PqChaCreate] 12 characters pass, 13 are refused
            assertEquals(ok(0), rename(sc, cid, "가나다라마바사아자차카타"));
            assertEquals(ok(1), rename(sc, cid, "가나다라마바사아자차카타파"));
            assertEquals("가나다라마바사아자차카타", savedName(cid));
            // the name is stripped like a created one ("  Alpha " -> "Alpha"); afterwards "alpha" is taken
            assertEquals(ok(0), rename(sc, cid, "  Alpha "));
            assertEquals("Alpha", savedName(cid));
            assertEquals(ok(1), rename(sc, cid, "alpha"));
            assertEquals(ok(1), rename(sc, cid, " 가나다라마바사아자차카타파 "), "13 characters after the strip");

            // R5 [REGRESSION-LOCK] only the cid (8 B) -> 1; R6 a wstr length past the end -> 1
            assertEquals(ok(1), rename(sc, PacketWriter.message("PqChaRename").bytes(CharacterIdCodec.encode(cid))));
            assertEquals(ok(1), rename(sc, PacketWriter.message("PqChaRename").bytes(CharacterIdCodec.encode(cid)).u32(10).u16('x')));
            assertEquals("Alpha", savedName(cid));
        }
    }

    @Test
    @DisplayName("[capture body / REGRESSION-LOCK reuse] PIN2 change / unregister / init = the PrUserPin2Register body under their own class")
    void pin2Acknowledgements() throws IOException {
        try (GameScenario sc = GameScenario.start(TestServers.config(saves))) {
            byte[] reg = answer(sc.send(PacketWriter.message("PqUserPin2Register").zeros(32)), "PrUserPin2Register");
            assertEquals(16, reg.length, "captured PrUserPin2Register: hash + 12 B");
            assertEquals(0, GameScenario.code(reg));
            for (String cls : List.of("PrUserPin2Change", "PrUserPin2Unregister", "PrUserPin2Init")) {
                List<byte[]> got = sc.send(PacketWriter.message("Pq" + cls.substring(2)).zeros(32));
                assertEquals(1, got.size());
                byte[] a = answer(got, cls);
                assertEquals(ClassHash.of(cls), ClassHash.ofBody(a));
                assertArrayEquals(Arrays.copyOfRange(reg, 4, reg.length), Arrays.copyOfRange(a, 4, a.length), cls + " body");
            }
        }
    }

    @Test
    @DisplayName("[msg-schema forms CONFIRMED, refusal value 1 = GUESS] OfflineAnswers refusals / empty lists; LOG_ONLY requests are not answered")
    void offlineAnswers() throws IOException {
        try (GameScenario sc = GameScenario.entered(TestServers.config(saves))) {
            String zero16 = "00".repeat(16);
            assertEquals(hash("PrGuildApplyConfirm") + "01000000" + "00000000", one(sc, PacketWriter.message("PqGuildApplyConfirm").u32(7)));
            assertEquals(hash("PrGuildApplyList") + "00000000" + "00000000", one(sc, PacketWriter.message("PqGuildApplyList")));
            assertEquals(hash("PrGuildLevelUp") + "01000000" + zero16, one(sc, PacketWriter.message("PqGuildLevelUp")));
            assertEquals(hash("PrPartyWantedUnregister") + "00000000", one(sc, PacketWriter.message("PqPartyWantedUnregister")));
            assertEquals(hash("PrRequestFunEventList") + "00" + "00000000", one(sc, PacketWriter.message("PqRequestFunEventList")));
            assertEquals(hash("PrShowChaInfo") + "00" + wstr("x") + "00" + zero16, one(sc, PacketWriter.message("PqShowChaInfo").wstr("x")));
            assertEquals(hash("PrPlanetReposition") + wstr("p") + "00", one(sc, PacketWriter.message("PqPlanetReposition").wstr("p")));
            String q = "0102030405060708090a0b0c0d0e0f10";
            assertEquals(hash("PrQueryDungeonRanking") + q + "00000000", one(sc, PacketWriter.message("PqQueryDungeonRanking").bytes(GameScenario.unhex(q))));
            assertEquals(hash("PrQueryDungeonRanking") + "01020304" + "00".repeat(12) + "00000000",
                    one(sc, PacketWriter.message("PqQueryDungeonRanking").u32(0x04030201L)), "a short query is padded to 16 B");
            assertEquals(hash("PrActivateLatentAbility") + GameScenario.u32(636) + zero16, one(sc, PacketWriter.message("PqActivateLatentAbility").u32(1)));
            assertEquals(hash("PrChatChannelMissingMsg") + "02" + "05000000" + "06000000" + "00000000",
                    one(sc, PacketWriter.message("PqChatChannelMissingMsg").u8(2).u32(5).u32(6)));
            for (String n : List.of("PuGuildCreate", "PuPartyLeave", "PuDuel", "PqChangeLevelByGm", "PqBingoStamp")) {
                assertTrue(sc.send(PacketWriter.message(n).u32(1)).isEmpty(), n + " is only logged");
            }
            assertFalse(sc.send(PacketWriter.message("PqCsUseCoupon")).isEmpty());
        }
    }

    private static String one(GameScenario sc, PacketWriter w) throws IOException {
        List<byte[]> got = sc.send(w);
        assertEquals(1, got.size());
        return hex(got.get(0));
    }
}
