package dev.everplanet.server.item;

import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Equipment object sub 0x20 and 0x100 / 0x200 / 0x400 (WORK.md 4.113: K reader 0x452e90, 0x4531b0, 0x4520e0, 0x452490,
 * 0x452250). V1..V6 are real records (T1 / T3 captures, each one a whole record ending at its packet end); S1..S3 are
 * synthetic records written in the K reader's form.
 */
class ItemRecordTest {

    static final String V1 = "0dc142fb0b05044d7b89001e00031a090709baa4010000000000";            // T1 sub 0x405
    static final String V2 = "4de935030c55044d7b89001b000183000f0a060706050b020fce7103000000000091000000"; // T1 sub 0x455, word 0x91
    static final String V3 = "45f185fb0b5d014c7b89001e00000181000f142213212021012110000000";  // T3 PrItemIdentify sub 0x15d
    static final String V4 = "05831dfc0b1d014b7b89001e00000007031b051b011b";                  // T3 PrItemGet sub 0x11d
    static final String V5 = "45ab56010c5d02295b89006b000001830300598e480c01598e480c02598e480c07041d0927360810000000"; // sub 0x25d
    static final String V6 = "450766fc0b5c026c000001800001042010000000";                      // T3 sub 0x25c
    static final String S1 = "05c142fb0b2c001e000301000000110000000000004041";                // 0x20 n=1 (stat 17, 0, 12.0f)
    static final String S2 = "05c142fb0b04021e0009041d0178563412ff01000000";                  // 0x200 mask 09: line 0 + 10 B block
    static final String S3 = "05c142fb0b00010100";                                            // 0x100 mask 01, index 0 = 1 B

    private static final long GEM = 206081625L;          // 598e480c
    private static final long SCROLL = 0x0c1a6372L;
    private static final int DATE = 0x4b26b4e4;          // 2026-10-15 21:22:32

