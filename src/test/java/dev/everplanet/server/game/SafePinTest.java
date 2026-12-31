package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.character.CharacterIdCodec;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static dev.everplanet.server.game.GameScenario.u32;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 금고 비밀번호 (WORK.md 4.105): PqSafePin* -> PrSafePin* [u32 code][u8 S-box n][3 B 0][4 B S-box u32 0] (K handlers
 * 0x7a5860 ..; 12 B like the captured PrUserPin2Check). Codes of the K table: 170 Mismatch, 171 NotReady, 172 Already.
 */
class SafePinTest {

    @TempDir
    Path saves;

    private static final byte[] A = pin(0x31);
    private static final byte[] B = pin(0x32);

    private static byte[] pin(int fill) {
        byte[] p = new byte[32];
        Arrays.fill(p, (byte) fill);
        return p;
    }

    /** the whole answer: [hash][u32 code][SBOX[n]][00 00 00][S-box u32 0 = ba 7c 70 89]. */
    private static String expect(String cls, int code, int n) {
        return hash(cls) + u32(code) + hex(CharacterIdCodec.encodeU8(n)) + "000000" + "ba7c7089";
    }

    private static PacketWriter req(String cls, byte[]... parts) {
        PacketWriter w = PacketWriter.message(cls);
        for (byte[] p : parts) {
            w.bytes(p);
        }
        return w;
    }

    private String ask(GameScenario sc, String cls, byte[]... parts) throws IOException {
        String ans = "Pr" + cls.substring(2);
        List<byte[]> got = sc.send(req(cls, parts));
        assertEquals(1, got.size(), cls + ": one answer");
        return hex(answer(got, ans));
    }

    private JsonNode saveFile() throws IOException {
        try (Stream<Path> s = Files.list(saves)) {
            Path p = s.filter(f -> f.getFileName().toString().matches("character-\\d+\\.json")).findFirst().orElseThrow();
            return new ObjectMapper().readTree(p.toFile());
        }
    }

