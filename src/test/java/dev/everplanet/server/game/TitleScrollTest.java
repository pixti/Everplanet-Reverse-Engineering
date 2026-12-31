package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.character.ChaSelectSerializerAccess;
import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.has;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static dev.everplanet.server.game.GameScenario.u32;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WORK.md 4.107 / 4.109: 칭호 부여 주문서 (ItemClass 103: b63 = title, b64 = f32 days, -1 = permanent), sent by K as
 * PuInvenUseFuncItem [slot][item] (K live 3/3), PdTitleAcquired (K reader 0x617540) / PdTitleExpired (0x61bea0), the
 * login title list (PrChaSelect raw_tail +41, LIKELY).
 */
class TitleScrollTest {

    private static final long GUILD_GLORY = 203150001L;     // title 19000011, b64 -1.0 (permanent)
    private static final long KEYBOARD = 203150003L;        // title 19000014, b64 14.0 days
    private static final long PIONEER = 203150004L;         // title 19000013, no b64
    private static final long OUTLAW = 203150008L;          // title 19000021, b64 30.0 days

    @TempDir
    Path saves;

    @Test
    @DisplayName("[K 0x617540 / T1 2/2, K 0x61bea0] PdTitleAcquired [01][u32][ffff 0000 | u32 date], PdTitleExpired [n][u32..]")
    void builders() {
        assertEquals(hash("PdTitleAcquired") + "01" + u32(19000011) + "ffff" + "0000", hex(GameMessages.titleAcquired(19000011, null)));
        assertEquals(hex(GameMessages.titleAcquired(19000011)), hex(GameMessages.titleAcquired(19000011, null)), "the T1 quest form");
        assertEquals(hash("PdTitleAcquired") + "01" + u32(19000014) + "78563412", hex(GameMessages.titleAcquired(19000014, 0x12345678)));
        assertEquals(hash("PdTitleExpired") + "02000000" + u32(19000014) + u32(19000021), hex(GameMessages.titleExpired(List.of(19000014L, 19000021L))));
        assertEquals(hash("PdTitleExpired") + "00000000", hex(GameMessages.titleExpired(List.of())));
    }

    @Test
    @DisplayName("[K 0x637690 raw_tail +41 list, LIKELY] login title list [n][(01, title, end | 0000ffff) x n]; a filled +41 stays")
    void loginTitleList() {
        byte[] tail = new byte[60];
        for (int i = 0; i < tail.length; i++) {
            tail[i] = (byte) (i < 41 || i >= 45 ? i + 1 : 0);
        }
        CharacterSave save = new CharacterSave();
        save.titles = List.of(19000011L, 19000014L);
        Map<String, Integer> ends = new TreeMap<>();
        ends.put("19000014", 0x12345678);
        save.titleExpire = ends;
        byte[] out = ChaSelectSerializerAccess.titleList(tail, save);
        String want = hex(java.util.Arrays.copyOfRange(tail, 0, 41)) + "02000000"
                + "01" + u32(19000011) + "ffff0000" + "01" + u32(19000014) + "78563412" + hex(java.util.Arrays.copyOfRange(tail, 45, 60));
        assertEquals(want, hex(out));
        tail[41] = 1;                                    // the template already has a list there: left alone
        assertArrayEquals(tail, ChaSelectSerializerAccess.titleList(tail, save));
        save.titles = List.of();
        tail[41] = 0;
        assertArrayEquals(tail, ChaSelectSerializerAccess.titleList(tail, save));
    }

    private static List<byte[]> func(GameScenario sc, int slot, long item) throws IOException {
        return sc.send(PacketWriter.message("PuInvenUseFuncItem").u32(slot).u32(item));
    }

    private static PlayerCharacter pc(GameScenario sc) {
        return sc.server.context().character().get();
    }

    /** the u32 date of a PdTitleAcquired with flags 1: [hash][u8 1][u32 title][u32 date]. */
    private static int dateOf(byte[] acquired) {
        return (int) new PacketReader(acquired, 9).u32();
    }

    private static void assertAbout(LocalDateTime want, int packed) {
        long diff = Math.abs(Duration.between(want, ItemRecord.unpackDate(packed)).getSeconds());
        assertTrue(diff <= 60, "end date " + ItemRecord.unpackDate(packed) + " vs " + want);
    }

