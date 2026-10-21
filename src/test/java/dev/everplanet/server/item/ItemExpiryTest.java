package dev.everplanet.server.item;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** dated items (WORK.md 4.92): the client date type, record flag 0x10, expireDateDelta, stacking and expiry. */
class ItemExpiryTest {

    /** T3 PdStatArchive 6429760: 의적 임대 보조단검 [55][item][sub 001c][dur 5a][00][00][date e4b4 264b][0x40: 1]. */
    private static final String RENTAL = "557e1b020c1c005a000000e4b4264b01000000";

    private static byte[] h(String x) {
        return HexFormat.of().parseHex(x);
    }

    @Test
    void clientDateType() {
        // K 0xae83d0: days since 1900-01-01, (h * 60 + m) * 15 + s / 4
        LocalDateTime t = LocalDateTime.of(2026, 10, 15, 21, 22, 32);
        assertEquals(0x4b26b4e4, ItemRecord.packDate(t));
        assertEquals(t, ItemRecord.unpackDate(0x4b26b4e4));
        assertEquals(0, ItemRecord.packDate(LocalDateTime.of(1900, 1, 1, 0, 0)));
        assertEquals(365, ItemRecord.packDate(LocalDateTime.of(1901, 1, 1, 0, 0)), "1900 is not a leap year (K year table 0xcfd910)");
    }

    @Test
    void recordField() {
        assertEquals(0x4b26b4e4, ItemRecord.expiry(h(RENTAL)));
        assertEquals(RENTAL, HexFormat.of().formatHex(ItemRecord.withExpiry(h(RENTAL), 0x4b26b4e4)), "replaced in place");
        assertEquals("457e1b020c1c005a00000001000000", HexFormat.of().formatHex(ItemRecord.withExpiry(h(RENTAL), null)), "removed");
        assertNull(ItemRecord.expiry(h("457e1b020c1c005a00000001000000")));
        // plain stack: [03][item][vint 10] -> [13][item][vint 10][date]
        byte[] plain = ItemRecord.create(253240001L, 10, 0);
        assertEquals(HexFormat.of().formatHex(plain).replaceFirst("^03", "13") + "e4b4264b",
                HexFormat.of().formatHex(ItemRecord.withExpiry(plain, 0x4b26b4e4)));
        // equipment created by the server: [05][item][sub 0004][dur] + date
        byte[] eq = ItemRecord.create(201414709L, 1, 90);
        assertEquals(0x4b26b4e4, ItemRecord.expiry(ItemRecord.withExpiry(eq, 0x4b26b4e4)));
    }

    @Test
    void deltas() {
        LocalDateTime now = LocalDateTime.of(2026, 10, 21, 10, 0, 0);          // a Wednesday
        assertEquals(LocalDateTime.of(2026, 11, 18, 10, 0), ItemExpiry.resolve("d+28T00:00:00", now));
        assertEquals(LocalDateTime.of(2026, 10, 21, 11, 0), ItemExpiry.resolve("d+0T01:00:00", now));
        assertEquals(LocalDateTime.of(2026, 10, 24, 8, 0), ItemExpiry.resolve("d+2T22:00:00", now), "2 days 22 hours");
        assertEquals(LocalDateTime.of(2026, 10, 23, 0, 0), ItemExpiry.resolve("nw0:5:0:0:0", now), "next Friday 00:00");
        assertEquals(LocalDateTime.of(2026, 10, 28, 0, 0), ItemExpiry.resolve("nw0:3:0:0:0", now), "Wednesday 00:00 already passed: next week");
        assertNull(ItemExpiry.resolve("", now));
        assertNull(ItemExpiry.resolve("x", now));
    }

    @Test
    void stacksAndExpiry() {
        ReferenceData.require("analysis/dttb-json/ItemTable.json");
        Inventory inv = new Inventory(new ItemData(new DataRoot(ReferenceData.root())), 24);
        long scroll = 253240001L;
        int soon = ItemRecord.packDate(LocalDateTime.now().minusMinutes(1));
        int later = ItemRecord.packDate(LocalDateTime.now().plusDays(28));
        Inventory.AddResult a = inv.add(scroll, 3, null);
        Inventory.AddResult b = inv.add(scroll, 2, later);
        Inventory.AddResult c = inv.add(scroll, 1, later);
        Inventory.AddResult d = inv.add(scroll, 4, soon);
        int s0 = inv.bagFor(scroll);
        assertEquals(3, inv.countAt(s0));
        assertEquals(3, inv.countAt(s0 + 1), "same date stacks together");
        assertEquals(4, inv.countAt(s0 + 2), "another date: own slot");
        assertEquals(later, inv.expireAt(s0 + 1));
        assertTrue(HexFormat.of().formatHex(c.entries().get(0)).startsWith("03"), "kind 3 entry");
        assertEquals(later, ItemRecord.expiry(java.util.Arrays.copyOfRange(c.entries().get(0), 3, c.entries().get(0).length)),
                "the stacked entry carries the full record with the date");
        assertTrue(a.added() == 3 && b.added() == 2 && d.added() == 4);
        // the date survives a save
        Inventory re = Inventory.fromSave(new ItemData(new DataRoot(ReferenceData.root())), 24, inv.saveRecords(), 0, null);
        assertEquals(later, re.expireAt(s0 + 1));
        List<byte[]> out = new ArrayList<>();
        List<long[]> gone = re.removeExpired(LocalDateTime.now(), out);
        assertEquals(1, gone.size());
        assertEquals(s0 + 2, gone.get(0)[0]);
        assertEquals(3 + 3, re.countOf(scroll));
        assertEquals(HexFormat.of().formatHex(InventoryEntry.remove(s0 + 2, 4)), HexFormat.of().formatHex(out.get(0)));
    }
}
