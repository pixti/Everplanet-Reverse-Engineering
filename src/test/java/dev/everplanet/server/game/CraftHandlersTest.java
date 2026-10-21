package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.item.CraftData;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.item.RepairCost;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Enhancement / identification / gems against the T3 2nd capture (analysis/net/T3-20261008-232823): the records of
 * item 0x0C001B68 in slot 223 before and after each request, the answer bytes and the cost rule.
 */
class CraftHandlersTest {

    private static final String SHOP = "05681b000c1c0032000002";          // PrChaSelect before the enhancement
    private static final String ENHANCED = "05681b000c1c0032000102";      // PrEnhanceItem 4751463
    private static final String IDENTIFIED = "05681b000c5c00320001028100";  // PrItemIdentify 5014944
    private static final String GEM = "05681b000c5c00320001028101006f88480c";   // PrGemAttach 6684410

    private static byte[] h(String hex) {
        return HexFormat.of().parseHex(hex);
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    @Test
    void recordEditsReproduceTheT3Records() {
        assertEquals(0, ItemRecord.enhanceLevel(h(SHOP)));
        assertEquals(ENHANCED, hex(ItemRecord.withEnhanceLevel(h(SHOP), 1)));
        assertEquals(1, ItemRecord.enhanceLevel(h(ENHANCED)));
        assertNull(ItemRecord.sockets(h(ENHANCED)));
        assertEquals(IDENTIFIED, hex(ItemRecord.withSockets(h(ENHANCED), new ItemRecord.Sockets(0x81, List.of()))));
        assertEquals(1, ItemRecord.sockets(h(IDENTIFIED)).capacity());
        assertEquals(GEM, hex(ItemRecord.withSockets(h(IDENTIFIED), new ItemRecord.Sockets(0x81, List.of(0x0c48886fL)))));
        assertEquals(List.of(0x0c48886fL), ItemRecord.sockets(h(GEM)).gems());
        assertEquals(IDENTIFIED, hex(ItemRecord.withSockets(h(GEM), new ItemRecord.Sockets(0x81, List.of()))));
        assertEquals(1, ItemRecord.enhanceLevel(h(GEM)));
        // a server-created record [05][item][sub 0004][durability]: the level byte is inserted after the durability
        byte[] made = ItemRecord.create(201333608L, 1, 50);
        assertEquals("05681b000c0c00320003", hex(ItemRecord.withEnhanceLevel(made, 3)));
        assertEquals(50, ItemRecord.parse(ItemRecord.withEnhanceLevel(made, 3)).durability());
    }

    @Test
    void answersMatchT3() {
        assertEquals("5f06440bd4010000df00000000000000000000000000000004000000030000000563021a01728507df0005681b000c1c0032000102",
                hex(CraftHandlers.enhanceAnswer(CraftHandlers.ENHANCE_OK, 223,
                        List.of(InventoryEntry.remove(611, 26), InventoryEntry.money(-4275), InventoryEntry.update(223, h(ENHANCED))))));
        assertEquals("5f06440be1010000df00000000000000000000000000000000000000",
                hex(CraftHandlers.enhanceAnswer(CraftHandlers.ENHANCE_REFUSED, 223, List.of())));
        assertEquals("818407510100df00000000000000000000000000000004000000030000000172850563021a07df00" + IDENTIFIED,
                hex(CraftHandlers.identifyAnswer(223,
                        List.of(InventoryEntry.money(-4275), InventoryEntry.remove(611, 26), InventoryEntry.update(223, h(IDENTIFIED))))));
        // refused: both bytes 0 (K 0x8fbf20 shows ItemIdentify.error and ends the waiting state), the slot, an empty archive
        assertEquals("81840751" + "0000" + "df000000" + "00".repeat(16), hex(CraftHandlers.identifyRefused(223)));
        assertEquals("926466480000000000000000000000000000000004000000020000000565020107df00" + GEM,
                hex(CraftHandlers.gemAnswer("PrGemAttach", 0, List.of(InventoryEntry.remove(613, 1), InventoryEntry.update(223, h(GEM))))));
        assertEquals("40f711100000000000000000000000000000000004000000030000000563020f07c90005631b000c5c001d0000028100036502016f88480c",
                hex(CraftHandlers.gemAnswer("PrGemDetach", 0, List.of(InventoryEntry.remove(611, 15),
                        InventoryEntry.update(201, h("05631b000c5c001d0000028100")), InventoryEntry.set(613, 0x0c48886fL, 1)))));
    }

    /** identification cost = value x grade / 8 marble, max(1, marble / 160) star dust: T3 3 identifications + 2 enhance L0 costs. */
    @Test
    void costRuleFitsT3() {
        ReferenceData.require("analysis/dttb-json/ItemTable.json");
        DataRoot root = new DataRoot(ReferenceData.root());
        ItemData items = new ItemData(root);
        RepairCost rc = new RepairCost(items);
        long[][] t3 = {{201333608L, 4275, 26}, {201333603L, 575, 3}, {201033201L, 450, 2}, {201470001L, 100, 1}};
        for (long[] c : t3) {
            long value = rc.itemValue(c[0]).value();
            assertArrayEquals(new long[] {c[1], c[2]}, CraftHandlers.identifyCost(value, items.grade(c[0])), "item " + c[0] + " value " + value);
        }
    }

    @Test
    void gameConstTables() {
        ReferenceData.require("extracted/official/GameDb/@kr/GameConstDb.bml.xml");
        CraftData d = new CraftData(new DataRoot(ReferenceData.root()));
        assertEquals(1.0, d.enhance(1, 0).successProb());
        assertEquals(0.2, d.enhance(1, 9).successProb(), 1e-9);
        assertEquals(0.3, d.enhance(1, 9).destructionProb(), 1e-9);
        assertEquals(2, d.enhance(1, 9).reduceLevel());
        assertNull(d.enhance(1, 20));
        assertArrayEquals(new int[] {0, 1}, d.socketRange(2, "cap"));
        assertArrayEquals(new int[] {1, 3}, d.socketRange(3, "upper"));
        assertArrayEquals(new int[] {0, 0}, d.socketRange(2, null));
        assertEquals(0.7, d.attachProb(2), 1e-9);
        assertEquals(1.5, d.detachDustRatio(2));
    }

    /** decomposition / synthesis frames rebuilt around the T3 entries (T3 used kind 4 "add to stack" entries, Java sends kind 3). */
    @Test
    void decomposeAndSynthFrames() {
        assertEquals("02cbab23e2010000000000000000000000000000040000000200000005d5000104630202",
                hex(CraftHandlers.decomposeAnswer(List.of(h("05d50001"), h("04630202")))));
        assertEquals("c1f6e244000000003889480c0000000000000000000000000400000005000000016f250563020205660201036602013889480c05680201",
                hex(CraftHandlers.synthAnswer(206080312L, List.of(h("016f25"), h("05630202"), h("05660201"), h("036602013889480c"), h("05680201")))));
    }

    @Test
    void gemTables() {
        ReferenceData.require("analysis/dttb-json/ItemTable.json");
        CraftData d = new CraftData(new DataRoot(ReferenceData.root()));
        assertEquals(1, d.gemGrade(206080111L));
        assertEquals(3, d.gemGrade(206080221L));
        assertNull(d.gemGrade(201333608L));
        assertEquals(true, d.gemsOf(1, 2).contains(206080112L));
        assertEquals(2, CraftData.gemFamily(206080221L));
        assertEquals(1.0, d.synthOutcomes(2, 2).stream().mapToDouble(o -> o[1]).sum(), 1e-6);
        assertEquals(0.46, d.synthOutcomes(13, 5).stream().filter(o -> o[0] == 1).findFirst().orElseThrow()[1], 1e-9);
        assertEquals(new CraftData.SynthCost(1200, 3), d.synthCost(3));
        assertEquals(0.1, d.decomposeCritical(), 1e-9);
    }
}
