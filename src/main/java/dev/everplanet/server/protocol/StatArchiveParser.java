package dev.everplanet.server.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * StatArchive reader: the grammar of the K client reader 0x57ce80 (GameClient_DP.exe; writer 0x57d2f0 reads / writes the
 * same bits in the same order). A port of a reference parser (2026-11-11, WORK.md 4.114), which consumed every captured
 * archive exactly (S2C PdStatArchive 12,880 / 12,880, C2S Dd / Buff 1,564 / 1,564, WORK.md 4.114).
 *
 * <pre>
 * [15 B mask][u8 X] + one field per set bit, in K CODE order (not bit order). Bit n = mask byte n/8, value 1 << n%8.
 * K reads 44 bits only: byte0 0x0f, byte8 0x07, byte9 0xfc, byte10 0xfe, byte11 0xff, byte12 0xfe, byte13 0xff, byte14 0x01.
 * </pre>
 *
 * Unlike K (whose raw reads ignore a short buffer, 0xae1020) every problem is a {@link FormatException} with the offset:
 * truncation, a mask bit K does not read, HIT flags above 0xfff, an unknown nested kind, a negative count / string length,
 * and for {@link #parseList} a count that does not fit or leftover bytes other than the trailer. Nothing is guessed.
 */
public final class StatArchiveParser {

    /** the mask bits the K reader 0x57ce80 tests, per mask byte (WORK.md 4.114). */
    private static final int[] KNOWN = {0x0f, 0, 0, 0, 0, 0, 0, 0, 0x07, 0xfc, 0xfe, 0xff, 0xfe, 0xff, 0x01};
    public static final int MASK_LEN = 15;
    /** mask + X byte: the smallest archive. */
    public static final int MIN_LEN = MASK_LEN + 1;

    private StatArchiveParser() {
    }

    /** a byte layout the K reader would not read the way the server needs (or not at all). */
    public static final class FormatException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final int offset;

        public FormatException(int offset, String message) {
            super(message + " (offset " + offset + ")");
            this.offset = offset;
        }

        /** the absolute buffer offset where the problem was found. */
        public int offset() {
            return offset;
        }
    }

    /**
     * the hit / cast element of bit 102 (K 0x578750). {@code at} = offset of its u32 flags; {@code v2} / {@code v4} = the
     * vints of flags 2 / 4 (null when absent; v2 = the HP change of a client Dd hit); {@code knockbackAt} = where the 9-byte
     * flags-0x200 data ([i8 direction][f32 distance][u32 sequence]) is, or would be inserted: after the 0x100 data and before
     * the 0x400 / 0x800 data (K reads 0x200 at 0x57893d, 0x400 at 0x578987, 0x800 at 0x5789e7).
     */
    public record Hit(int at, long flags, Integer v2, Integer v4, int knockbackAt, int end) {
    }

    /**
     * one parsed archive (absolute offsets in the parsed buffer). {@code hpAt} = offset of the HP vint (bit 1), or where
     * K would read it when absent (after bits 81, 82, 83 and 0); {@code hpEnd} = its end ({@code hpAt} when absent).
     */
    public record Parsed(int start, int end, byte[] mask, int xByte, Long entityId, int hpAt, int hpEnd, Integer hp, Long hitMs, Hit hit) {

        public int length() {
            return end - start;
        }

        /** the archive's bytes out of the buffer it was parsed from. */
        public byte[] slice(byte[] buf) {
            return Arrays.copyOfRange(buf, start, end);
        }

        public boolean has(int bit) {
            return (mask[bit >>> 3] & (1 << (bit & 7))) != 0;
        }
    }

    /** the byte length of the archive at {@code off}. */
    public static int length(byte[] buf, int off) {
        return parse(buf, off).length();
    }

    /**
     * the per-target archives of a skill request: [i32 n] at {@code countAt} (written by the K list writer 0x61d4f0 as u32,
     * read by 0x61d360 with n < 0 an error; Dd 0x611b90 @38, ForceMove 0x611a70 @21, Buff 0x6114c0 @20), then n archives
     * back to back with no separator or length prefix, then exactly {@code trailerBytes} bytes (the u8 of those writers).
     */
    public static List<Parsed> parseList(byte[] req, int countAt, int trailerBytes) {
        Cursor r = new Cursor(req, countAt);
        int n = r.i32();
        if (n < 0) {
            throw new FormatException(countAt, "negative archive count " + n);
        }
        if ((long) n * MIN_LEN > req.length - r.p) {
            throw new FormatException(countAt, "archive count " + n + " does not fit in " + (req.length - r.p) + " bytes");
        }
        List<Parsed> out = new ArrayList<>(n);
        int p = r.p;
        for (int i = 0; i < n; i++) {
            Parsed a = parse(req, p);
            out.add(a);
            p = a.end();
        }
        if (req.length - p != trailerBytes) {
            throw new FormatException(p, (req.length - p) + " bytes after " + n + " archives, " + trailerBytes + " expected");
        }
        return out;
    }

    /** the archive at {@code off} (bytes after its end are not looked at). */
    public static Parsed parse(byte[] buf, int off) {
        Cursor r = new Cursor(buf, off);
        r.need(MIN_LEN);
        byte[] m = Arrays.copyOfRange(buf, off, off + MASK_LEN);
        for (int i = 0; i < MASK_LEN; i++) {
            int bad = m[i] & ~KNOWN[i] & 0xff;
            if (bad != 0) {
                throw new FormatException(off + i, String.format("mask byte %d bits 0x%02x: not read by K 0x57ce80", i, bad));
            }
        }
        r.p = off + MASK_LEN;
        int x = r.u8();                                            // raw byte 0x57ce9b
        Long id = null;
        Integer hp = null;
        Long ms = null;
        Hit hit = null;
        if (t(m, 10, 0x02)) {                                     // bit 81 0x57ceaa: entity id
            id = r.u32();
        }
        if (t(m, 10, 0x04)) {                                     // bit 82 0x57cebd: [u8 f] 1 -> 1 B, 2 -> 4 B
            int f = r.u8();
            if ((f & 1) != 0) {
                r.skip(1);
            }
            if ((f & 2) != 0) {
                r.skip(4);
            }
        }
        if (t(m, 10, 0x08)) {                                     // bit 83 0x57ceff
            r.skip(1);
        }
        if (t(m, 0, 0x01)) {                                      // bit 0 0x57cf14: level
            r.skip(1);
        }
        int hpAt = r.p;
        if (t(m, 0, 0x02)) {                                      // bit 1 0x57cf2f: HP vint
            hp = r.vint();
        }
        int hpEnd = r.p;
        if (t(m, 0, 0x04)) {                                      // bit 2 0x57cf3c: MP vint
            r.vint();
        }
        if (t(m, 0, 0x08)) {                                      // bit 3 0x57cf49: FP u16
            r.skip(2);
        }
        for (int b = 0x04; b <= 0x40; b <<= 1) {                  // bits 74..78 0x57cf64..0x57cfd4: u16 each
            if (t(m, 9, b)) {
                r.skip(2);
            }
        }
        if (t(m, 10, 0x10)) {                                     // bit 84 0x57cff0 -> 0x424d30, element 0x5806e0
            for (int i = r.count(); i > 0; i--) {
                e10(r);
            }
        }
        if (t(m, 10, 0x20)) {                                     // bit 85 0x57d003 -> 0x57d7f0: [u32][i8]
            r.skipList(5);
        }
        if (t(m, 10, 0x40)) {                                     // bit 86 0x57d013 -> 0x57d7f0
            r.skipList(5);
        }
        if (t(m, 10, 0x80)) {                                     // bit 87 0x57d023: EXP in level
            r.skip(4);
        }
        if (t(m, 11, 0x01)) {                                     // bit 88 0x57d039: u32, u32
            r.skip(8);
        }
        if (t(m, 11, 0x02)) {                                     // bit 89 0x57d05c -> 0x57d980, element 0x41d8d0
            for (int i = r.count(); i > 0; i--) {
                buff(r);
            }
        }
        if (t(m, 11, 0x04)) {                                     // bit 90 0x57d071 -> 0x42b8f0: [u32 skill][u32 ms]
            r.skipList(8);
        }
        if (t(m, 11, 0x08)) {                                     // bit 91 0x57d087
            r.skip(4);
        }
        if (t(m, 11, 0x10)) {                                     // bit 92 0x57d09d
            r.skip(4);
        }
        if (t(m, 11, 0x20)) {                                     // bit 93 0x57d0b3 -> 0x42cea0
            int f = r.u16();
            for (int b = 1; b <= 0x1000; b <<= 1) {               // bits 0x2000.. not read by K
                if ((f & b) != 0) {
                    if (b == 0x08 || b == 0x10) {
                        r.wstr();
                    } else {
                        r.skip(4);
                    }
                }
            }
        }
        if (t(m, 11, 0x40)) {                                     // bit 94 0x57d0c4: vitality
            r.skip(4);
        }
        if (t(m, 11, 0x80)) {                                     // bit 95 0x57d0da: warp uses
            r.skip(1);
        }
        if (t(m, 12, 0x02)) {                                     // bit 97 0x57d0f9: revive uses
            r.skip(1);
        }
        if (t(m, 12, 0x04)) {                                     // bit 98 0x57d118 -> 0x57db20, element 0x48d3e0
            for (int i = r.count(); i > 0; i--) {
                invEntry(r);
            }
        }
        if (t(m, 12, 0x08)) {                                     // bit 99 0x57d12d -> 0x57dd00, element 0x4213d0
            for (int i = r.count(); i > 0; i--) {
                cardOp(r);
            }
        }
        if (t(m, 12, 0x10)) {                                     // bit 100 0x57d143: u16, u16
            r.skip(4);
        }
        if (t(m, 12, 0x20)) {                                     // bit 101 0x57d166: hit time ms
            ms = r.u32();
        }
        if (t(m, 12, 0x40)) {                                     // bit 102 0x57d17c -> 0x578750
            hit = hit(r);
        }
        if (t(m, 12, 0x80)) {                                     // bit 103 0x57d192: granted EXP vint
            r.vint();
        }
        if (t(m, 13, 0x01)) {                                     // bit 104 0x57d1a3: five vints (loop of 5)
            for (int i = 0; i < 5; i++) {
                r.vint();
            }
        }
        if (t(m, 13, 0x02)) {                                     // bit 105 0x57d1c5
            r.skip(4);
        }
        if (t(m, 9, 0x80)) {                                      // bit 79 0x57d1db: u32, u8
            r.skip(5);
        }
        if (t(m, 13, 0x04)) {                                     // bit 106 0x57d201: 4 B (writer f32)
            r.skip(4);
        }
        if (t(m, 13, 0x08)) {                                     // bit 107 0x57d217
            r.skip(1);
        }
        if (t(m, 13, 0x10)) {                                     // bit 108 0x57d235 -> 0x4245c0: [u32][u8 x5][wstr]
            r.skip(9);
            r.wstr();
        }
        if (t(m, 8, 0x01)) {                                      // bit 64 0x57d246
            r.skip(4);
        }
        if (t(m, 8, 0x02)) {                                      // bit 65 0x57d25c -> 0x42b620: list of u32
            r.skipList(4);
        }
        if (t(m, 8, 0x04)) {                                      // bit 66 0x57d272
            r.skip(1);
        }
        if (t(m, 13, 0x20)) {                                     // bit 109 0x57d288 -> 0x4d04c0: [u32 bag size][u16 n] n x pet
            r.skip(4);
            for (int i = r.u16(); i > 0; i--) {
                petRecord(r);
            }
        }
        if (t(m, 13, 0x40)) {                                     // bit 110 0x57d29e -> 0x57deb0, element 0x4e3ba0
            for (int i = r.count(); i > 0; i--) {
                hatchery(r);
            }
        }
        if (t(m, 13, 0x80)) {                                     // bit 111 0x57d2b4 -> 0x57e080, element 0x4d0220
            for (int i = r.count(); i > 0; i--) {
                petOp(r);
            }
        }
        if (t(m, 14, 0x01)) {                                     // bit 112 0x57d2ca
            r.skip(4);
        }
        return new Parsed(off, r.p, m, x, id, hpAt, hpEnd, hp, ms, hit);
    }

    private static boolean t(byte[] m, int i, int bit) {
        return (m[i] & bit) != 0;
    }

    /** HIT (K 0x578750); i8 counts <= 0 = no elements (signed compare). */
    private static Hit hit(Cursor r) {
        int at = r.p;
        long f = r.u32();
        if ((f & ~0xfffL) != 0) {
            throw new FormatException(at, String.format("hit flags 0x%x: bits above 0xfff not read by K 0x578750", f));
        }
        Integer v2 = null;
        Integer v4 = null;
        if ((f & 0x01) != 0) {
            r.skip(1);
        }
        if ((f & 0x02) != 0) {
            v2 = r.vint();
        }
        if ((f & 0x04) != 0) {
            v4 = r.vint();
        }
        if ((f & 0x08) != 0) {
            r.vint();
        }
        if ((f & 0x10) != 0) {
            r.vint();
        }
        if ((f & 0x20) != 0) {
            for (int i = r.i8(); i > 0; i--) {
                damage(r);
            }
        }
        if ((f & 0x40) != 0) {                                    // [u32 attacker][i8][u32 skill][i8 level][i8]
            r.skip(11);
        }
        if ((f & 0x80) != 0) {
            r.skip(4);
        }
        if ((f & 0x100) != 0) {
            r.skip(4);
        }
        int kb = r.p;
        if ((f & 0x200) != 0) {                                   // 0x57893d: [i8 direction][f32 distance][u32 sequence]
            r.skip(9);
        }
        if ((f & 0x400) != 0) {                                   // 0x578987: [i16][i16][u32][u32]
            r.skip(12);
        }
        if ((f & 0x800) != 0) {                                   // 0x5789e7: [i8 n][n x u32][i8 m][m x vint][u8]
            int n = r.i8();
            r.skip(4 * Math.max(0, n));
            for (int i = r.i8(); i > 0; i--) {
                r.vint();
            }
            r.skip(1);
        }
        return new Hit(at, f, v2, v4, kb, r.p);
    }

    /** DMG (K 0x578360): [u8 f] 1 u8, 2 i16, 4 u32, 8 i16, 0x10 u32, 0x20 i16, 0x40 u32. */
    private static void damage(Cursor r) {
        int f = r.u8();
        r.flags(f, 0x01, 1, 0x02, 2, 0x04, 4, 0x08, 2, 0x10, 4, 0x20, 2, 0x40, 4);
    }

    /** E10 (K 0x5806e0): [u8 f] 1 4, 2 1, 4 4, 8 1, 0x10 f32, 0x20 f32, 0x40 [u8 g] g 1/2/4 -> 4 each (0x4a1ca0). */
    private static void e10(Cursor r) {
        int f = r.u8();
        r.flags(f, 0x01, 4, 0x02, 1, 0x04, 4, 0x08, 1, 0x10, 4, 0x20, 4);
        if ((f & 0x40) != 0) {
            r.flags(r.u8(), 0x01, 4, 0x02, 4, 0x04, 4);
        }
    }

    /** BUFF (K 0x41d8d0): [u32 serial][u32 buff][u8 k][k x E10][u32][u32][u8 stacks][u32 tick][vint][u8][u32]. */
    private static void buff(Cursor r) {
        r.skip(8);
        for (int k = r.u8(); k > 0; k--) {
            e10(r);
        }
        r.skip(13);
        r.vint();
        r.skip(5);
    }

    /** INV (K 0x48d3e0, jump table 0x48d560); kinds outside 1..9 read nothing more in K and are rejected here. */
    private static void invEntry(Cursor r) {
        int at = r.p;
        int k = r.i8();
        switch (k) {
            case 1, 2 -> r.vint();
            case 3, 7 -> {
                r.skip(2);
                itemRecord(r);
            }
            case 4, 5 -> {
                r.skip(2);
                r.vint();
            }
            case 6 -> {
                r.skip(4);
                r.vint();
                r.skip(8);
            }
            case 8 -> r.skip(3);
            case 9 -> r.skip(1);
            default -> throw new FormatException(at, "inventory entry kind " + k + ": K 0x48d3e0 reads nothing more (no known writer)");
        }
    }

    /**
     * ITEM record (K 0x4a8be0): [u8 m], m & 1 absent = end; else [u32 item] 2 vint, 4 EXT, 8 u64, 0x10 u16 u16, 0x20 date,
     * 0x40 u32, 0x80 vint. A length-only skipper on purpose: item/ItemRecord is the record lens of the server and is not
     * touched here (duplicated grammar, WORK.md 4.114).
     */
    private static void itemRecord(Cursor r) {
        int m = r.u8();
        if ((m & 1) == 0) {
            return;
        }
        r.skip(4);
        if ((m & 0x02) != 0) {
            r.vint();
        }
        if ((m & 0x04) != 0) {
            itemExt(r);
        }
        r.flags(m, 0x08, 8, 0x10, 4, 0x20, 4, 0x40, 4);
        if ((m & 0x80) != 0) {
            r.vint();
        }
    }

    /** EXT (K 0x452e90). */
    private static void itemExt(Cursor r) {
        int m = r.u16();
        r.flags(m, 0x01, 4, 0x02, 1, 0x04, 2, 0x08, 1, 0x10, 1);
        if ((m & 0x20) != 0) {                                    // 0x4531b0: list of 9 B
            r.skipList(9);
        }
        if ((m & 0x40) != 0) {                                    // 0x451fc0: [u8][i8 n][n x (i8, u32)]
            r.skip(1);
            r.skip(5 * Math.max(0, r.i8()));
        }
        if ((m & 0x80) != 0) {
            r.skip(4);
        }
        if ((m & 0x100) != 0) {                                   // 0x4520e0
            slots(r, 6);
        }
        if ((m & 0x200) != 0) {                                   // 0x452490
            if ((slots(r, 3) & 8) != 0) {
                r.skip(10);                                       // [u8][u32][u8][u32]
            }
        }
        if ((m & 0x400) != 0) {                                   // 0x452250
            slots(r, 4);
        }
    }

    /** [u8 s] then for slot i < n with s bit i: [u8 a][u8 if a != 0]. */
    private static int slots(Cursor r, int n) {
        int s = r.u8();
        for (int i = 0; i < n; i++) {
            if ((s & (1 << i)) != 0 && r.u8() != 0) {
                r.skip(1);
            }
        }
        return s;
    }

    /** CARD op (K 0x4213d0, table 0x4214ac). */
    private static void cardOp(Cursor r) {
        int at = r.p;
        int k = r.i8();
        switch (k) {
            case 1, 4 -> {
                r.skip(2);
                int m = r.u16();                                  // CARDREC 0x421fd0
                r.flags(m, 0x01, 4, 0x02, 1, 0x04, 2);
                if ((m & 0x08) != 0) {
                    r.vint();
                }
                if ((m & 0x100) != 0) {
                    r.skip(8);
                }
            }
            case 2 -> r.skip(2);
            case 3 -> r.skip(4);
            case 5 -> r.skip(2);
            case 6 -> r.skip(1);
            default -> throw new FormatException(at, "card book op " + k + " not read by K 0x4213d0");
        }
    }

    /** PET (K 0x4e3da0): [u8 m] m & 1 -> [u32 x8][wstr][u32][4 B][4 B][i8 n][n x (u8, u32)]. */
    private static void petRecord(Cursor r) {
        if ((r.u8() & 1) != 0) {
            r.skip(32);
            r.wstr();
            r.skip(12);
            r.skip(5 * Math.max(0, r.i8()));
        }
    }

    /** PETOP (K 0x4d0220, table 0x4d02e0). */
    private static void petOp(Cursor r) {
        int at = r.p;
        int k = r.i8();
        switch (k) {
            case 1, 4 -> {
                r.skip(2);
                petRecord(r);
            }
            case 2, 5 -> r.skip(2);
            case 3 -> r.skip(4);
            default -> throw new FormatException(at, "pet bag op " + k + " not read by K 0x4d0220");
        }
    }

    /** HATCH (K 0x4e3ba0): [u8 m] 1 4, 2 8, 4 4, 8 4, always 4, 0x10 4. */
    private static void hatchery(Cursor r) {
        int m = r.u8();
        r.flags(m, 0x01, 4, 0x02, 8, 0x04, 4, 0x08, 4);
        r.skip(4);
        if ((m & 0x10) != 0) {
            r.skip(4);
        }
    }

    /** a bounds-checked little-endian cursor over the whole buffer (offsets are absolute). */
    private static final class Cursor {
        private final byte[] b;
        private int p;

        Cursor(byte[] b, int p) {
            if (p < 0 || p > b.length) {
                throw new FormatException(p, "offset outside the " + b.length + "-byte buffer");
            }
            this.b = b;
            this.p = p;
        }

        void need(long n) {
            if (n > b.length - p) {
                throw new FormatException(p, "truncated: " + n + " bytes needed, " + (b.length - p) + " left");
            }
        }

        void skip(long n) {
            need(n);
            p += (int) n;
        }

        int u8() {
            need(1);
            return b[p++] & 0xff;
        }

        int i8() {
            need(1);
            return b[p++];
        }

        int u16() {
            need(2);
            int v = (b[p] & 0xff) | (b[p + 1] & 0xff) << 8;
            p += 2;
            return v;
        }

        int i32() {
            need(4);
            int v = (b[p] & 0xff) | (b[p + 1] & 0xff) << 8 | (b[p + 2] & 0xff) << 16 | (b[p + 3] & 0xff) << 24;
            p += 4;
            return v;
        }

        long u32() {
            return i32() & 0xffffffffL;
        }

        /** vint (K reader 0xadc060): top 2 bits of b0 = 1 / 2 / 3 / 5 bytes; 0x20 = -1 - value; class 3 = an i32. */
        int vint() {
            int b0 = u8();
            int c = b0 >>> 6;
            if (c == 3) {
                return i32();
            }
            int v = b0 & 31;
            if (c >= 1) {
                v |= u8() << 5;
            }
            if (c == 2) {
                v |= u8() << 13;
            }
            return (b0 & 0x20) != 0 ? -1 - v : v;
        }

        /** list count [i32 n] (K list readers: n < 0 = StreamException). */
        int count() {
            int at = p;
            int n = i32();
            if (n < 0) {
                throw new FormatException(at, "negative list count " + n);
            }
            return n;
        }

        void skipList(int element) {
            for (int i = count(); i > 0; i--) {
                skip(element);
            }
        }

        /** wstr (K 0xadbda0): [i32 n][n x UTF-16LE], n < 0 = exception. */
        void wstr() {
            int at = p;
            int n = i32();
            if (n < 0) {
                throw new FormatException(at, "negative string length " + n);
            }
            skip(2L * n);
        }

        /** pairs (flag, size): skip size bytes for every flag set in {@code f}, in order. */
        void flags(int f, int... spec) {
            for (int i = 0; i < spec.length; i += 2) {
                if ((f & spec[i]) != 0) {
                    skip(spec[i + 1]);
                }
            }
        }
    }
}