    @Test
    @DisplayName("[K 0x7a5860 form, 0x7f0940 n=5 'Locked'] register / check / change / unregister / init codes, wrong-try count and lock")
    void safePinFlow() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.save = true;
        try (GameScenario sc = GameScenario.entered(b)) {
            // [K 0x7a5860] the 12-byte answer form; S-box u8 0 = ba, u32 0 = ba7c7089 (captured PrUserPin2Check tail)
            assertEquals(hash("PrSafePinCheck") + "00000000" + "ba" + "000000" + "ba7c7089", expect("PrSafePinCheck", 0, 0));

            // [REGRESSION-LOCK] no PIN yet: check is open (0), unregister / change are NotReady 171, init is 0
            assertEquals(expect("PrSafePinCheck", 0, 0), ask(sc, "PqSafePinCheck", A));
            assertEquals(expect("PrSafePinUnregister", SafePinHandlers.NOT_READY, 0), ask(sc, "PqSafePinUnregister", A));
            assertEquals(expect("PrSafePinChange", SafePinHandlers.NOT_READY, 0), ask(sc, "PqSafePinChange", A, B));
            assertEquals(expect("PrSafePinInit", 0, 0), ask(sc, "PqSafePinInit"));

            // [REGRESSION-LOCK] a 31-byte register is NotReady 171
            assertEquals(expect("PrSafePinRegister", SafePinHandlers.NOT_READY, 0), ask(sc, "PqSafePinRegister", Arrays.copyOf(A, 31)));
            // [REGRESSION-LOCK] register stores hex of the 32 bytes in the save; [K code 172] a second register = Already
            assertEquals(expect("PrSafePinRegister", 0, 0), ask(sc, "PqSafePinRegister", A));
            assertEquals(hex(A), saveFile().path("safe_pin").asText());
            assertEquals(expect("PrSafePinRegister", SafePinHandlers.ALREADY, 0), ask(sc, "PqSafePinRegister", B));

            // [K code 170, n = wrong tries] wrong -> 170 n 1 (SBOX[1] = 7c); a right one resets the count
            assertEquals(hash("PrSafePinCheck") + "aa000000" + "7c" + "000000ba7c7089", ask(sc, "PqSafePinCheck", B));
            assertEquals(expect("PrSafePinCheck", 0, 0), ask(sc, "PqSafePinCheck", A));
            assertEquals(expect("PrSafePinCheck", SafePinHandlers.MISMATCH, 1), ask(sc, "PqSafePinCheck", B), "count restarts after a right PIN");
            assertEquals(expect("PrSafePinCheck", 0, 0), ask(sc, "PqSafePinCheck", A));

            // [REGRESSION-LOCK] change [old][new]: right old -> 0 and the new PIN holds; wrong old -> 170; short -> 171
            assertEquals(expect("PrSafePinChange", 0, 0), ask(sc, "PqSafePinChange", A, B));
            assertEquals(hex(B), saveFile().path("safe_pin").asText());
            assertEquals(expect("PrSafePinCheck", 0, 0), ask(sc, "PqSafePinCheck", B));
            assertEquals(expect("PrSafePinChange", SafePinHandlers.MISMATCH, 1), ask(sc, "PqSafePinChange", A, A));
            assertEquals(expect("PrSafePinChange", SafePinHandlers.NOT_READY, 0), ask(sc, "PqSafePinChange", B, Arrays.copyOf(A, 31)));
            assertEquals(expect("PrSafePinCheck", 0, 0), ask(sc, "PqSafePinCheck", B));

            // [REGRESSION-LOCK] unregister with the right PIN -> 0, the vault is open again (check 0 with any value)
            assertEquals(expect("PrSafePinUnregister", SafePinHandlers.MISMATCH, 1), ask(sc, "PqSafePinUnregister", A));
            assertEquals(expect("PrSafePinUnregister", 0, 0), ask(sc, "PqSafePinUnregister", B));
            assertFalse(saveFile().hasNonNull("safe_pin"));
            assertEquals(expect("PrSafePinCheck", 0, 0), ask(sc, "PqSafePinCheck", B));

            // [K 0x7f0940: 170 with n = 5 = 'SafePinMismatchLocked'] five wrong tries -> n 1..5 (SBOX[5] = 16) ...
            assertEquals(expect("PrSafePinRegister", 0, 0), ask(sc, "PqSafePinRegister", A));
            for (int n = 1; n <= SafePinHandlers.LOCK_TRIES; n++) {
                assertEquals(expect("PrSafePinCheck", SafePinHandlers.MISMATCH, n), ask(sc, "PqSafePinCheck", B), "wrong try " + n);
            }
            assertEquals(hash("PrSafePinCheck") + "aa000000" + "16" + "000000ba7c7089", ask(sc, "PqSafePinCheck", B), "n stays 5");
            // ... and the lock holds: the right PIN, change and unregister are refused while locked, the count is saved
            assertEquals(expect("PrSafePinCheck", SafePinHandlers.MISMATCH, 5), ask(sc, "PqSafePinCheck", A), "locked: the right PIN does not open");
            assertEquals(expect("PrSafePinChange", SafePinHandlers.MISMATCH, 5), ask(sc, "PqSafePinChange", A, B));
            assertEquals(expect("PrSafePinUnregister", SafePinHandlers.MISMATCH, 5), ask(sc, "PqSafePinUnregister", A));
            assertEquals(5, saveFile().path("safe_pin_fails").asInt(), "the lock survives a relog");
            assertEquals(hex(A), saveFile().path("safe_pin").asText());

            // [REGRESSION-LOCK] init clears the PIN at once (WORK 4.105: the real server waits two days) and the lock with it
            assertEquals(expect("PrSafePinInit", 0, 0), ask(sc, "PqSafePinInit"));
            JsonNode after = saveFile();
            assertFalse(after.hasNonNull("safe_pin"));
            assertFalse(after.has("safe_pin_fails"));
            assertEquals(expect("PrSafePinCheck", 0, 0), ask(sc, "PqSafePinCheck", B));
            assertEquals(expect("PrSafePinRegister", 0, 0), ask(sc, "PqSafePinRegister", B));
            assertTrue(ask(sc, "PqSafePinCheck", B).startsWith(hash("PrSafePinCheck") + "00000000"));
        }
    }
}
