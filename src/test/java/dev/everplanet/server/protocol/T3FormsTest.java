package dev.everplanet.server.protocol;

import dev.everplanet.server.item.InventoryEntry;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Answers adopted from the T3 2nd capture (analysis/net/T3-20261008-232823/events.jsonl), rebuilt from their field
 * values and compared with the captured bytes. Player id 66 / name "사냥꾼" are the T3 capture's character.
 */
class T3FormsTest {

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    private static double f32(String le) {
        return Float.intBitsToFloat(Integer.reverseBytes(Integer.parseUnsignedInt(le, 16)));
    }

    @Test
    void createItemAnswers() {
        assertEquals("e0958b2700000000000000000000000004000000010000000396010332251a0c5812",
                hex(StatArchive.changeLevelInventory(List.of(InventoryEntry.set(406, 203040050, 600)))));
        assertEquals("9c8aee2600000000000000000000020000000000420000001efa1e000100000001cdccc9423d8ae7427b141ec000",
                hex(GameMessages.skillCast(66, 2030110L | 1L << 32, 1, new double[] {f32("cdccc942"), f32("3d8ae742"), f32("7b141ec0")})));
    }

    @Test
    void questCancelAndDungeonReset() {
        assertEquals("ba549f12150000000100000000000000000000000000000000", hex(GameMessages.questCancel(21, List.of())));
        assertEquals("ba549f12230000000100000000000000000000000000000000", hex(GameMessages.questCancel(35, List.of())));
        assertEquals("eb84a2390200010000000000", hex(GameMessages.resetIndun(65538)));
    }

    @Test
    void inventorySortPairs() {
        int[][] t3 = {{403, 402}, {402, 403}, {409, 404}, {412, 406}, {404, 407}, {407, 408}, {406, 409}, {408, 410}, {410, 411}, {411, 412}};
        assertEquals("d6e9014000000000000000000000000000000000000000000a0000009301000092010000920100009301000099010000940100009c01000096010000"
                        + "940100009701000097010000980100009601000099010000980100009a0100009a0100009b0100009b0100009c0100000100000001000000",
                hex(GameMessages.invenSortMoves(List.of(t3), 1)));
        assertEquals("d6e901400000000000000000000000000000000000000000000000000100000001000000", hex(GameMessages.invenSortMoves(List.of(), 1)));
    }

    @Test
    void chatChannelsEchoTheChannel() {
        String name = "사냥꾼";
        assertEquals("83f9454e420000000000000003000000acc0e5b0bcaf0300000003000000413134314731",
                hex(GameMessages.chaSay(66, name, 3, "ㅁㄴㅇ")));
        assertEquals("83f9454e420000000000000003000000acc0e5b0bcaf010000000300000044d5dcb4d0c5",
                hex(GameMessages.chaSay(66, name, 1, "필드에")));
        assertEquals("83f9454e420000000000000003000000acc0e5b0bcaf0500000009000000640067006600680066006700640068006700",
                hex(GameMessages.chaSay(66, name, 5, "dgfhfgdhg")));
    }
}
