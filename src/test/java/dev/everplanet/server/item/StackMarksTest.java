package dev.everplanet.server.item;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** a stack keeps its bound / lock marks when its count changes, and plain items do not join it (WORK.md 4.119). */
class StackMarksTest {

    private static final ItemData DATA = new ItemData(new DataRoot(ReferenceData.root()));
    /** 배추 샐러드, up to 50 in a slot. */
    private static final long FOOD = 203010001;
    private static final String ID = HexFormat.of().toHexDigits(Integer.reverseBytes((int) FOOD));

    private Inventory inv;
    private int bag;

    @BeforeEach
    void empty() {
        inv = Inventory.fromSave(DATA, 24, Map.of(), 0, null);
        bag = inv.bagFor(FOOD);
        assertTrue(DATA.maxStack(FOOD) >= 11, "stackable");
        assertEquals(10, inv.add(FOOD, 10).added());
    }

    private String record(int slot) {
        byte[] r = inv.recordAt(slot);
        return r == null ? null : HexFormat.of().formatHex(r);
    }

    @Test
    @DisplayName("using part of a bound stack keeps the bound flag, also through a save; the last count drops the count field")
    void bound() {
        inv.updateFlags(bag, w -> w | ItemRecord.FLAG_BOUND);
        assertEquals("43" + ID + "0a" + "01000000", record(bag));
        inv.remove(bag, 1);
        assertEquals("43" + ID + "09" + "01000000", record(bag));
        Inventory again = Inventory.fromSave(DATA, 24, inv.saveRecords(), 0, null);
        assertEquals(9, again.countAt(bag));
        assertEquals(1, ItemRecord.flagsWord(again.recordAt(bag)));
        inv.remove(bag, 8);
        assertEquals("41" + ID + "01000000", record(bag));
        inv.remove(bag, 1);
        assertNull(inv.itemAt(bag));
    }

    @Test
    @DisplayName("a locked stack stays locked after a part is removed")
    void locked() {
        LocalDateTime now = LocalDateTime.now();
        inv.lock(bag, ItemRecord.packDate(now.plusDays(3)));
        Integer until = inv.lockAt(bag);
        inv.remove(bag, 4);
        assertEquals(6, inv.countAt(bag));
        assertTrue(inv.locked(bag, now));
        assertEquals(until, inv.lockAt(bag));
    }

    @Test
    @DisplayName("plain items go to another slot than a bound stack, and hasRoom counts the same way")
    void addNextToMarked() {
        inv.updateFlags(bag, w -> w | ItemRecord.FLAG_BOUND);
        assertEquals(2, inv.add(FOOD, 2).added());
        assertEquals(10, inv.countAt(bag));
        assertEquals(2, inv.countAt(bag + 1));
        inv.remove(bag + 1, 2);
        for (int s = bag; s < bag + inv.bagSize(bag); s++) {
            if (inv.itemAt(s) == null) {
                inv.put(s, 1, 1, null);
            }
        }
        assertFalse(inv.hasRoom(FOOD, 1));
        assertEquals(0, inv.add(FOOD, 1).added());
        inv.updateFlags(bag, w -> 0);
        assertTrue(inv.hasRoom(FOOD, 1));
        assertEquals(1, inv.add(FOOD, 1).added());
        assertEquals(11, inv.countAt(bag));
    }

    @Test
    @DisplayName("a split copies the marks to both parts; parts with marks are not put onto another stack")
    void split() {
        inv.updateFlags(bag, w -> w | ItemRecord.FLAG_BOUND);
        assertNotNull(inv.move(bag, bag + 3, 4, 50).entry());
        assertEquals("43" + ID + "06" + "01000000", record(bag));
        assertEquals("43" + ID + "04" + "01000000", record(bag + 3));
        inv.add(FOOD, 5);
        assertNull(inv.move(bag, bag + 1, 2, 50).entry(), "bound onto plain");
        assertNull(inv.move(bag + 1, bag, 2, 50).entry(), "plain onto bound");
        assertEquals(List.of(6, 5, 4), List.of(inv.countAt(bag), inv.countAt(bag + 1), inv.countAt(bag + 3)));
    }

    @Test
    @DisplayName("plain stacks behave as before: no record is kept, they merge")
    void plain() {
        inv.remove(bag, 1);
        assertNull(record(bag));
        assertNotNull(inv.move(bag, bag + 1, 4, 50).entry());
        assertNotNull(inv.move(bag + 1, bag, 2, 50).entry());
        assertEquals(7, inv.countAt(bag));
        assertNull(record(bag));
    }
}
