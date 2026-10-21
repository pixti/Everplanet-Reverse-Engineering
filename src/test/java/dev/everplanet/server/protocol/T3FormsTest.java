package dev.everplanet.server.protocol;

import dev.everplanet.server.character.CashWallet;
import dev.everplanet.server.character.Consignments;
import dev.everplanet.server.game.CashShopHandlersAccess;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.planet.PlanetData;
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

    /** cash shop answers of the T3 2nd capture (wall 6012 .. 9199), rebuilt from their values. */
    @Test
    void cashShop() {
        assertEquals("faa2da7c01000000010000000a7e0400717d544700000000", hex(CashShopHandlersAccess.check(true)));
        assertEquals("faa2da7c00000000010000000a7e0400717d544700000000", hex(CashShopHandlersAccess.check(false)));
        assertEquals("984cfd5a0000000080c3c90100000000", hex(CashShopHandlersAccess.balance(30_000_000)));
        assertEquals("0c359c1ee8030000", hex(CashShopHandlersAccess.ep(1000)));
        assertEquals("98233c440000000000000000", hex(CashShopHandlersAccess.inventory("사냥꾼", List.of())));
        assertEquals("98233c440000000001000000e1000000a9bb0d000003000000acc0e5b0bcaf04000000000000000000000000000000000000000000000000000002000000"
                        + "d11bf60e000000000100000009000000320035003100300031003000300030003100000000000000000000e142f60e0000000001000000090000003200"
                        + "35003100300032003000300030003100000000000000000000",
                hex(CashShopHandlersAccess.inventory("사냥꾼", List.of(new CashWallet.Box(225, 900009, 1500, List.of(251010001L, 251020001L))))));
        assertEquals("98233c440000000001000000e20000006902b24a0003000000acc0e5b0bcaf0100000009000000320035003300310038003000300030003900000000"
                        + "00000000000000000000000000000000010000006938170f000000000100000009000000320035003300310038003000300030003900000000000000000000",
                hex(CashShopHandlersAccess.inventory("사냥꾼", List.of(new CashWallet.Box(226, 1253180009L, 500, List.of(253180009L))))));
        long s1 = 1L << 48 | 0xd5;
        long s2 = 1L << 48 | 0xd6;
        assertEquals("6fbd461c0000000000000000000000000000000000000000040000000200000003b2048dd11bf60e18000000d500000000000100440303b3048de142f60e"
                        + "18000000d6000000000001004403",
                hex(CashShopHandlersAccess.pickUp(List.of(InventoryEntry.setRecord(1202, CashShopHandlersAccess.record(true, 251010001, s1, false)),
                        InventoryEntry.setRecord(1203, CashShopHandlersAccess.record(true, 251020001, s2, false))))));
        assertEquals("6fbd461c0000000000000000000000000000000000000000040000000100000003b204095111170fe800000000000100",
                hex(CashShopHandlersAccess.pickUp(List.of(InventoryEntry.setRecord(1202, CashShopHandlersAccess.record(false, 253170001, 1L << 48 | 0xe8, false))))));
        assertEquals("9478742700000000b3040000d600000000000100000000000000000000000000040000000100000007b304cde142f60e18000000d6000000000001000100"
                        + "00004403",
                hex(CashShopHandlersAccess.unseal(1203, s2, InventoryEntry.update(1203, CashShopHandlersAccess.record(true, 251020001, s2, true)))));
        assertEquals("a9e2717000000000000000000000000000000000040000000100000005b3042064000000", hex(CashShopHandlersAccess.swap(1203, 100)));
        assertEquals("8665a35201000000a9bb0d0001000000000000000000", hex(CashShopHandlersAccess.echo("PrCsPurchaseItem",
                HexFormat.of().parseHex("05b9db0101000000a9bb0d00010000000000"), 0)));
        assertEquals("2856745901000000a8bb0d0001000000000000000000000000000000000000000000040000000100000003b40449115e050fd70000000000010001000000f4010000",
                hex(CashShopHandlersAccess.epPurchase(HexFormat.of().parseHex("a7cabc2501000000a8bb0d00010000000000"),
                        InventoryEntry.setRecord(1204, CashShopHandlersAccess.record(false, 252010001, 1L << 48 | 0xd7, true)), 500)));
    }

    /** guild search (T3 empty list), dungeon ranking (T3 empty), card book deck slot (T1). */
    @Test
    void socialAnswers() {
        assertEquals("b95fe32101000000000000000000000000", hex(CashShopHandlersAccess.guildSearch(1)));
        assertEquals("5b2cc07e000029fdc02b05060000000000000000000000000001000000",
                hex(CashShopHandlersAccess.dungeonRanking(HexFormat.of().parseHex("5a93f439000029fdc02b050600000000"))));
        assertEquals("e2a4461d000000000000000000000000000000000800000001000000050101", hex(CashShopHandlersAccess.cardDeckSlot(1)));
    }

    /** consignment answers of the T3 2nd capture (wall 4493 .. 5403). */
    @Test
    void consignment() {
        var s1 = new Consignments.Sale(0x0100000000000001L, HexFormat.of().parseHex("03e3d6190c0d"), 1170, 90, 0x0289b4dfL);
        String sale1 = "0100000000000001" + "03000000acc0e5b0bcaf" + "03e3d6190c0d" + "92040000" + "5a000000" + "dfb48902";
        assertEquals("b23e612f04000000000100000001000000" + sale1, hex(CashShopHandlersAccess.esaleSearch(4, "사냥꾼", List.of(s1))));
        assertEquals("b23e612f07000000000000000000000000", hex(CashShopHandlersAccess.esaleSearch(7, "사냥꾼", List.of())));
        assertEquals("ad23ad5b00000000" + sale1 + "000000000000000000000000040000000100000005970120",
                hex(CashShopHandlersAccess.esaleRegister("사냥꾼", s1, List.of(InventoryEntry.remove(407, -1)))));
        var s2 = new Consignments.Sale(0x0100000000000002L, HexFormat.of().parseHex("05831dfc0b1d014b7b89001e00000007031b051b011b"), 200, 200, 0x02aeb4dfL);
        var s3 = new Consignments.Sale(0x0100000000000003L, HexFormat.of().parseHex("0519c3ff0b04001e00"), 120, 120, 0x02b3b4dfL);
        assertEquals("426e723602000000020000000000000103000000acc0e5b0bcaf05831dfc0b1d014b7b89001e00000007031b051b011bc8000000c8000000dfb4ae02"
                        + "030000000000000103000000acc0e5b0bcaf0519c3ff0b04001e007800000078000000dfb4b302",
                hex(CashShopHandlersAccess.esaleMySales("사냥꾼", List.of(s2, s3))));
        assertEquals("2ae5be7ffb010000020000000000000100000000000000000000000000000000", hex(CashShopHandlersAccess.esaleRefused(0x0100000000000002L)));
        assertEquals(6, CashShopHandlersAccess.esaleCancelFee(1170));
    }

    /** PdUiMessage of the T3 2nd capture (5449.2): [u32 12][wstr '사냥꾼'][wstr '']. */
    @Test
    void uiMessage() {
        assertEquals("1f9ec7130c00000003000000acc0e5b0bcaf00000000", hex(GameMessages.uiMessage(12, "사냥꾼", "")));
    }

    /** my planet commands of the T3 2nd capture (flag 471.8 .., furniture 2292.5 / 2298.9). */
    @Test
    void planetCommands() {
        assertEquals("2d37cf5b01000000010000001000000003", hex(PlanetData.planetOp(1, 16).u8(3).toBytes()));
        assertEquals("2d37cf5b01000000010000000008000001009a787d010000000000000000000000000000000062003f0000000b01",
                hex(PlanetData.furnitureOp(1, 1, 25000090, 0x62, 0x3f, 0x010b)));
        assertEquals("2d37cf5b010000000100000000080000020044787d010000000000000000000000000000000069004a0000000100",
                hex(PlanetData.furnitureOp(1, 2, 25000004, 0x69, 0x4a, 0x0001)));
        // field (경작): planted 8967.6, watered 9020.7, harvested 10816.9
        assertEquals("2d37cf5b01000000010000000080000003030000051b0226d19800deb4e706000000000000000000000000ee0200000000",
                hex(PlanetData.fieldOp(1, 10015014, 0x06e7b4deL, 0, 750)));
        assertEquals("2d37cf5b01000000010000000080000003030000051b0226d19800deb4e706deb4f5060000000000000000ee0200000000",
                hex(PlanetData.fieldOp(1, 10015014, 0x06e7b4deL, 0x06f5b4deL, 750)));
        assertEquals("2d37cf5b01000000010000000080000003030000051b0200000000deb4b608000000000000000000000000ee0200000000",
                hex(PlanetData.fieldOp(1, 0, 0x08b6b4deL, 0, 750)));
        assertEquals("1d43413700000000000000000000000000000000040000000100000005ed0301",
                hex(StatArchive.inventoryBlock(PacketWriter.message("PrPlanetFurniAdd").u32(0), List.of(InventoryEntry.remove(1005, 1)), null).toBytes()));
        assertEquals("0dbdba7e1b01000000000000040000004cd1a4c2b8d23100", hex(PacketWriter.message("PrPlanetMemberAdd").u32(283).u32(0).wstr("테스트1").toBytes()));
        assertEquals("e4660a6a3101000000000000000000000000000000000000", hex(PacketWriter.message("PrPlanetAreaCommand").u32(305).zeros(16).toBytes()));
    }

    /** PrLogin content block: T3's Korean lists (hiddenNpc 8, hiddenQuest 12, hiddenAchv 152) from ContentDb kr. */
    @Test
    void loginContentKorean() {
        var root = new dev.everplanet.server.data.DataRoot(dev.everplanet.server.ReferenceData.root());
        org.junit.jupiter.api.Assumptions.assumeTrue(root.exists(dev.everplanet.server.data.DataRoot.GAMEDB_K + "ContentDb.bml.xml"));
        LoginContent.Lists kr = LoginContent.korean(root);
        assertEquals(List.of(4081059L, 4009999L, 4081071L, 4080035L, 4081092L, 4081110L, 4081111L, 4081184L), kr.npcs());
        assertEquals(12, kr.quests().size());
        assertEquals(152, kr.achievements().size());
        assertEquals(9, kr.dungeonMaps().size());
        assertEquals(0x400000L | 65 << 10, kr.dungeonMaps().get(0));
        // a T1-shaped login with empty lists: the lists land in their places, the trailing bytes stay
        PacketWriter t1 = PacketWriter.message("PrLogin").u32(0).u32(0).u16(0).u32(0).u32(0).wstr("a").u8(12).u16(0).u8(186).u32(0).u8(0).u32(0).u8(0).u8(0);
        t1.u32(0).u32(100).u32(82).u32(12).u32(0).u32(0).u32(0).u32(0).u32(0).u32(0).u32(0).u32(100).zeros(5).u8(0).zeros(3).u32(0).u32(0).u32(0).u32(0)
                .u32(0).zeros(5).u8(0).zeros(5).u32(7);
        byte[] out = LoginContent.withLists(t1.toBytes(), kr);
        PacketReader r = new PacketReader(out, out.length - 4);
        assertEquals(7, r.u32());
        assertEquals(t1.toBytes().length + 4 * (9 + 8 + 12 + 152), out.length);
    }

    /** pets and decoys (T3 2030125 황제 독수리, 2040004 허수아비): appear, follow, server-run hits. */
    @Test
    void minionAndDecoy() {
        assertEquals("5e6661500b000020c1c62d000100000000000000070000000000000000000602000000000b00002001012f579952010200000001000000c20b100000"
                        + "0000000000000000010000000000000000000002000000a90b1000000000000000000000010000000000000000000000000000a20011010300000000"
                        + "0000000000000042000000a2001101a20011019a7697610101",
                hex(GameMessages.minionAppear(0x2000000bL, 3000001, 47, 4919, 50, List.of(1051586L, 1051561L), 0xa2, 0x111, 0x42, 0x6197769aL)));
        // guardian orb (T1 reader 0x6fa280, no capture): owner triple + unit block with the level only
        assertEquals(hex(PacketWriter.message("PcGuardianAppear").toBytes()) + "05000020c1f35e01420000000101000180000100000000000000000006000000000005000020010" + "11e",
                hex(GameMessages.guardianAppear(0x20000005L, 23000001, 0x42, 0x100, 0x80, 30)));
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
