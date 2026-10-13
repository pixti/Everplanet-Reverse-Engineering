package dev.everplanet.server.protocol;

import dev.everplanet.server.ReferenceData;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FramesTest {

    /** delivers at most one byte per read call - the worst TCP segmentation. */
    private static InputStream oneByteAtATime(byte[] data) {
        return new FilterInputStream(new ByteArrayInputStream(data)) {
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return super.read(b, off, Math.min(len, 1));
            }
        };
    }

    @Test
    void encodeMatchesPythonFrame() {
        byte[] body = LoginMessages.prSyncTick(1, 2);
        assertArrayEquals(ReferenceData.goldenMessage("frame_prSyncTick"), Frames.encode(body));
    }

    @Test
    void framesSplitIntoSingleBytesAreReassembled() throws IOException {
        byte[] a = LoginMessages.pcFirstMessage(209);
        byte[] b = LoginMessages.prSyncTick(7, 8);
        InputStream in = oneByteAtATime(concat(Frames.encode(a), Frames.encode(b)));
        assertArrayEquals(a, Frames.read(in));
        assertArrayEquals(b, Frames.read(in));
        assertNull(Frames.read(in));                   // clean end at a frame boundary
    }

    @Test
    void severalFramesInOneSegment() throws IOException {
        byte[] stream = concat(Frames.encode(new byte[] {1, 2, 3, 4}), Frames.encode(new byte[0]), Frames.encode(new byte[] {9, 9, 9, 9, 9}));
        InputStream in = new ByteArrayInputStream(stream);
        assertArrayEquals(new byte[] {1, 2, 3, 4}, Frames.read(in));
        assertEquals(0, Frames.read(in).length);       // empty body is a frame; the connection decides what to do
        assertArrayEquals(new byte[] {9, 9, 9, 9, 9}, Frames.read(in));
        assertNull(Frames.read(in));
    }

    @Test
    void truncatedStreamIsAnError() {
        byte[] full = Frames.encode(new byte[] {1, 2, 3, 4, 5, 6});
        assertThrows(EOFException.class, () -> Frames.read(new ByteArrayInputStream(Arrays.copyOf(full, 2))));
        assertThrows(EOFException.class, () -> Frames.read(new ByteArrayInputStream(Arrays.copyOf(full, 7))));
    }

    @Test
    void oversizedLengthIsRejectedBeforeAllocating() throws IOException {
        byte[] max = new PacketWriter().u32(Frames.MAX_BODY).toBytes();
        assertThrows(EOFException.class, () -> Frames.read(new ByteArrayInputStream(max)));      // allowed size, missing body
        byte[] over = new PacketWriter().u32(Frames.MAX_BODY + 1L).toBytes();
        assertThrows(Frames.FrameTooLargeException.class, () -> Frames.read(new ByteArrayInputStream(over)));
        byte[] negative = new PacketWriter().u32(0xffffffffL).toBytes();                       // u32, not -1
        assertThrows(Frames.FrameTooLargeException.class, () -> Frames.read(new ByteArrayInputStream(negative)));
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }
}
