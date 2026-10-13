package dev.everplanet.server.protocol;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Little-endian reader over one message body.
 *
 * <p>Unsigned values: Java has no unsigned integer types, so u32 is returned as {@code long}
 * (0..2^32-1) and u8/u16 as {@code int}. Returning {@code int} for u32 would make values >= 0x80000000
 * negative and break comparisons with the Python reference.
 */
public final class PacketReader {

    private final byte[] data;
    private int pos;

    public PacketReader(byte[] data) {
        this(data, 0);
    }

    public PacketReader(byte[] data, int offset) {
        this.data = data;
        this.pos = offset;
    }

    /** reader positioned after the class hash of a message body. */
    public static PacketReader afterHash(byte[] body) {
        return new PacketReader(body, 4);
    }

    private void need(int n) {
        if (n < 0 || data.length - pos < n) {
            throw new PacketFormatException("short read: need " + n + " B at offset " + pos + ", have " + (data.length - pos));
        }
    }

    public int u8() {
        need(1);
        return data[pos++] & 0xff;
    }

    public int u16() {
        need(2);
        int v = (data[pos] & 0xff) | (data[pos + 1] & 0xff) << 8;
        pos += 2;
        return v;
    }

    public int i32() {
        need(4);
        int v = (data[pos] & 0xff) | (data[pos + 1] & 0xff) << 8 | (data[pos + 2] & 0xff) << 16 | (data[pos + 3] & 0xff) << 24;
        pos += 4;
        return v;
    }

    public long u32() {
        return Integer.toUnsignedLong(i32());
    }

    public long u64() {
        long lo = u32();
        long hi = u32();
        return hi << 32 | lo;
    }

    public float f32() {
        return Float.intBitsToFloat(i32());
    }

    /** wstr = u32 UTF-16 code unit count + UTF-16LE text. */
    public String wstr() {
        long count = u32();
        if (count > (data.length - pos) / 2) {
            throw new PacketFormatException("wstr length " + count + " exceeds the remaining " + (data.length - pos) + " B");
        }
        String s = new String(data, pos, (int) count * 2, StandardCharsets.UTF_16LE);
        pos += (int) count * 2;
        return s;
    }

    /**
     * Variable-length int (client ReadVarInt 0xadcae0). First byte: top 2 bits = size class, bit 5 = sign,
     * low 5 bits = value. Size 0: 5 bits; 1: + 8 bits; 2: + 16 bits; 3: a plain i32 follows.
     * Negative values store {@code -1 - v}.
     */
    public int vint() {
        int b0 = u8();
        int sizeClass = b0 >>> 6;
        if (sizeClass == 3) {
            return i32();
        }
        int v = b0 & 31;
        if (sizeClass == 1) {
            v |= u8() << 5;
        } else if (sizeClass == 2) {
            v |= u16() << 5;
        }
        return (b0 & 0x20) != 0 ? -1 - v : v;
    }

    public byte[] bytes(int n) {
        need(n);
        byte[] out = Arrays.copyOfRange(data, pos, pos + n);
        pos += n;
        return out;
    }

    public int position() {
        return pos;
    }

    public int remaining() {
        return data.length - pos;
    }
}