    private static byte[] h(String x) {
        return HexFormat.of().parseHex(x);
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    private static String u32(long v) {
        return hex(new PacketWriter(4).u32(v).toBytes());
    }

    /** a record the server may store again: walkable to exactly its own length and still editable. */
    private static void assertWhole(byte[] rec) {
        assertEquals(rec.length, ItemRecord.parse(rec).end(), hex(rec));
        assertTrue(ItemRecord.editable(rec), hex(rec));
    }

    private static int sub(byte[] rec) {
        return ItemRecord.parse(rec).sub();
    }

    @Test
    void realRecordsEndExactlyAtTheirLength() {
        for (String v : List.of(V1, V2, V3, V4, V5, V6, S1, S2, S3)) {
            assertWhole(h(v));
            assertEquals(List.of(), ItemRecord.parse(h(v)).gems().stream().filter(g -> g != GEM).toList(), v);
        }
        assertEquals(30, ItemRecord.parse(h(V3)).end());
        assertEquals(9, ItemRecord.parse(h(S3)).end(), "a set mask bit with index 0 reads 1 B");
        assertEquals(List.of(GEM, GEM, GEM), ItemRecord.parse(h(V5)).gems());
        assertEquals(30, ItemRecord.parse(h(V1)).durability());
    }

    @Test
    void v1EnhanceInsertsTheLevelBeforeThe0x400Lines() {
        byte[] v1 = h(V1);
        assertNull(ItemRecord.expiry(v1));
        assertEquals(0, ItemRecord.enhanceLevel(v1));
        byte[] e = ItemRecord.withEnhanceLevel(v1, 3);
        assertEquals("0dc142fb0b0d044d7b89001e0003031a090709baa4010000000000", hex(e));
        assertEquals(0x40d, sub(e));
        assertEquals(3, ItemRecord.enhanceLevel(e));
        assertWhole(e);
        byte[] d = ItemRecord.withExpiry(v1, DATE);
        assertEquals("1d" + V1.substring(2) + u32(DATE), hex(d), "the date follows the serial");
        assertEquals(DATE, ItemRecord.expiry(d));
        assertWhole(d);
    }

    @Test
    void v2SocketsAndFlagsWord() {
        byte[] v2 = h(V2);
        assertEquals(new ItemRecord.Sockets(0x83, List.of()), ItemRecord.sockets(v2));
        assertEquals(1, ItemRecord.safetyCount(v2));
        assertEquals(ItemRecord.FLAG_BOUND | ItemRecord.FLAG_RNDSTAT_IDENTIFIED | ItemRecord.FLAG_SAFETY_KNOWN, ItemRecord.flagsWord(v2));
        byte[] g = ItemRecord.withSockets(v2, new ItemRecord.Sockets(0x83, List.of(GEM)));
        assertEquals(V2.substring(0, 30) + "01" + "00" + u32(GEM) + V2.substring(32), hex(g));
        assertEquals(List.of(GEM), ItemRecord.sockets(g).gems());
        assertEquals(0x91, ItemRecord.flagsWord(g));
        assertWhole(g);
        assertTrue(hex(g).endsWith("0f0a060706050b020fce7103000000000091000000"), "0x400 lines, serial and word kept");
    }

    @Test
    void v3ExpiryAfterThe0x100Lines() {
        byte[] v3 = h(V3);
        assertEquals(0x10, ItemRecord.flagsWord(v3));
        byte[] d = ItemRecord.withExpiry(v3, DATE);
        assertEquals("55" + V3.substring(2, 52) + u32(DATE) + "10000000", hex(d));
        assertEquals(DATE, ItemRecord.expiry(d));
        assertEquals(0x10, ItemRecord.flagsWord(d));
        assertWhole(d);
        assertEquals(hex(v3), hex(ItemRecord.withExpiry(d, null)));
    }

    @Test
    void enchantmentGoesBetweenTheSocketsAndTheLineSections() {
        byte[] v4 = ItemRecord.withEnchantment(h(V4), SCROLL);
        assertEquals("05831dfc0b9d014b7b89001e000000" + u32(SCROLL) + "07031b051b011b", hex(v4));
        assertEquals(0x19d, sub(v4));
        assertEquals(SCROLL, ItemRecord.enchantment(v4));
        assertWhole(v4);
        byte[] v6 = ItemRecord.withEnchantment(h(V6), SCROLL);
        assertEquals("450766fc0bdc026c0000018000" + u32(SCROLL) + "010420" + "10000000", hex(v6));
        assertEquals(0x2dc, sub(v6));
        assertEquals(0x10, ItemRecord.flagsWord(v6));
        assertWhole(v6);
        assertEquals(hex(v6), hex(ItemRecord.withEnchantment(v6, SCROLL)), "replaced in place");
    }

    @Test
    void v5GemsLockAndWordWithALatentSection() {
        byte[] v5 = h(V5);
        assertEquals(GEM, ItemRecord.magicStone(v5));
        assertEquals(3, ItemRecord.sockets(v5).gems().size());
        byte[] two = ItemRecord.withSockets(v5, new ItemRecord.Sockets(0x83, List.of(GEM, GEM)));
        assertEquals(38, two.length);
        assertWhole(two);
        assertEquals(0x10, ItemRecord.flagsWord(two));
        assertEquals(V5, hex(ItemRecord.withSockets(two, new ItemRecord.Sockets(0x83, List.of(GEM, GEM, GEM)))));
        byte[] l = ItemRecord.withLock(v5, DATE);
        assertEquals("65" + V5.substring(2, 78) + u32(DATE) + "10000000", hex(l));
        assertEquals(DATE, ItemRecord.lockUntil(l));
        assertEquals(0x10, ItemRecord.flagsWord(l));
        assertWhole(l);
        byte[] w = ItemRecord.withFlagsWord(v5, 0x11);
        assertEquals(V5.substring(0, 78) + "11000000", hex(w));
        assertEquals(1, ItemRecord.unbindCount(ItemRecord.withFlagsWord(v5, 0x12)));
    }

    @Test
    void enhancementDropsThe0x20BonusList() {
        byte[] s1 = h(S1);
        assertEquals(3, ItemRecord.enhanceLevel(s1));
        byte[] e = ItemRecord.withEnhanceLevel(s1, 4);
        assertEquals("05c142fb0b0c001e0004", hex(e), "sub 0x2c -> 0x0c: the client recomputes the list (K 0x452a20)");
        assertEquals(23 - 13, e.length);
        assertWhole(e);
        // n = 0
        byte[] empty = h("05c142fb0b2c001e000300000000");
        assertWhole(empty);
        assertEquals("05c142fb0b0c001e0005", hex(ItemRecord.withEnhanceLevel(empty, 5)));
        // n = 2, no level byte yet: the list goes, the level is inserted after the durability
        String two = "05c142fb0b24001e00" + "02000000" + "110000000000004041" + "07000000010000803f";
        assertWhole(h(two));
        assertEquals(31, ItemRecord.parse(h(two)).end());
        assertEquals("05c142fb0b0c001e0001", hex(ItemRecord.withEnhanceLevel(h(two), 1)));
        // the sockets follow the list
        byte[] so = ItemRecord.withSockets(s1, new ItemRecord.Sockets(0x81, List.of()));
        assertEquals("05c142fb0b6c" + S1.substring(12) + "8100", hex(so));
        assertEquals(new ItemRecord.Sockets(0x81, List.of()), ItemRecord.sockets(so));
        assertWhole(so);
        byte[] d = ItemRecord.withExpiry(h(two), DATE);
        assertEquals("15" + two.substring(2) + u32(DATE), hex(d));
        assertEquals(DATE, ItemRecord.expiry(d));
    }

    @Test
    void the0x200BlockIsKept() {
        byte[] d = ItemRecord.withExpiry(h(S2), DATE);
        assertEquals("15" + S2.substring(2) + u32(DATE), hex(d), "the date at offset 22, after the 10 B block");
        assertWhole(d);
        assertEquals("15" + S2.substring(2) + "ffffffff", hex(ItemRecord.withExpiry(h(S2), -1)));
        byte[] e = ItemRecord.withEnhanceLevel(d, 2);
        assertEquals("15" + S2.substring(2, 10) + "0c02" + "1e00" + "02" + S2.substring(18) + u32(DATE), hex(e));
        assertWhole(e);
    }

    @Test
    void allSectionsTogether() {
        String obj = "fc07" + "1e00" + "02" + "01"                               // sub 0x7fc, durability 30, level 2, safety 1
                + "01000000" + "110000000000004041"                               // 0x20 n=1
                + "8201" + "00" + u32(GEM)                                        // 0x40
                + u32(SCROLL)                                                     // 0x80
                + "03" + "0105" + "02fb"                                          // 0x100 lines 0, 1 (value -5)
                + "0b" + "041d" + "0927" + "0178563412ff01000000"                 // 0x200 lines 0, 1 + block
                + "01" + "1a09";                                                  // 0x400 line 0
        String rec = "5d" + "c142fb0b" + obj + "0102030405060708" + u32(DATE) + "11000000";
        byte[] r = h(rec);
        assertWhole(r);
        assertEquals(2, ItemRecord.enhanceLevel(r));
        assertEquals(1, ItemRecord.safetyCount(r));
        assertEquals(new ItemRecord.Sockets(0x82, List.of(GEM)), ItemRecord.sockets(r));
        assertEquals(SCROLL, ItemRecord.enchantment(r));
        assertEquals(DATE, ItemRecord.expiry(r));
        assertEquals(0x11, ItemRecord.flagsWord(r));
        assertEquals(SCROLL, ItemRecord.parse(r).x3c());
        String lines = "03" + "0105" + "02fb" + "0b" + "041d" + "0927" + "0178563412ff01000000" + "01" + "1a09";

        byte[] ench = ItemRecord.withEnchantment(r, 7L);
        assertWhole(ench);
        assertEquals(7L, ItemRecord.enchantment(ench));
        assertEquals(DATE, ItemRecord.expiry(ench));
        assertEquals(0x11, ItemRecord.flagsWord(ench));
        assertTrue(hex(ench).contains(u32(7L) + lines), "the line sections follow the new 0x80 value");

        byte[] gems = ItemRecord.withSockets(r, new ItemRecord.Sockets(0x83, List.of(GEM, 5L)));
        assertWhole(gems);
        assertEquals(List.of(GEM, 5L), ItemRecord.parse(gems).gems());
        assertEquals(SCROLL, ItemRecord.enchantment(gems));
        assertEquals(0x11, ItemRecord.flagsWord(gems));

        byte[] lv = ItemRecord.withEnhanceLevel(r, 3);
        assertWhole(lv);
        assertEquals(r.length - 13, lv.length);
        assertEquals(0x7dc, sub(lv));
        assertEquals(3, ItemRecord.enhanceLevel(lv));
        assertEquals(new ItemRecord.Sockets(0x82, List.of(GEM)), ItemRecord.sockets(lv));
        assertEquals(SCROLL, ItemRecord.enchantment(lv));
        assertEquals(DATE, ItemRecord.expiry(lv));
        assertEquals(0x11, ItemRecord.flagsWord(lv));

        byte[] noDate = ItemRecord.withExpiry(r, null);
        assertWhole(noDate);
        assertNull(ItemRecord.expiry(noDate));
        assertEquals(0x11, ItemRecord.flagsWord(noDate));

        byte[] un = ItemRecord.withoutIdentification(r);
        assertWhole(un);
        assertNull(ItemRecord.sockets(un));
        assertEquals(-1, ItemRecord.safetyCount(un));
        assertEquals(SCROLL, ItemRecord.enchantment(un));
        assertEquals(DATE, ItemRecord.expiry(un));
        assertTrue(hex(un).contains(u32(SCROLL) + lines));

        byte[] dur = ItemRecord.withDurability(r, 5);
        assertEquals(5, ItemRecord.parse(dur).durability());
        assertWhole(dur);
    }

    @Test
    void truncatedRecordsAreNotEditable() {
        for (String v : List.of(V1, V2, V3, V4, V5, V6, S1, S2, S3)) {
            byte[] full = h(v);
            for (int cut = 0; cut < full.length; cut++) {
                byte[] t = Arrays.copyOf(full, cut);
                assertFalse(ItemRecord.editable(t), v + " cut at " + cut);
                assertThrows(IllegalArgumentException.class, () -> ItemRecord.withEnhanceLevel(t, 1), v + " cut at " + cut);
                assertThrows(IllegalArgumentException.class, () -> ItemRecord.withEnchantment(t, 1), v + " cut at " + cut);
                if (cut > 0) {
                    assertThrows(IllegalArgumentException.class, () -> ItemRecord.withExpiry(t, DATE), v + " cut at " + cut);
                }
            }
        }
        byte[] s4 = Arrays.copyOf(h(V3), 29);
        assertNull(ItemRecord.expiry(s4));
        assertEquals(0, ItemRecord.flagsWord(s4));
        assertEquals(0, ItemRecord.enhanceLevel(s4));
        assertNull(ItemRecord.sockets(s4));
        assertNull(ItemRecord.parse(s4).end());
        assertNull(ItemRecord.parse(s4).gems());
        assertFalse(ItemRecord.editable(h("05c142fb0b00010105")), "index 5 without its value");
        assertFalse(ItemRecord.editable(h("05c142fb0b200010000000")), "0x20 n = 16 with no entries");
        assertFalse(ItemRecord.editable(h("05c142fb0b2000ffffffff" + "00".repeat(9))), "0x20 n < 0: K 0x4531b0 throws");
        assertThrows(IllegalArgumentException.class, () -> ItemRecord.withSockets(h("05c142fb0b2000ffffffff"), new ItemRecord.Sockets(0x81, List.of())));
        assertFalse(ItemRecord.editable(h("05c142fb0b000209041d")), "0x200 mask bit 3 without the 10 B block");
    }

    @Test
    void unknownPartsAreNotEditable() {
        byte[] high = h("05831dfc0b1d094b7b89001e00000007031b051b011b");     // V4 with sub bit 0x800
        assertFalse(ItemRecord.editable(high));
        assertThrows(IllegalArgumentException.class, () -> ItemRecord.withEnhanceLevel(high, 1));
        assertEquals(0, ItemRecord.enhanceLevel(high));
        assertEquals(22, ItemRecord.parse(high).end(), "K 0x452e90 reads no byte for sub 0x800..");
        assertEquals(DATE, ItemRecord.expiry(ItemRecord.withExpiry(high, DATE)), "the record dates stay reachable");
        byte[] gems = h("05c142fb0b4000" + "8180");                             // socket count byte 0x80 = i8 -128 for K
        assertFalse(ItemRecord.editable(gems));
        assertNull(ItemRecord.sockets(gems));
        assertNull(ItemRecord.parse(gems).gems());
        assertThrows(IllegalArgumentException.class, () -> ItemRecord.withSockets(h(V6), new ItemRecord.Sockets(0x80, java.util.Collections.nCopies(128, GEM))));
    }

    @Test
    void recordsWithoutTheNewSectionsKeepTheirOffsets() {
        byte[] made = ItemRecord.create(201333608L, 1, 50);
        assertEquals("05681b000c0c00320003", hex(ItemRecord.withEnhanceLevel(made, 3)));
        assertEquals("15681b000c04003200" + u32(DATE), hex(ItemRecord.withExpiry(made, DATE)));
        assertEquals("557e1b020c1c005a000000e4b4264b01000000", hex(ItemRecord.withExpiry(h("457e1b020c1c005a00000001000000"), DATE)));
        assertEquals(1, ItemRecord.flagsWord(h("457e1b020c1c005a00000001000000")));
        byte[] plain = ItemRecord.create(253240001L, 10, 0);
        assertEquals(DATE, ItemRecord.expiry(ItemRecord.withExpiry(plain, DATE)));
        assertFalse(ItemRecord.editable(plain), "no equipment object");
        assertEquals(5, ItemRecord.parse(h("01120ef70e")).end());
    }
}
