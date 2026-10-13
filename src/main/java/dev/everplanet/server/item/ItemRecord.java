package dev.everplanet.server.item;

import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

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
