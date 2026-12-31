package dev.everplanet.server.item;

import dev.everplanet.server.protocol.PacketFormatException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ItemRecord at its edges (WORK.md 4.117): records without an item end after the flags byte (K 0x4a8be0), a record cut at
 * any length reads as 'absent' and every edit of it is an IllegalArgumentException, and edits touch only their own field.
 */
class ItemRecordEdgeTest {

    private static final String HEAD = "21d3fe0b" + "05";                    // item, vint count 5
    private static final String FIXED = "11223344" + "07" + "1e00" + "03" + "02";   // preset, u8, durability 30, level 3, safety 2
    private static final String BONUS = "01000000" + "aabbccdd" + "01" + "0000803f";
    private static final String SOCKETS = "82" + "01" + "00" + "99887766";
    private static final String ENCHANT = "a1a2a3a4";
    private static final String LINES = "03" + "0509" + "00" + "09" + "0407" + "01" + "02020202" + "03" + "04040404" + "08" + "0601";
    private static final String TAIL = "0102030405060708" + "10b00102" + "20b00304" + "80000000" + "4123";

    /** every field: flags ff, sub 07ff (0x100: 2 lines, 0x200: 1 line + the 10 B block, 0x400: 1 line). */
    private static final byte[] FULL = hex("ff" + HEAD + "ff07" + FIXED + BONUS + SOCKETS + ENCHANT + LINES + TAIL);
    /** no equipment object, every tail field. */
    private static final byte[] PLAIN = hex("fb" + HEAD + TAIL);

    private static final Map<String, UnaryOperator<byte[]>> EDITS = edits();

    private static Map<String, UnaryOperator<byte[]>> edits() {
        Map<String, UnaryOperator<byte[]>> m = new LinkedHashMap<>();
        m.put("level", r -> ItemRecord.withEnhanceLevel(r, 4));
        m.put("sockets", r -> ItemRecord.withSockets(r, new ItemRecord.Sockets(0x81, List.of())));
        m.put("safety", r -> ItemRecord.withSafetyCount(r, 1));
        m.put("enchantment", r -> ItemRecord.withEnchantment(r, 7));
        m.put("unidentify", ItemRecord::withoutIdentification);
        m.put("empty object", ItemRecord::withEmptyObject);
        m.put("stone", r -> ItemRecord.withMagicStone(r, 7));
        m.put("expiry", r -> ItemRecord.withExpiry(r, 7));
        m.put("no expiry", r -> ItemRecord.withExpiry(r, null));
        m.put("lock", r -> ItemRecord.withLock(r, 7));
        m.put("flags word", r -> ItemRecord.withFlagsWord(r, 1));
        return m;
    }

    private static byte[] hex(String h) {
        return HexFormat.of().parseHex(h);
    }

    private static void assertRefused(byte[] rec, String what) {
        EDITS.forEach((name, e) -> assertThrows(IllegalArgumentException.class, () -> e.apply(rec), what + ": " + name));
    }

    private static void assertAbsent(byte[] rec, String what) {
        assertFalse(ItemRecord.editable(rec), what);
        assertNull(ItemRecord.sockets(rec), what);
        assertNull(ItemRecord.magicStone(rec), what);
        assertNull(ItemRecord.expiry(rec), what);
        assertNull(ItemRecord.lockUntil(rec), what);
        assertEquals(0, ItemRecord.enhanceLevel(rec), what);
        assertEquals(0, ItemRecord.enchantment(rec), what);
        assertEquals(0, ItemRecord.flagsWord(rec), what);
        assertEquals(-1, ItemRecord.safetyCount(rec), what);
    }

    @Test
    @DisplayName("[K 0x4a8be0] without flag 1 the record is the flags byte alone, whatever follows")
    void noItem() {
        for (int flags = 0; flags < 256; flags += 2) {
            for (byte[] rec : List.of(new byte[] {(byte) flags}, Arrays.copyOf(new byte[] {(byte) flags, 5, 5, 5}, 60))) {
                String what = "flags " + flags + ", " + rec.length + " B";
                ItemRecord r = ItemRecord.parse(rec);
                assertEquals(new ItemRecord(flags, null, 1, null, null, -1, null, null, null, 1), r, what);
                assertAbsent(rec, what);
                assertRefused(rec, what);
            }
        }
    }

