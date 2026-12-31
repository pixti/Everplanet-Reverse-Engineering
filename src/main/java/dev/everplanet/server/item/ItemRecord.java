package dev.everplanet.server.item;

import dev.everplanet.server.protocol.PacketFormatException;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Parsed item record - the record of PrChaSelect, inventory entries kind 3 / 7 and saves (client reader 0xa24f30).
 *
 * <pre>
 * [u8 flags] 1: [u32 item]  2: [vint count] (else 1)  4: equipment object  8: [u64 serial]
 *            0x10: [u16][u16]  0x20: [4 B]  0x40: [4 B]  0x80: [vint]
 * equipment object (K 0x452e90, CONFIRMED static - WORK.md 4.113): [u16 sub] 1: [u32 preset]  2: [u8]  4: [i16 durability]
 *            8: [u8 enhancement level]  0x10: [u8 safety count]
 *            0x20: [i32 n >= 0] n x [u32][u8][f32] (K 0x4531b0 / writer 0x453350)
 *            0x40: sockets [u8][i8 n] n x [u8 idx][u32 gem] (K 0x451fc0)  0x80: [u32 +0x3c]
 *            0x100 / 0x200 / 0x400: three independent line sections in this order (K 0x4520e0 / 0x452490 / 0x452250):
 *            [u8 mask], per set bit i below 6 / 3 / 4: [u8 index] + [1 B value] when index != 0;
 *            0x200 mask bit 3 adds a 10 B block [u8][u32][i8][u32] (K 0x45250d). Bits 0x800.. are not read (0 B).
 * </pre>
 * Without flag 1 the record is the flags byte alone, whatever the other bits say (K 0x4a8be0).
 *
 * Durability follows only fixed-size fields, so it can be located and patched in any record. {@code gems} / {@code x3c}
 * / {@code end} are null when the record cannot be walked (truncated / malformed, or a socket count K would read as
 * negative).
 *
 * @param durabilityOffset byte offset of the i16 durability, or -1
 * @param gems             socket gem items, or null when they cannot be located
 * @param end              record length, or null when the record cannot be walked
 */
