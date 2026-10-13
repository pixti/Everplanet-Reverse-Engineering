package dev.everplanet.server.protocol;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * TCP framing in plaintext mode (connection key K = 0): {@code u32 body length (LE) + body}.
 *
 * <p>The server always sends PcFirstMessage with keyA == keyB, so the client derives K = 0 and never
 * encrypts (client TcpCom 0xbe7f90 / 0xbe7cb0; CONFIRMED with the T1 and Korean clients against the
 * Python server). The encrypted form (K != 0) is therefore not implemented.
 *
 * <p>Why a blocking reader: every connection runs on its own (virtual) thread, so "read exactly n bytes"
 * is {@link InputStream#readNBytes(int)} - TCP segments that split or merge frames need no extra
 * buffering code.
 */
public final class Frames {

    /** largest accepted body (Python reference: recv_frame raises above 0x100000). */
    public static final int MAX_BODY = 0x100000;

    private Frames() {
    }

    public static byte[] encode(byte[] body) {
        return new PacketWriter(body.length + 4).u32(body.length).bytes(body).toBytes();
    }

    /**
     * Next frame body from the stream.
     *
     * @return the body, or {@code null} when the peer closed the connection exactly at a frame boundary
     * @throws EOFException           the peer closed in the middle of a frame
     * @throws FrameTooLargeException the length field exceeds {@link #MAX_BODY} (garbage / not plaintext mode)
     */
    public static byte[] read(InputStream in) throws IOException {
        byte[] header = in.readNBytes(4);
        if (header.length == 0) {
            return null;
        }
        if (header.length < 4) {
            throw new EOFException("connection closed inside a frame header (" + header.length + " of 4 B)");
        }
        long n = new PacketReader(header).u32();
        if (n > MAX_BODY) {
            throw new FrameTooLargeException(n);
        }
        byte[] body = in.readNBytes((int) n);
        if (body.length < n) {
            throw new EOFException("connection closed inside a frame body (" + body.length + " of " + n + " B)");
        }
        return body;
    }

    /** length field larger than {@link #MAX_BODY}: the stream cannot be resynchronized, the connection is closed. */
    public static final class FrameTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        public FrameTooLargeException(long length) {
            super("frame too big (" + length + " B) - client not in plaintext mode?");
        }
    }
}