    @Test
    @DisplayName("a record cut at any length: readers 'absent', edits IllegalArgumentException, parse never ends past the data")
    void truncated() {
        int fixedEnd = 1 + 5 + 2 + 9;                                        // flags, item + count, sub, fixed fields
        assertEquals(FULL.length, ItemRecord.parse(FULL).end());
        assertEquals(PLAIN.length, ItemRecord.parse(PLAIN).end());
        for (byte[] whole : List.of(FULL, PLAIN)) {
            int header = whole == FULL ? fixedEnd : 6;
            for (int n = 0; n < whole.length; n++) {
                byte[] rec = Arrays.copyOf(whole, n);
                String what = (whole == FULL ? "full" : "plain") + " cut at " + n;
                assertAbsent(rec, what);
                assertRefused(rec, what);
                Executable parse = () -> ItemRecord.parse(rec);
                if (n < header) {
                    assertThrows(PacketFormatException.class, parse, what);
                } else {
                    assertNull(ItemRecord.parse(rec).end(), what);
                }
            }
        }
    }

    @Test
    @DisplayName("[K 0xa90b99 prints the byte signed] safety count 0..127")
    void safetyRange() {
        for (int ok : new int[] {0, 127}) {
            byte[] out = ItemRecord.withSafetyCount(FULL, ok);
            assertEquals(ok, ItemRecord.safetyCount(out));
            assertEquals(FULL.length, out.length);
        }
        for (int bad : new int[] {-1, 128, 255, 256, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> ItemRecord.withSafetyCount(FULL, bad), "count " + bad);
        }
    }

    @Test
    @DisplayName("edits of a record with every field change their own bytes only")
    void fullRecordEdits() {
        assertTrue(ItemRecord.editable(FULL));
        String sub = "ff07";
        // a level change drops the 0x20 list (WORK.md 4.113)
        assertEdit("level", "ff" + HEAD + "df07" + "11223344" + "07" + "1e00" + "04" + "02" + SOCKETS + ENCHANT + LINES + TAIL);
        assertEdit("sockets", "ff" + HEAD + sub + FIXED + BONUS + "8100" + ENCHANT + LINES + TAIL);
        assertEdit("safety", "ff" + HEAD + sub + "11223344" + "07" + "1e00" + "03" + "01" + BONUS + SOCKETS + ENCHANT + LINES + TAIL);
        assertEdit("enchantment", "ff" + HEAD + sub + FIXED + BONUS + SOCKETS + "07000000" + LINES + TAIL);
        assertEdit("unidentify", "ff" + HEAD + "af07" + "11223344" + "07" + "1e00" + "03" + BONUS + ENCHANT + LINES + TAIL);
        assertEdit("empty object", HexFormat.of().formatHex(FULL));
        assertEdit("stone", "ff" + HEAD + sub + FIXED + BONUS + "0801" + "00" + "07000000" + ENCHANT + LINES + TAIL);
        String body = HEAD + sub + FIXED + BONUS + SOCKETS + ENCHANT + LINES + "0102030405060708";
        assertEdit("expiry", "ff" + body + "07000000" + "20b00304" + "80000000" + "4123");
        assertEdit("no expiry", "ef" + body + "20b00304" + "80000000" + "4123");
        assertEdit("lock", "ff" + body + "10b00102" + "07000000" + "80000000" + "4123");
        assertEdit("flags word", "ff" + body + "10b00102" + "20b00304" + "01000000" + "4123");
    }

    private static void assertEdit(String name, String want) {
        byte[] before = FULL.clone();
        byte[] out = EDITS.get(name).apply(FULL);
        assertEquals(want, HexFormat.of().formatHex(out), name);
        assertEquals(out.length, ItemRecord.parse(out).end(), name + ": end");
        assertArrayEquals(before, FULL, name + ": the input is not changed");
    }

    @Test
    @DisplayName("a record without an equipment object: equipment edits refused, an object is inserted after the count")
    void plainRecordEdits() {
        for (String name : List.of("level", "sockets", "safety", "enchantment", "unidentify")) {
            assertThrows(IllegalArgumentException.class, () -> EDITS.get(name).apply(PLAIN), name);
        }
        assertEquals("ff" + HEAD + "0000" + TAIL, HexFormat.of().formatHex(EDITS.get("empty object").apply(PLAIN)));
        assertEquals("ff" + HEAD + "4000" + "0801" + "00" + "07000000" + TAIL, HexFormat.of().formatHex(EDITS.get("stone").apply(PLAIN)));
        assertEquals(0x0201b010, ItemRecord.expiry(PLAIN));
        assertEquals(0x0403b020, ItemRecord.lockUntil(PLAIN));
        assertEquals(0x80, ItemRecord.flagsWord(PLAIN));
    }
}
