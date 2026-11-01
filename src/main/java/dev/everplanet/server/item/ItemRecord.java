package dev.everplanet.server.item;

import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Parsed item record - the record of PrChaSelect, inventory entries kind 3 / 7 and saves (client reader 0xa24f30).
 *
 * <pre>
 * [u8 flags] 1: [u32 item]  2: [vint count] (else 1)  4: equipment object  8: [u64 serial]
 *            0x10: [u16][u16]  0x20: [4 B]  0x40: [4 B]  0x80: [vint]
 * equipment object: [u16 sub] 1: [u32 preset]  2: [u8]  4: [i16 durability]  8: [u8]  0x10: [u8]
 *            0x20: variable  0x40: sockets [u8][u8 n] n x [u8 idx][u32 gem]  0x80: [u32 +0x3c]  0x100/0x200/0x400: variable
 * </pre>
 * Durability follows only fixed-size fields, so it can be located and patched in any record. Fields after a
 * variable-size part (sub 0x20 / 0x100..0x400) are unknown: {@code gems} / {@code end} are then null.
 *
 * @param durabilityOffset byte offset of the i16 durability, or -1
 * @param gems             socket gem items, or null when they cannot be located
 * @param end              record length, or null when a variable-size field is present
 */
public record ItemRecord(int flags, Long item, int count, Integer sub, Integer durability, int durabilityOffset,
                         Long preset, List<Long> gems, Long x3c, Integer end) {

    /** parses the record at the start of {@code rec} (the array may continue past it). */
    public static ItemRecord parse(byte[] rec) {
        PacketReader r = new PacketReader(rec);
        int flags = r.u8();
        Long item = null;
        int count = 1;
        if ((flags & 1) != 0) {
            item = r.u32();
        }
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
        if ((sub & 0x20) != 0) {
            return new ItemRecord(flags, item, count, sub, dur, durOff, preset, null, null, null);
        }
        List<Long> gems = new ArrayList<>();
        if ((sub & 0x40) != 0) {
            r.u8();
            int n = r.u8();
            for (int i = 0; i < n; i++) {
                r.u8();
                gems.add(r.u32());
            }
        }
        long x3c = (sub & 0x80) != 0 ? r.u32() : 0;
        Integer end = (sub & 0x700) == 0 ? tail(rec, r.position(), flags) : null;
        return new ItemRecord(flags, item, count, sub, dur, durOff, preset, List.copyOf(gems), x3c, end);
    }

    /** end of the record after the equipment object: serial 8, [u16][u16], 4 B, 4 B, vint. */
    private static int tail(byte[] rec, int p, int flags) {
        p += ((flags & 8) != 0 ? 8 : 0) + ((flags & 0x10) != 0 ? 4 : 0) + ((flags & 0x20) != 0 ? 4 : 0) + ((flags & 0x40) != 0 ? 4 : 0);
        return (flags & 0x80) != 0 ? p + vintLength(rec[p]) : p;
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

    /**
     * byte offsets inside the equipment object: [0] = sub word, then the start of the fields 1, 2, 4, 8, 0x10 and
     * 0x40, and [7] = the end of the socket field (positions of absent fields = where they would be inserted). Null
     * when the record has no equipment object or a variable-size field (sub 0x20) comes before the sockets.
     */
    private static int[] layout(byte[] rec) {
        PacketReader r = new PacketReader(rec);
        int flags = r.u8();
        if ((flags & 1) != 0) {
            r.u32();
        }
        if ((flags & 2) != 0) {
            r.vint();
        }
        if ((flags & 4) == 0) {
            return null;
        }
        int[] at = new int[8];
        at[0] = r.position();
        int sub = r.u16();
        int[] sizes = {4, 1, 2, 1, 1};
        int[] bits = {1, 2, 4, 8, 0x10};
        int p = r.position();
        for (int i = 0; i < bits.length; i++) {
            at[i + 1] = p;
            if ((sub & bits[i]) != 0) {
                p += sizes[i];
            }
        }
        if ((sub & 0x20) != 0) {
            return null;
        }
        at[6] = p;
        if ((sub & 0x40) != 0) {
            int n = rec[p + 1] & 0xff;
            p += 2 + 5 * n;
        }
        at[7] = p;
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
        int[] at = layout(rec);
        if (at == null || (sub(rec, at) & 8) == 0) {
            return 0;
        }
        return rec[at[4]] & 0xff;
    }

    /** a copy with a new enhancement level (the sub 0x08 byte is added when absent). */
    public static byte[] withEnhanceLevel(byte[] rec, int level) {
        int[] at = layout(rec);
        if (at == null) {
            throw new IllegalArgumentException("not an equipment record with a fixed layout");
        }
        int sub = sub(rec, at);
        if ((sub & 8) != 0) {
            byte[] out = rec.clone();
            out[at[4]] = (byte) level;
            return out;
        }
        return splice(rec, at[4], at[4], new byte[] {(byte) level}, sub | 8, at[0]);
    }

    /** the socket field, or null when the item is not identified (no sub 0x40) or the layout is unknown. */
    public static Sockets sockets(byte[] rec) {
        int[] at = layout(rec);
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

    /** true when the record layout can take enhancement / socket edits. */
    public static boolean editable(byte[] rec) {
        return layout(rec) != null;
    }

    /** a copy with this socket field ([u8 header][u8 n] n x [u8 index][u32 gem]); added when absent. */
    public static byte[] withSockets(byte[] rec, Sockets s) {
        int[] at = layout(rec);
        if (at == null) {
            throw new IllegalArgumentException("not an equipment record with a fixed layout");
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
        int[] at = layout(rec);
        if (at == null || (sub(rec, at) & 0x10) == 0) {
            return -1;
        }
        return rec[at[5]];
    }

    /** a copy with this safety count (the sub 0x10 byte added when absent). */
    public static byte[] withSafetyCount(byte[] rec, int count) {
        int[] at = layout(rec);
        if (at == null) {
            throw new IllegalArgumentException("not an equipment record with a fixed layout");
        }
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
        int[] at = layout(rec);
        if (at == null || (sub(rec, at) & 0x80) == 0) {
            return 0;
        }
        return new PacketReader(rec, at[7]).u32();
    }

    /** a copy enchanted with this scroll item (sub 0x80 field added or replaced). */
    public static byte[] withEnchantment(byte[] rec, long scroll) {
        int[] at = layout(rec);
        if (at == null) {
            throw new IllegalArgumentException("not an equipment record with a fixed layout");
        }
        int sub = sub(rec, at);
        byte[] field = new PacketWriter(4).u32(scroll).toBytes();
        return splice(rec, at[7], at[7] + ((sub & 0x80) != 0 ? 4 : 0), field, sub | 0x80, at[0]);
    }

    /** a copy without the socket field (sub 0x40) and the safety count (sub 0x10): an unidentified record again. */
    public static byte[] withoutIdentification(byte[] rec) {
        int[] at = layout(rec);
        if (at == null) {
            throw new IllegalArgumentException("not an equipment record with a fixed layout");
        }
        int sub = sub(rec, at);
        byte[] out = (sub & 0x40) != 0 ? splice(rec, at[6], at[7], new byte[0], sub & ~0x40, at[0]) : rec;
        int[] at2 = layout(out);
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
        int flags = rec[0] & 0xff;
        if ((flags & 4) != 0) {
            return rec;
        }
        int p = 1 + ((flags & 1) != 0 ? 4 : 0);
        if ((flags & 2) != 0) {
            p += vintLength(rec[p]);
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
        int flags = rec[0] & 0xff;
        if ((flags & 4) != 0) {
            return withSockets(rec, new Sockets(STONE_SOCKET_HEADER, List.of(stone)));
        }
        int p = 1 + ((flags & 1) != 0 ? 4 : 0);
        if ((flags & 2) != 0) {
            p += vintLength(rec[p]);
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

    /** byte offset where the 0x10 field is (or would be inserted): after the equipment object and the serial; -1 = unknown. */
    private static int expiryOffset(byte[] rec) {
        PacketReader r = new PacketReader(rec);
        int flags = r.u8();
        if ((flags & 1) != 0) {
            r.u32();
        }
        if ((flags & 2) != 0) {
            r.vint();
        }
        int p = r.position();
        if ((flags & 4) != 0) {
            int[] at = layout(rec);
            if (at == null) {
                return -1;
            }
            int sub = sub(rec, at);
            if ((sub & 0x700) != 0) {
                return -1;
            }
            p = at[7] + ((sub & 0x80) != 0 ? 4 : 0);
        }
        return p + ((flags & 8) != 0 ? 8 : 0);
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
