package dev.everplanet.server.character;

import java.util.HexFormat;

/**
 * Character ids and create-request fields travel S-box encoded (T1 0x939300, table T1 0xe7b080 = K 0xe614c0):
 * {@code out[i] = SBOX[(byte[i] + i) & 0xff]} over the 4 little-endian bytes; a u8 is {@code SBOX[v]}.
 * CONFIRMED on 7/7 captured PqChaSelect / PqChaDelete pairs (reference account_store.py).
 */
public final class CharacterIdCodec {

    private static final byte[] SBOX = HexFormat.of().parseHex(
            "ba7c70892116b0bdb541a257ff20f5efac7fd454293c82aada4e9847cb5b5134"
            + "5c92f0ed563f77536a1e1805021f08fb94c161714bcdc48445375e27eab74af1"
            + "c909b386b14d69d7cec07e493aa435005932a86de2af6fa1eb9e1d10bcfae5ad"
            + "6c68d62d48d365abc675e04c06df2aca6644ddc8138e76fd0d39ee5011a70e93"
            + "5862f6f7e8259dd2960b4381a030903da35dd564d9b22b6742c50ce78db8f388"
            + "319c8fde83b4bb196b9b3bd074040ae9607228be2438037b8a85e3a6f9126ef8"
            + "ae5299334f55dc9a017ac72ef21b790f265f78978b95911cfc73f42c15d840e6"
            + "b91aec9f36075a23cfccdb8cc387e4173ea9c22f632280a57de1fe14d1b646bf");
    private static final int[] INVERSE = new int[256];

    static {
        if (SBOX.length != 256) {
            throw new ExceptionInInitializerError("S-box must have 256 entries");
        }
        for (int i = 0; i < 256; i++) {
            INVERSE[SBOX[i] & 0xff] = i;
        }
    }

    private CharacterIdCodec() {
    }

    public static byte[] encode(long value) {
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) {
            int b = (int) (value >>> (8 * i)) & 0xff;
            out[i] = SBOX[(b + i) & 0xff];
        }
        return out;
    }

    /** decodes 4 bytes at {@code offset} to the u32 value. */
    public static long decode(byte[] data, int offset) {
        long v = 0;
        for (int i = 0; i < 4; i++) {
            int b = (INVERSE[data[offset + i] & 0xff] - i) & 0xff;
            v |= (long) b << (8 * i);
        }
        return v;
    }

    /** a u8 field: {@code SBOX[v]} (one byte). */
    public static byte[] encodeU8(int v) {
        return new byte[] {SBOX[v & 0xff]};
    }

    public static int decodeU8(byte b) {
        return INVERSE[b & 0xff];
    }
}
