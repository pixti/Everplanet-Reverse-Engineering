package dev.everplanet.server.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PacketCodecTest {

    @Test
    void unsignedValuesSurviveARoundTrip() {
        byte[] b = new PacketWriter().u8(0xff).u16(0xfffe).u32(0xfffffffdL).u64(-1L).i32(-2).toBytes();
        assertEquals("ff" + "feff" + "fdffffff" + "ffffffffffffffff" + "feffffff", HexFormat.of().formatHex(b));
        PacketReader r = new PacketReader(b);
        assertEquals(0xff, r.u8());
        assertEquals(0xfffe, r.u16());
        assertEquals(0xfffffffdL, r.u32());          // > Integer.MAX_VALUE stays positive
        assertEquals(-1L, r.u64());
        assertEquals(-2, r.i32());
        assertEquals(0, r.remaining());
    }

    @Test
    void writerMasksLikePythonStructPack() {
        // Python: struct.pack('<I', v & 0xffffffff) - a negative int and its unsigned value give the same bytes
        assertArrayEquals(new PacketWriter().u32(0xffffffffL).toBytes(), new PacketWriter().i32(-1).toBytes());
        assertArrayEquals(new byte[] {0x34, 0x12}, new PacketWriter().u16(0x7771234).toBytes());
    }

    @Test
    void wstrIsUtf16LeWithCodeUnitCount() {
        byte[] b = new PacketWriter().wstr("에버A").toBytes();
        assertEquals("03000000d0c584bc4100", HexFormat.of().formatHex(b));
        assertEquals("에버A", new PacketReader(b).wstr());
    }

    @Test
    void vintMatchesPythonReference() {
        JsonNode vints = ReferenceData.golden().path("vint");
        assertEquals(14, vints.size());
        vints.properties().forEach((Map.Entry<String, JsonNode> e) -> {
            int v = Integer.parseInt(e.getKey());
            byte[] expected = HexFormat.of().parseHex(e.getValue().asText());
            assertArrayEquals(expected, new PacketWriter().vint(v).toBytes(), "encode " + v);
            assertEquals(v, new PacketReader(expected).vint(), "decode " + v);
        });
    }

    @Test
    void shortReadsThrowInsteadOfReadingGarbage() {
        assertThrows(PacketFormatException.class, () -> new PacketReader(new byte[3]).u32());
        assertThrows(PacketFormatException.class, () -> new PacketReader(new byte[1]).bytes(2));
        // wstr announcing more characters than the body holds (also huge u32 counts: no allocation attempt)
        assertThrows(PacketFormatException.class, () -> new PacketReader(new PacketWriter().u32(5).u16(0x41).toBytes()).wstr());
        assertThrows(PacketFormatException.class, () -> new PacketReader(new PacketWriter().u32(0xffffffffL).toBytes()).wstr());
    }
}