    @Test
    @DisplayName("[K live 4.109 path; REGRESSION-LOCK handling] title scrolls: permanent, timed (overwrite), refused, old PqInvenUse path, expiry")
    void titleScrolls() throws IOException {
        try (GameScenario sc = GameScenario.entered(TestServers.config(saves))) {
            for (long t : List.of(19000011L, 19000013L, 19000014L, 19000021L)) {
                assertFalse(pc(sc).ownsTitle(t), "the template character has no title " + t);
            }
            // T2 permanent: PdStatArchive (scroll -1, no Pr answer) + PdTitleAcquired [01][19000011][ffff 0000]
            int glory = sc.give(GUILD_GLORY);
            List<byte[]> got = func(sc, glory, GUILD_GLORY);
            assertEquals(2, got.size());
            assertTrue(has(got, "PdStatArchive"));
            assertFalse(has(got, "PrInvenUse"));
            assertEquals(hex(GameMessages.titleAcquired(19000011, null)), hex(answer(got, "PdTitleAcquired")));
            assertTrue(pc(sc).ownsTitle(19000011));
            assertNull(pc(sc).titleExpire(19000011));
            // T3 the same permanent title again: nothing, the scroll stays
            glory = sc.give(GUILD_GLORY);
            assertTrue(func(sc, glory, GUILD_GLORY).isEmpty());
            assertEquals(1, pc(sc).inventory().countOf(GUILD_GLORY));
            // T6 slot / item mismatch: not a title scroll use
            got = func(sc, glory, KEYBOARD);
            assertFalse(has(got, "PdTitleAcquired"));
            assertEquals(1, pc(sc).inventory().countOf(GUILD_GLORY));

            // T4 [K b64 = f32 days 14.0] timed: the end = now + 14 days; using it again sets now + 14 days again (no extension)
            byte[] a = answer(func(sc, sc.give(KEYBOARD), KEYBOARD), "PdTitleAcquired");
            assertTrue(hex(a).startsWith(hash("PdTitleAcquired") + "01" + u32(19000014)));
            assertAbout(LocalDateTime.now().plusDays(14), dateOf(a));
            assertEquals(Integer.valueOf(dateOf(a)), pc(sc).titleExpire(19000014));
            a = answer(func(sc, sc.give(KEYBOARD), KEYBOARD), "PdTitleAcquired");
            assertAbout(LocalDateTime.now().plusDays(14), dateOf(a));
            assertEquals(0, pc(sc).inventory().countOf(KEYBOARD));

            // T5 no b64: permanent
            a = answer(func(sc, sc.give(PIONEER), PIONEER), "PdTitleAcquired");
            assertEquals(hex(GameMessages.titleAcquired(19000013, null)), hex(a));

            // T7 the old PqInvenUse path: PrInvenUse success [01][slot][01][archive] + PdTitleAcquired (30 days) ...
            int outlaw = sc.give(OUTLAW);
            got = sc.send(PacketWriter.message("PqInvenUse").u32(outlaw));
            byte[] use = answer(got, "PrInvenUse");
            assertTrue(hex(use).startsWith(hash("PrInvenUse") + "01" + u32(outlaw) + "01"));
            assertAbout(LocalDateTime.now().plusDays(30), dateOf(answer(got, "PdTitleAcquired")));
            // ... and its refusal for an owned permanent title: [00][slot][01][16 B 0] (T3 form)
            got = sc.send(PacketWriter.message("PqInvenUse").u32(glory));
            assertEquals(1, got.size());
            assertEquals(hash("PrInvenUse") + "00" + u32(glory) + "01" + "00".repeat(16), hex(answer(got, "PrInvenUse")));

            // T8 PuTryExpireTitle: nothing past its end -> no answer; an end in the past -> PdTitleExpired [1][title], title gone
            assertTrue(sc.send(PacketWriter.message("PuTryExpireTitle")).isEmpty());
            pc(sc).acquireTitle(19000014, ItemRecord.packDate(LocalDateTime.now().minusDays(1)));
            got = sc.send(PacketWriter.message("PuTryExpireTitle"));
            assertEquals(hash("PdTitleExpired") + "01000000" + u32(19000014), hex(answer(got, "PdTitleExpired")));
            assertFalse(pc(sc).ownsTitle(19000014));
            assertTrue(pc(sc).ownsTitle(19000021), "a title whose end is ahead stays");
            assertTrue(sc.send(PacketWriter.message("PuTryExpireTitle")).isEmpty());
        }
    }
}
