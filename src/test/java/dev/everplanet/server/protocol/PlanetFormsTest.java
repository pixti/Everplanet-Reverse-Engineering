package dev.everplanet.server.protocol;

import dev.everplanet.server.planet.PlanetData;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** my planet forms checked against the K client readers (WORK.md 4.80 / 4.81). */
class PlanetFormsTest {

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    @Test
    void planetOpCarriesTheOwner() {
        // K 0x7a8370: the elements apply only when the first u32 is the planet zone's owner
        assertEquals("2d37cf5b" + "83030000" + "01000000" + "04000000" + "07", hex(PlanetData.levelOp(899, 7)));
        assertEquals("2d37cf5b" + "83030000" + "01000000" + "00800000" + "020200010102" + "0103", hex(PlanetData.hillOp(899, 3, new int[] {1, 1})));
    }

    @Test
    void entryBlockAreas() {
        String plain = hex(PlanetData.enterMoveZone(899, "a", "b", 899, 1, 0, 5, null, new int[] {3, 4}, new int[] {1, 1}, List.of()));
        assertTrue(plain.contains("02000000" + "010100030400" + "020200010100"), "house + hill, T1 places");
        String moved = hex(PlanetData.enterMoveZone(899, "a", "b", 899, 1, 0, 7, 2L, new int[] {3, 4}, new int[] {7, 4},
                List.of(new int[] {3, 3, 5, 6})));
        assertTrue(moved.contains("03000000" + "010100030400" + "02020007040201" + "02" + "030300050600"),
                "3 areas: house, hill with the BGM payload [1][2], the added field");
        assertEquals(plain.length() + 2 * 8, moved.length(), "+2 B BGM payload, +6 B area record (the block length field grows with it)");
    }
}