public record ItemRecord(int flags, Long item, int count, Integer sub, Integer durability, int durabilityOffset,
                         Long preset, List<Long> gems, Long x3c, Integer end) {

    /**
     * parses the record at the start of {@code rec} (the array may continue past it). A record cut inside the flags, item,
     * count or the fixed equipment fields throws PacketFormatException; one cut later has {@code end} null.
     */
    public static ItemRecord parse(byte[] rec) {
        PacketReader r = new PacketReader(rec);
        int flags = r.u8();
        Long item = null;
        int count = 1;
        if ((flags & 1) == 0) {
            return new ItemRecord(flags, null, count, null, null, -1, null, null, null, 1);
        }
        item = r.u32();
        if ((flags & 2) != 0) {
            count = r.vint();
        }
        if ((flags & 4) == 0) {
            return new ItemRecord(flags, item, count, null, null, -1, null, null, null, tail(rec, r.position(), flags));
        }
        int sub = r.u16();
        Long preset = null;
        Integer dur = null;
        int durOff = -1;
        if ((sub & 1) != 0) {
            preset = r.u32();
        }
        if ((sub & 2) != 0) {
            r.u8();
        }
        if ((sub & 4) != 0) {
            durOff = r.position();
            dur = (int) (short) r.u16();                    // movsx word: signed
        }
        if ((sub & 8) != 0) {
            r.u8();
        }
        if ((sub & 0x10) != 0) {
            r.u8();
        }
        int[] at;
        try {
            at = scan(rec);
        } catch (IllegalArgumentException e) {
            at = null;
        }
        if (at == null || (sub & 0x40) != 0 && (rec[at[6] + 1] & 0xff) > 0x7f) {
            return new ItemRecord(flags, item, count, sub, dur, durOff, preset, null, null, null);
        }
        List<Long> gems = new ArrayList<>();
        if ((sub & 0x40) != 0) {
            PacketReader g = new PacketReader(rec, at[6] + 1);
            int n = g.u8();
            for (int i = 0; i < n; i++) {
                g.u8();
                gems.add(g.u32());
            }
        }
        long x3c = (sub & 0x80) != 0 ? new PacketReader(rec, at[7]).u32() : 0;
        return new ItemRecord(flags, item, count, sub, dur, durOff, preset, List.copyOf(gems), x3c, at[10]);
    }

    /** end of the record after the equipment object: serial 8, [u16][u16], 4 B, 4 B, vint; null when it is cut short. */
    private static Integer tail(byte[] rec, int p, int flags) {
        try {
            return tailEnd(rec, p, flags);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** {@link #tail}, but a truncated record throws IllegalArgumentException. */
    private static int tailEnd(byte[] rec, int p, int flags) {
        int n = ((flags & 8) != 0 ? 8 : 0) + ((flags & 0x10) != 0 ? 4 : 0) + ((flags & 0x20) != 0 ? 4 : 0) + ((flags & 0x40) != 0 ? 4 : 0);
        p = need(rec, p, n) + n;
        if ((flags & 0x80) != 0) {
            n = vintLength((byte) u8At(rec, p));
            p = need(rec, p, n) + n;
        }
        return p;
    }

    /**
     * the position after [u8 flags][u32 item][vint count] of a whole record that has an item (K reads nothing after the
     * flags byte without flag 1): where the equipment object is, or would be inserted. IllegalArgumentException otherwise.
     */
    private static int objectOffset(byte[] rec) {
        int p = headerEnd(rec);
        if ((rec[0] & 1) == 0) {
            throw new IllegalArgumentException("item record without an item (flags " + (rec[0] & 0xff) + ")");
        }
        if ((rec[0] & 4) != 0) {
            scan(rec);
        } else {
            tailEnd(rec, p, rec[0] & 0xff);
        }
        return p;
    }

    static int vintLength(byte b0) {
        int c = (b0 & 0xff) >>> 6;
        return c == 3 ? 5 : c + 1;
    }

    /** equipment with an ItemStatPresetTable preset: [05][u32 item][u16 sub 0005][u32 preset][i16 durability] (field order of the reader). */
    public static byte[] createWithPreset(long item, long preset, int maxDurability) {
        return new PacketWriter(13).u8(0x05).u32(item).u16(5).u32(preset).u16(maxDurability).toBytes();
    }

    /**
     * record of an item the server creates. Equipment (ItemTable b52 > 0): [05][u32 item][u16 sub 0004][i16 durability
     * = max] (T2 login record form). Others: [01][item] or [03][item][vint count] (kind 3 entry forms). Serial / presets
     * are not generated (UNKNOWN rule).
     */
    public static byte[] create(long item, int count, int maxDurability) {
        if (maxDurability > 0) {
            return new PacketWriter(9).u8(0x05).u32(item).u16(4).u16(maxDurability).toBytes();
        }
        if (count == 1) {
            return new PacketWriter(5).u8(0x01).u32(item).toBytes();
        }
        return new PacketWriter(8).u8(0x03).u32(item).vint(count).toBytes();
    }

    /** [05][u32 item][u16 sub 0] - one item with an empty equipment object (overlay items that take a magic stone). */
    public static byte[] createWithObject(long item) {
        return new PacketWriter(7).u8(0x05).u32(item).u16(0).toBytes();
    }

    /** [09][u32 item][u64 serial] - one item with a serial (the client keeps it at item +8). */
    public static byte[] withSerial(long item, long serial) {
        return new PacketWriter(13).u8(0x09).u32(item).u64(serial).toBytes();
    }

    /** the u64 serial (flag 8) of a record without an equipment object, or null. */
    public static Long serialOf(byte[] rec) {
        if (rec == null || rec.length == 0 || (rec[0] & 8) == 0 || (rec[0] & 4) != 0) {
            return null;
        }
        int p = 1 + ((rec[0] & 1) != 0 ? 4 : 0);
        if ((rec[0] & 2) != 0) {
            p += vintLength(rec[p]);
        }
        return p + 8 <= rec.length ? new PacketReader(rec, p).u64() : null;
    }

    // ---- enhancement level and sockets (T3 2nd capture: records before / after PqEnhanceItem, PqItemIdentify, PqGem*) ----

    /** socket field of an equipment object: header (0x80 = identified | socket count, LIKELY) and the attached gems. */
    public record Sockets(int header, List<Long> gems) {

        /** socket count as the client counts it (K 0x451f90): (header & 7) + ((header >> 3) & 3) - bits 3-4 = extended sockets. */
        public int capacity() {
            return (header & 7) + ((header >> 3) & 3);
        }

        /** sockets added by a socket extension scroll (header bits 3-4, GUESS: the K count adds them to the base 3 bits). */
        public int extended() {
            return (header >> 3) & 3;
        }
    }

    private static IllegalArgumentException truncated(int p, int n, int length) {
        return new IllegalArgumentException("item record truncated: need " + n + " B at offset " + p + ", length " + length);
    }

    private static int need(byte[] rec, int p, int n) {
        if (p < 0 || n > rec.length - p) {
            throw truncated(p, n, rec.length);
        }
        return p;
    }

    private static int u8At(byte[] rec, int p) {
        return rec[need(rec, p, 1)] & 0xff;
    }

    /**
     * position after [u8 flags] 1: [u32 item] 2: [vint count] (K reader 0x4a8be0: without flag 1 the record ends after the
     * flags); truncation -> IllegalArgumentException.
     */
    private static int headerEnd(byte[] rec) {
        int flags = u8At(rec, 0);
        if ((flags & 1) == 0) {
            return 1;
        }
        int p = need(rec, 1, 4) + 4;
        if ((flags & 2) != 0) {
            int n = vintLength((byte) u8At(rec, p));
            p = need(rec, p, n) + n;
        }
        return p;
    }

    /**
     * one line section of the equipment object (K readers 0x4520e0 sub 0x100 / 0x452490 sub 0x200 / 0x452250 sub 0x400,
     * CONFIRMED static): [u8 mask], then for each set bit i below {@code lines}: [u8 index] and, when the index is not 0,
     * a 1 B value (mask bits at or above {@code lines} are not read).
     */
    private static int lines(byte[] rec, int p, int lines) {
        int mask = u8At(rec, p++);
        for (int i = 0; i < lines; i++) {
            if ((mask >> i & 1) != 0 && u8At(rec, p++) != 0) {
                p = need(rec, p, 1) + 1;
            }
        }
        return p;
    }

    /**
     * walks a record as the K reader does (0x4a8be0 + equipment object 0x452e90, CONFIRMED static - WORK.md 4.113).
     * Offsets: [0] = sub word, [1..5] = start of the sub fields 1, 2, 4, 8, 0x10, [9] = start of the 0x20 list (= after
     * 0x10), [6] = start of the socket field 0x40 (after 0x20), [7] = end of the sockets = the 0x80 field, [8] = end of
     * the equipment object (after 0x100 / 0x200 / 0x400), [10] = end of the record (after the serial, the dates, the
     * flags word and the 0x80 vint). Absent fields sit where they would be inserted. K semantics throughout: sub bits
     * 0x800.. take no bytes, a socket count byte above 0x7f is a negative i8 = no entries (0x452013). Null without an
     * equipment object; IllegalArgumentException when the record is truncated or the 0x20 count is negative (K throws).
     */
    private static int[] scan(byte[] rec) {
        int p = headerEnd(rec);
        int flags = rec[0] & 0xff;
        if ((flags & 5) != 5) {                                  // no item (K stops after the flags) or no equipment object
            return null;
        }
        int[] at = new int[11];
        at[0] = need(rec, p, 2);
        int sub = (rec[p] & 0xff) | (rec[p + 1] & 0xff) << 8;
        p += 2;
        int[] sizes = {4, 1, 2, 1, 1};
        int[] bits = {1, 2, 4, 8, 0x10};
        for (int i = 0; i < bits.length; i++) {
            at[i + 1] = p;
            if ((sub & bits[i]) != 0) {
                p = need(rec, p, sizes[i]) + sizes[i];
            }
        }
        at[9] = p;
        if ((sub & 0x20) != 0) {                                 // K 0x4531b0: [i32 n >= 0] n x [u32][u8][f32]
            int n = new PacketReader(rec, need(rec, p, 4)).i32();
            if (n < 0) {
                throw new IllegalArgumentException("item record sub 0x20 count " + n + " < 0 at offset " + p + " (K 0x4531b0 throws)");
            }
            if (n > (rec.length - p - 4) / 9) {
                throw truncated(p + 4, 9 * n, rec.length);
            }
            p += 4 + 9 * n;
        }
        at[6] = p;
        if ((sub & 0x40) != 0) {                                 // K 0x451fc0: [u8 header][i8 n], n <= 0 -> no entries
            int n = (byte) u8At(rec, need(rec, p, 2) + 1);
            p = need(rec, p, 2 + 5 * Math.max(n, 0)) + 2 + 5 * Math.max(n, 0);
        }
        at[7] = p;
        if ((sub & 0x80) != 0) {
            p = need(rec, p, 4) + 4;
        }
        if ((sub & 0x100) != 0) {
            p = lines(rec, p, 6);
        }
        if ((sub & 0x200) != 0) {
            int mask = u8At(rec, p);
            p = lines(rec, p, 3);
            if ((mask & 8) != 0) {                               // K 0x45250d..0x452553: [u8][u32][i8][u32]
                p = need(rec, p, 10) + 10;
            }
        }
        if ((sub & 0x400) != 0) {
            p = lines(rec, p, 4);
        }
        at[8] = p;
        at[10] = tailEnd(rec, p, flags);
        return at;
    }

    /**
     * the offsets of {@link #scan} for a record the server may edit, or null when it has no equipment object or a part
     * whose meaning is not known: sub bits 0x800.. (K reads none of them - unknown data, never guess) or a socket count
     * byte above 0x7f (K reads it as a negative i8 = no gems, the edits below would write it as u8). Truncated records
     * throw IllegalArgumentException.
     */
    private static int[] layout(byte[] rec) {
        int[] at = scan(rec);
        if (at == null) {
            return null;
        }
        int sub = sub(rec, at);
        if ((sub & ~0x7ff) != 0 || (sub & 0x40) != 0 && (rec[at[6] + 1] & 0xff) > 0x7f) {
            return null;
        }
        return at;
    }

    /** {@link #layout} for the read-only getters: a record that cannot be walked reads as one without the field. */
    private static int[] layoutOrNull(byte[] rec) {
        try {
            return layout(rec);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static int[] editLayout(byte[] rec) {
        int[] at = layout(rec);
        if (at == null) {
            throw new IllegalArgumentException("not an equipment record with a known layout");
        }
        return at;
    }

    private static int sub(byte[] rec, int[] at) {
        return (rec[at[0]] & 0xff) | (rec[at[0] + 1] & 0xff) << 8;
    }

    private static byte[] splice(byte[] rec, int from, int to, byte[] insert, int newSub, int subAt) {
        byte[] out = new byte[rec.length - (to - from) + insert.length];
        System.arraycopy(rec, 0, out, 0, from);
        System.arraycopy(insert, 0, out, from, insert.length);
        System.arraycopy(rec, to, out, from + insert.length, rec.length - to);
        out[subAt] = (byte) newSub;
        out[subAt + 1] = (byte) (newSub >> 8);
        return out;
    }

    /** enhancement level = equipment object sub 0x08 byte (T3 2/2: 0 -> 1 after a successful PqEnhanceItem); 0 when absent. */
    public static int enhanceLevel(byte[] rec) {
        int[] at = layoutOrNull(rec);
        if (at == null || (sub(rec, at) & 8) == 0) {
            return 0;
        }
        return rec[at[4]] & 0xff;
    }

    /**
     * a copy with a new enhancement level (the sub 0x08 byte is added when absent). A sub 0x20 list (object +0x14) is
     * dropped with it: K 0x452a20 calls 0x4adcd0 - which clears +0x14 and refills it for the level at +0x10 - only when
     * the level is above 0 and the list is empty, so an old list would keep the bonus of the old level (layout
     * CONFIRMED static, meaning 'enhancement bonus stats' LIKELY - WORK.md 4.113).
     */
    public static byte[] withEnhanceLevel(byte[] rec, int level) {
        int[] at = editLayout(rec);
        int sub = sub(rec, at);
        byte[] out = rec;
        if ((sub & 0x20) != 0) {                                 // the list lies after the level byte: offsets before it stay
            sub &= ~0x20;
            out = splice(rec, at[9], at[6], new byte[0], sub, at[0]);
        }
        if ((sub & 8) != 0) {
            out = out == rec ? rec.clone() : out;
            out[at[4]] = (byte) level;
            return out;
        }
        return splice(out, at[4], at[4], new byte[] {(byte) level}, sub | 8, at[0]);
    }

    /** the socket field, or null when the item is not identified (no sub 0x40) or the layout is unknown. */
    public static Sockets sockets(byte[] rec) {
        int[] at = layoutOrNull(rec);
        if (at == null || (sub(rec, at) & 0x40) == 0) {
            return null;
        }
        PacketReader r = new PacketReader(rec, at[6]);
        int header = r.u8();
        int n = r.u8();
        List<Long> gems = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            r.u8();
            gems.add(r.u32());
        }
        return new Sockets(header, List.copyOf(gems));
    }

    /** true when the record layout can take enhancement / socket edits (false for truncated / unknown records). */
    public static boolean editable(byte[] rec) {
        return layoutOrNull(rec) != null;
    }

    /** a copy with this socket field ([u8 header][u8 n] n x [u8 index][u32 gem]); added when absent. */
    public static byte[] withSockets(byte[] rec, Sockets s) {
        int[] at = editLayout(rec);
        if (s.gems().size() > 0x7f) {
            throw new IllegalArgumentException(s.gems().size() + " gems: K reads the count as i8 (0x452013)");
        }
        PacketWriter w = new PacketWriter(2 + 5 * s.gems().size()).u8(s.header()).u8(s.gems().size());
        for (int i = 0; i < s.gems().size(); i++) {
            w.u8(i).u32(s.gems().get(i));
        }
        return splice(rec, at[6], at[7], w.toBytes(), sub(rec, at) | 0x40, at[0]);
    }

    // ---- enhancement safety count and enchantment (K equipment reader 0x452f90, WORK.md 4.102) -------------------------

    /**
     * the enhancement failure safety count: equipment object sub 0x10 byte (K reader 0x452f90 stores it at object +0x11;
     * the tooltip 0xa90b99 prints it signed when the flags word bit 0x80 is set, else 'Enhance.unidentifiedSafetyCount'). -1 when absent.
     */
    public static int safetyCount(byte[] rec) {
        int[] at = layoutOrNull(rec);
        if (at == null || (sub(rec, at) & 0x10) == 0) {
            return -1;
        }
        return rec[at[5]];
    }

    /** the highest safety count: K prints the byte signed (tooltip 0xa90b99). */
    public static final int MAX_SAFETY_COUNT = 127;

    /** a copy with this safety count 0..{@link #MAX_SAFETY_COUNT} (the sub 0x10 byte added when absent). */
    public static byte[] withSafetyCount(byte[] rec, int count) {
        if (count < 0 || count > MAX_SAFETY_COUNT) {
            throw new IllegalArgumentException("safety count " + count + " outside 0.." + MAX_SAFETY_COUNT);
        }
        int[] at = editLayout(rec);
        int sub = sub(rec, at);
        if ((sub & 0x10) != 0) {
            byte[] out = rec.clone();
            out[at[5]] = (byte) count;
            return out;
        }
        return splice(rec, at[5], at[5], new byte[] {(byte) count}, sub | 0x10, at[0]);
    }

    /** flags word bit: the safety count was revealed by identification (K tooltip 0xa90a69 tests bit 7). */
    public static final int FLAG_SAFETY_KNOWN = 0x80;

    /**
     * the enchantment of an equipment record: equipment object sub 0x80 u32 (object +0x3c) = the item id of the enchant
     * scroll whose b50 stats apply (K 0x871ca8 looks +0x3c up in the item table for 'EnchantItem.confirm00'); 0 when none.
     */
    public static long enchantment(byte[] rec) {
        int[] at = layoutOrNull(rec);
        if (at == null || (sub(rec, at) & 0x80) == 0) {
            return 0;
        }
        return new PacketReader(rec, at[7]).u32();
    }

    /** a copy enchanted with this scroll item (sub 0x80 field added or replaced). */
    public static byte[] withEnchantment(byte[] rec, long scroll) {
        int[] at = editLayout(rec);
        int sub = sub(rec, at);
        byte[] field = new PacketWriter(4).u32(scroll).toBytes();
        return splice(rec, at[7], at[7] + ((sub & 0x80) != 0 ? 4 : 0), field, sub | 0x80, at[0]);
    }

    /** a copy without the socket field (sub 0x40) and the safety count (sub 0x10): an unidentified record again. */
    public static byte[] withoutIdentification(byte[] rec) {
        int[] at = editLayout(rec);
        int sub = sub(rec, at);
        byte[] out = (sub & 0x40) != 0 ? splice(rec, at[6], at[7], new byte[0], sub & ~0x40, at[0]) : rec;
        int[] at2 = editLayout(out);
        int sub2 = sub(out, at2);
        return (sub2 & 0x10) != 0 ? splice(out, at2[5], at2[5] + 1, new byte[0], sub2 & ~0x10, at2[0]) : out;
    }

    // ---- magic stones on overlay items (WORK.md 4.101) ----------------------------------------------------------------

    /**
     * the socket header of a magic stone socket: the client counts sockets as (header & 7) + ((header >> 3) & 3) and a stone
     * as a non-zero socket entry (K 0x451f90, the MagicStone.Move 'errMsgMagicStoneCount' check 0x90d55e); bits 3-4 = the
     * magic stone sockets (GUESS: the low bits stay the gem sockets of equipment).
     */
    public static final int STONE_SOCKET_HEADER = 1 << 3;

    /** the magic stone in the sockets of an overlay record (the last non-zero entry), or null. */
    public static Long magicStone(byte[] rec) {
        if (rec == null || rec.length == 0 || (rec[0] & 4) == 0) {
            return null;
        }
        Sockets so = sockets(rec);
        if (so == null) {
            return null;
        }
        Long out = null;
        for (Long g : so.gems()) {
            if (g != null && g != 0) {
                out = g;
            }
        }
        return out;
    }

    /** a copy with an empty equipment object ([u16 sub 0]) after the count, for a record without one. */
    public static byte[] withEmptyObject(byte[] rec) {
        int p = objectOffset(rec);
        int flags = rec[0] & 0xff;
        if ((flags & 4) != 0) {
            return rec;
        }
        byte[] out = new byte[rec.length + 2];
        System.arraycopy(rec, 0, out, 0, p);
        System.arraycopy(rec, p, out, p + 2, rec.length - p);
        out[0] = (byte) (flags | 4);
        return out;
    }

    /**
     * a copy with one magic stone socket holding {@code stone} (0 = empty). Records without an equipment object (overlay
     * items: [01][item] / with a date [11][item][date]) get one: [u16 sub 0x40][header][1][0][u32 stone] after the count.
     */
    public static byte[] withMagicStone(byte[] rec, long stone) {
        int p = objectOffset(rec);
        int flags = rec[0] & 0xff;
        if ((flags & 4) != 0) {
            return withSockets(rec, new Sockets(STONE_SOCKET_HEADER, List.of(stone)));
        }
        byte[] obj = new PacketWriter(9).u16(0x40).u8(STONE_SOCKET_HEADER).u8(1).u8(0).u32(stone).toBytes();
        byte[] out = new byte[rec.length + obj.length];
        System.arraycopy(rec, 0, out, 0, p);
        System.arraycopy(obj, 0, out, p, obj.length);
        System.arraycopy(rec, p, out, p + obj.length, rec.length - p);
        out[0] = (byte) (flags | 4);
        return out;
    }

    // ---- expiry date (record flag 0x10) ---------------------------------------------------------------------------------

    /**
     * the client's date type (K 0xae83d0 builds it, 0xae8140 reads the year back, CONFIRMED static): [u16 days since
     * 1900-01-01][u16 second of the day / 4]; 'none' = (0xffff, 0) (global 0xe7f07c). Packed here as days | quarter << 16.
     * The item reader (T1 0xa24f30) stores flag 0x10 [u16][u16] at item +0x10 / +0x12 - the T3 rental weapons (의적 임대
     * 단검 / 보조단검) carried 2026-10-15 21:22:32 there (LIKELY: the expiry).
     */
    public static final LocalDate DATE_BASE = LocalDate.of(1900, 1, 1);

    public static int packDate(LocalDateTime t) {
        long days = ChronoUnit.DAYS.between(DATE_BASE, t.toLocalDate());
        return (int) days | (t.toLocalTime().toSecondOfDay() / 4) << 16;
    }

    public static LocalDateTime unpackDate(int packed) {
        return DATE_BASE.plusDays(packed & 0xffff).atStartOfDay().plusSeconds((long) (packed >>> 16) * 4);
    }

    /**
     * byte offset where the 0x10 field is (or would be inserted): after the equipment object (K 0x452e90, including the
     * sub 0x20 / 0x100..0x400 parts) and the serial; -1 = no item, or the record cannot be walked to its end.
     */
    private static int expiryOffset(byte[] rec) {
        int p;
        try {
            p = objectOffset(rec);
            if ((rec[0] & 4) != 0) {
                p = scan(rec)[8];
            }
        } catch (IllegalArgumentException e) {
            return -1;
        }
        return p + ((rec[0] & 8) != 0 ? 8 : 0);
    }

    /** the packed expiry date of a record (flag 0x10), or null without one (or with an unknown layout). */
    public static Integer expiry(byte[] rec) {
        return dateField(rec, 0x10);
    }

    /** a copy with this packed expiry date (flag 0x10 set, the field added or replaced); null = removed. */
    public static byte[] withExpiry(byte[] rec, Integer packed) {
        return withDateField(rec, 0x10, packed);
    }

    /**
     * the lock-until date of a record (flag 0x20 -> item +0x14, the same date type), or null. CONFIRMED static: K 0x6e8e00
     * keeps the earliest +0x14 date of the bag items and 0x6dcf2f sends PuTryUnlockItem when it passes, as 0x6dce82 sends
     * PuTryExpireItem for the earliest +0x10 date (ItemLock '잠금 장치' 253200001..4, b63 = days).
     */
    public static Integer lockUntil(byte[] rec) {
        return dateField(rec, 0x20);
    }

    public static byte[] withLock(byte[] rec, Integer packed) {
        return withDateField(rec, 0x20, packed);
    }

    /**
     * the item flags word (record flag 0x40 -> item +0x18, after the 0x10 / 0x20 dates), 0 without one. K bits (CONFIRMED
     * static): 1 = bound (0x4a7a30; bindType 2 items count as bound anyway), 2..8 = times unbound ((w >> 1) & 7, 0x4a8360
     * refuses at 5), 0x20 = locked (0x4a7b00). T3 records carried 1 (bound cash items).
     */
    public static int flagsWord(byte[] rec) {
        if (rec.length == 0 || (rec[0] & 0x40) == 0) {
            return 0;
        }
        int p = expiryOffset(rec);
        if (p < 0) {
            return 0;
        }
        p += ((rec[0] & 0x10) != 0 ? 4 : 0) + ((rec[0] & 0x20) != 0 ? 4 : 0);
        return (int) new PacketReader(rec, p).u32();
    }

    /** a copy with this flags word (flag 0x40 added when absent; 0 keeps an existing field as 0). */
    public static byte[] withFlagsWord(byte[] rec, int word) {
        int p = expiryOffset(rec);
        if (p < 0) {
            throw new IllegalArgumentException("record layout unknown");
        }
        p += ((rec[0] & 0x10) != 0 ? 4 : 0) + ((rec[0] & 0x20) != 0 ? 4 : 0);
        boolean has = (rec[0] & 0x40) != 0;
        byte[] field = new PacketWriter(4).u32(word & 0xffffffffL).toBytes();
        byte[] out = new byte[rec.length - (has ? 4 : 0) + 4];
        System.arraycopy(rec, 0, out, 0, p);
        System.arraycopy(field, 0, out, p, 4);
        int rest = p + (has ? 4 : 0);
        System.arraycopy(rec, rest, out, p + 4, rec.length - rest);
        out[0] = (byte) (rec[0] | 0x40);
        return out;
    }

    public static final int FLAG_BOUND = 1;
    public static final int FLAG_LOCKED = 0x20;
    /**
     * flags word bit 0x10 'rndStatIdentified' (K bit name table 0xe62d18: binded, unboundCountBit0..2, rndStatIdentified,
     * locked, ...; LIKELY - T1 identified equipment carried 0x91, T3 0x10). Named only; the server does not set it yet.
     */
    public static final int FLAG_RNDSTAT_IDENTIFIED = 0x10;

    /** times this item was unbound (flags word bits 1..3). */
    public static int unbindCount(byte[] rec) {
        return flagsWord(rec) >> 1 & 7;
    }

    private static Integer dateField(byte[] rec, int flag) {
        if (rec.length == 0 || (rec[0] & flag) == 0) {
            return null;
        }
        int p = expiryOffset(rec);
        if (p < 0) {
            return null;
        }
        return (int) new PacketReader(rec, p + (flag == 0x20 && (rec[0] & 0x10) != 0 ? 4 : 0)).u32();
    }

    private static byte[] withDateField(byte[] rec, int flag, Integer packed) {
        int p = expiryOffset(rec);
        if (p < 0) {
            throw new IllegalArgumentException("record layout unknown");
        }
        if (flag == 0x20 && (rec[0] & 0x10) != 0) {
            p += 4;
        }
        boolean has = (rec[0] & flag) != 0;
        byte[] field = packed == null ? new byte[0] : new PacketWriter(4).u32(packed & 0xffffffffL).toBytes();
        byte[] out = new byte[rec.length - (has ? 4 : 0) + field.length];
        System.arraycopy(rec, 0, out, 0, p);
        System.arraycopy(field, 0, out, p, field.length);
        int rest = p + (has ? 4 : 0);
        System.arraycopy(rec, rest, out, p + field.length, rec.length - rest);
        out[0] = (byte) (packed == null ? rec[0] & ~flag : rec[0] | flag);
        return out;
    }

    /**
     * why the record of a save cannot be used, or null when it is whole. A record that is cut, malformed or longer than its
     * fields would also shift everything after it in the login packet.
     */
    public static String problem(String hex) {
        try {
            byte[] rec = HexFormat.of().parseHex(hex);
            Integer end = parse(rec).end();
            return end == null ? "cut short or malformed" : end != rec.length ? (rec.length - end) + " B after its end" : null;
        } catch (IllegalArgumentException | PacketFormatException e) {
            return e.getMessage();
        }
    }

    /** a copy with this stack count (1 = no count field); everything else is kept. */
    public static byte[] withCount(byte[] rec, int count) {
        int to = objectOffset(rec);
        byte[] field = count == 1 ? new byte[0] : new PacketWriter(5).vint(count).toBytes();
        byte[] out = new byte[5 + field.length + rec.length - to];
        System.arraycopy(rec, 0, out, 0, 5);
        System.arraycopy(field, 0, out, 5, field.length);
        System.arraycopy(rec, to, out, 5 + field.length, rec.length - to);
        out[0] = (byte) (count == 1 ? rec[0] & ~2 : rec[0] | 2);
        return out;
    }

    /**
     * true when the record says more about a stack than item, count and expiry date: a flags word (bound, locked, times
     * unbound), a lock date, a serial, an equipment object or the 0x80 field. Such a stack keeps its record when the count changes.
     */
    public static boolean marked(byte[] rec) {
        return rec != null && rec.length > 0 && (rec[0] & 1) != 0 && ((rec[0] & (4 | 8 | 0x20 | 0x80)) != 0 || flagsWord(rec) != 0);
    }

    /** a copy with the durability field (sub 4) added to an equipment object that has none; a present one stays as it is. */
    public static byte[] withNewDurability(byte[] rec, int durability) {
        int[] at = editLayout(rec);
        int sub = sub(rec, at);
        return (sub & 4) != 0 ? rec : splice(rec, at[3], at[3], new PacketWriter(2).u16(durability).toBytes(), sub | 4, at[0]);
    }

    /** a copy of {@code rec} with a new durability. */
    public static byte[] withDurability(byte[] rec, int durability) {
        ItemRecord r = parse(rec);
        if (r.durabilityOffset < 0) {
            throw new IllegalArgumentException("record has no durability field");
        }
        byte[] out = rec.clone();
        out[r.durabilityOffset] = (byte) durability;
        out[r.durabilityOffset + 1] = (byte) (durability >> 8);
        return out;
    }
}
