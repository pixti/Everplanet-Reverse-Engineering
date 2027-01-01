package dev.everplanet.server.world;

import dev.everplanet.server.character.CharacterSave;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** K client move grid checks and the open-map bits of PrChaSelect (WORK.md 4.109). */
class MoveGridsTest {

    @Test
    void straightPathNeedsFreeCells() {
        // 4 x 3 world cells, one wall cell at (2, 1); packet units = world x 4
        byte[] g = new byte[12];
        g[1 * 4 + 2] = (byte) 255;
        var grids = new MoveGrids.Grids(4, 3, new byte[][] {g});
        assertTrue(grids.free(0, 1, 1));
        assertFalse(grids.free(0, 9, 5), "cell (2, 1)");
        assertFalse(grids.free(0, -1, 0), "outside = blocked");
        assertTrue(grids.straightFree(0, 2, 2, 14, 2), "row 0");
        assertFalse(grids.straightFree(0, 2, 6, 14, 6), "row 1 crosses the wall");
        assertFalse(grids.straightFree(0, 9, 5, 9, 1), "starts in the wall");
        assertArrayEquals(new int[] {14, 6}, grids.endTowards(0, 2, 6, 14, 6), "a free end stays, also behind a wall");
        assertArrayEquals(new int[] {7, 6}, grids.endTowards(0, 2, 6, 9, 6), "the last free point before the wall");
        assertArrayEquals(new int[] {15, 2}, grids.endTowards(0, 2, 2, 40, 2), "the edge of the map");
        assertNull(grids.endTowards(0, 9, 5, 10, 6), "nothing free on the line");
    }

    @Test
    void openMapBitsGoIntoTheTail() {
        CharacterSave s = new CharacterSave();
        byte[] bits = new byte[32];
        bits[0] = 0x20;                      // flag 5
        bits[12] = 0x02;                     // flag 97
        s.openMapFlags = java.util.HexFormat.of().formatHex(bits);
        byte[] tail = new byte[40];
        tail[0] = 0x01;                      // template bit kept
        tail[35] = 7;
        dev.everplanet.server.character.ChaSelectSerializerAccess.openMaps(tail, s);
        assertEquals(0x21, tail[0]);
        assertEquals(0x02, tail[12]);
        assertEquals(7, tail[35]);
        CharacterSave none = new CharacterSave();
        byte[] t2 = new byte[40];
        dev.everplanet.server.character.ChaSelectSerializerAccess.openMaps(t2, none);
        assertArrayEquals(new byte[40], t2);
    }
}
