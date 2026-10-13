package dev.everplanet.server.protocol;

import java.nio.charset.StandardCharsets;

/**
 * Message class id: every message body starts with a u32 hash of its class name.
 *
 * <p>Original algorithm (client class registry, T1 0xae8739): {@code h = h * 0x1003f + ch} over the name bytes,
 * where each byte is a <em>signed</em> char, then {@code & 0x7fffffff}, and 0 becomes 1.
 *
 * <p>Java note: {@code int} arithmetic wraps modulo 2^32 exactly like the Python reference's
 * {@code & 0xffffffff}, and Java's {@code byte} is already signed (-128..127), which is what the
 * client's {@code char} is - so no masking is needed inside the loop.
 */
public final class ClassHash {

    private ClassHash() {
    }

    public static int of(String className) {
        int h = 0;
        for (byte b : className.getBytes(StandardCharsets.ISO_8859_1)) {
            h = h * 0x1003f + b;
        }
        h &= 0x7fffffff;
        return h == 0 ? 1 : h;
    }

    /** the class hash at the start of a message body (u32 little endian). */
    public static int ofBody(byte[] body) {
        if (body.length < 4) {
            throw new PacketFormatException("message body shorter than its class hash: " + body.length + " B");
        }
        return (body[0] & 0xff) | (body[1] & 0xff) << 8 | (body[2] & 0xff) << 16 | (body[3] & 0xff) << 24;
    }
}
