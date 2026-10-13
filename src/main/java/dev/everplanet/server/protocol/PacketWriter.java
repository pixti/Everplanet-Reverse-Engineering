package dev.everplanet.server.protocol;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Little-endian message builder. Values are cut to their wire width like the Python reference
 * ({@code struct.pack('<I', v & 0xffffffff)}), so a {@code long} u32 and a negative {@code int} with the
 * same low 32 bits produce the same 4 bytes.
 *
 * <p>Methods return {@code this} so a builder reads like the message layout:
 * {@code PacketWriter.message("PrSyncTick").u32(clientTick).u32(serverTick).toBytes()}.
 */
public final class PacketWriter {

    private byte[] buf;
    private int len;

    public PacketWriter() {
        this(64);
    }

    public PacketWriter(int capacity) {
        buf = new byte[Math.max(16, capacity)];
    }

    /** a new body starting with the class hash of {@code className}. */
    public static PacketWriter message(String className) {
        return new PacketWriter().u32(ClassHash.of(className));
    }

    private void ensure(int n) {
        if (len + n > buf.length) {
            buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + n));
        }
    }

    public PacketWriter u8(int v) {
        ensure(1);
        buf[len++] = (byte) v;
        return this;
    }

    public PacketWriter u16(int v) {
        ensure(2);
        buf[len++] = (byte) v;
        buf[len++] = (byte) (v >>> 8);
        return this;
    }

    public PacketWriter u32(long v) {
        ensure(4);
        buf[len++] = (byte) v;
        buf[len++] = (byte) (v >>> 8);
        buf[len++] = (byte) (v >>> 16);
        buf[len++] = (byte) (v >>> 24);
        return this;
    }

    public PacketWriter i32(int v) {
        return u32(v);
    }

    public PacketWriter u64(long v) {
        return u32(v).u32(v >>> 32);
    }

    public PacketWriter f32(float v) {
        return u32(Float.floatToRawIntBits(v));
    }

    public PacketWriter wstr(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_16LE);
        return u32(b.length / 2L).bytes(b);
    }

    /** encoder of {@link PacketReader#vint()} (Python reference: messages.vint). */
    public PacketWriter vint(int v) {
        boolean neg = v < 0;
        int w = neg ? -1 - v : v;
        int sign = neg ? 0x20 : 0;
        if (w < 32) {
            return u8(w | sign);
        }
        if (w < 32 << 8) {
            return u8(0x40 | sign | (w & 31)).u8(w >>> 5);
        }
        if (w < 32 << 16) {
            return u8(0x80 | sign | (w & 31)).u16(w >>> 5);
        }
        return u8(0xc0).i32(v);
    }

    public PacketWriter bytes(byte[] b) {
        ensure(b.length);
        System.arraycopy(b, 0, buf, len, b.length);
        len += b.length;
        return this;
    }

    public PacketWriter zeros(int n) {
        ensure(n);
        Arrays.fill(buf, len, len + n, (byte) 0);
        len += n;
        return this;
    }

    public int length() {
        return len;
    }

    public byte[] toBytes() {
        return Arrays.copyOf(buf, len);
    }
}
