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

    /** pets and decoys (T3 2030125 황제 독수리, 2040004 허수아비): appear, follow, server-run hits. */
    @Test
    void minionAndDecoy() {
        assertEquals("5e6661500b000020c1c62d000100000000000000070000000000000000000602000000000b00002001012f579952010200000001000000c20b100000"
                        + "0000000000000000010000000000000000000002000000a90b1000000000000000000000010000000000000000000000000000a20011010300000000"
                        + "0000000000000042000000a2001101a20011019a7697610101",
                hex(GameMessages.minionAppear(0x2000000bL, 3000001, 7, List.of(1051586L, 1051561L), 0xa2, 0x111, 0x42, 0x6197769aL)));
        assertEquals("6daed1380100002003000000000000000000060000000000010000200106044c02fe014b01",
                hex(GameMessages.decoyAppear(0x20000001L, 4, 76, 0x1fe, 0x14b)));
        assertEquals("fcb0b77a020000200000000092022e024200000092022e02000000009c022502000000410ad79341",
                hex(GameMessages.moveApproachT3(0x20000002L, 0x292, 0x22e, 0x42, 0x29c, 0x225, 8.0, Float.intBitsToFloat(0x4193d70a))));
        assertEquals("5a72f02802000000000000000000020060000000d5010040922b01000000006300000001200125010100000000000a000020ffde791f0001ff",
                hex(StatArchive.hitT3(0x400001d5L, 9586, 1, false, 0x2000000aL, 0x1f79de, 1)));
        assertEquals("5a72f02802000000000000000000020060000000d4010040826e01000000006300000001000125040000000000000a000020ffde791f0001ff",
                hex(StatArchive.hitT3(0x400001d4L, 11714, 0, true, 0x2000000aL, 0x1f79de, 1)));
        assertEquals("5a72f0280200000000000000000002006000000001000020480200000000630000000123012501040000000000970000" + "40ffde721f0001ff",
                hex(StatArchive.hitT3(0x20000001L, 72, 4, false, 0x40000097L, 0x1f72de, 1)));
    }

    @Test
    void buffSkillAnswer() {
        assertEquals("5a72f0280000000000000000000002020000000042000000010000001a000000d96d0f0000000000000000000001b2d7c961000000000000",
                hex(StatArchive.buff(0x42, 0x1a, 0x0f6dd9, true, 0x61c9d7b2L)));
        assertEquals("9c8aee260000000000000000000002000000000042000000da3320000100000004ec51264366e69842cdccccbf00",
                hex(GameMessages.skillCast(0x42, 0x2033daL | 1L << 32, 4, new double[] {f32("ec512643"), f32("66e69842"), f32("cdccccbf")})));
    }

    @Test
    void monorailScene() {
        assertEquals("531c075c420000000026000000500072006f0070002f0043006f006d006d006f006e002f005400720061006e00730070006f00720074002f0052"
                        + "0068006f0064006f006e005f004300610072007200690065007200300031000b0000004500610073007400650072006e004d006f006e006f00000000803f",
                hex(GameMessages.sceneRide(66, "Prop/Common/Transport/Rhodon_Carrier01", "EasternMono", 0, 1.0f)));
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
