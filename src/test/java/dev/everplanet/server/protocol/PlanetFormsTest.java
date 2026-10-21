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

    @Test
    void gradeAndFurnitureOps() {
        // info b4 b5 b6 = level, grade, flag at the start of the settings
        String g2 = hex(PlanetData.enterMoveZone(899, "a", "b", 899, 1, 16, 40, 2, null, new int[] {3, 4}, new int[] {1, 1}, List.of()));
        String g1 = hex(PlanetData.enterMoveZone(899, "a", "b", 899, 1, 16, 40, null));
        assertEquals(g1.replace("280110", "280210"), g2);
        assertEquals("2d37cf5b" + "83030000" + "01000000" + "08000000" + "02", hex(PlanetData.gradeOp(899, 2)));
        // the K merge 0x4ed400 masks with the 30 B record
        assertEquals(hex(PlanetData.furnitureOp(899, 3, 207000054, 7, 8, 0x0103)).replaceFirst("00080000", "00200000"),
                hex(PlanetData.furnitureOp(899, PlanetData.FURNI_DELETE, 3, 207000054, 7, 8, 0x0103)));
    }

    @Test
    void gradeRows() {
        var root = new dev.everplanet.server.data.DataRoot(dev.everplanet.server.ReferenceData.root());
        org.junit.jupiter.api.Assumptions.assumeTrue(root.exists(dev.everplanet.server.data.DataRoot.GAMEDB_K + "PlanetDb.bml.xml"));
        PlanetData d = new PlanetData(root);
        assertEquals(2, d.maxGrade());
        PlanetData.Grade g = d.grade(1);
        assertEquals(40, g.upLevel());
        assertEquals(400, g.upSeeds());
        assertEquals(206061001L, g.seedItem());
        assertEquals(List.of(5, 9, 3), java.util.Arrays.stream(g.bonusArea()).boxed().toList(), "lake at chunk (9, 3)");
        assertEquals(null, d.grade(0));
    }
}
