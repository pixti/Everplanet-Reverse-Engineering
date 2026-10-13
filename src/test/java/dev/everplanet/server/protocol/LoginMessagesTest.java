package dev.everplanet.server.protocol;

import dev.everplanet.server.ReferenceData;
import org.junit.jupiter.api.Test;

import static dev.everplanet.server.ReferenceData.goldenMessage;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** byte equality with the Python builders for the same inputs (golden values: EverPlanet tools/java_golden_export.py). */
class LoginMessagesTest {

    private static final byte[] TOKEN = new byte[32];

    static {
        for (int i = 0; i < 32; i++) {
            TOKEN[i] = (byte) i;
        }
    }

    @Test
    void pcFirstMessage() {
        assertArrayEquals(goldenMessage("pcFirstMessage_209"), LoginMessages.pcFirstMessage(209));
        assertArrayEquals(goldenMessage("pcFirstMessage_118"), LoginMessages.pcFirstMessage(118));
    }

    @Test
    void prSyncTickEchoesTheClientTick() {
        // these inputs are a real T1 exchange: the golden bytes equal the captured server answer
        assertArrayEquals(goldenMessage("prSyncTick_0d46e6fe_635ba5e1"), LoginMessages.prSyncTick(0x0d46e6feL, 0x635ba5e1L));
        byte[] pq = new PacketWriter().u32(ClassHash.of("PqSyncTick")).u32(0x0d46e6feL).toBytes();
        assertEquals(0x0d46e6feL, LoginMessages.syncTickClientTick(pq));
        assertEquals(0, LoginMessages.syncTickClientTick(new byte[4]));
    }

    @Test
    void addressesAndTokens() {
        assertArrayEquals(goldenMessage("prWorldSelectT1_127.0.0.1_3392_token0to31"), LoginMessages.prWorldSelect("127.0.0.1", 3392, TOKEN));
        assertArrayEquals(goldenMessage("pdChaMoveServer_127.0.0.1_3392_token0to31"), LoginMessages.pdChaMoveServer("127.0.0.1", 3392, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> LoginMessages.prWorldSelect("localhost", 3392, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> LoginMessages.prWorldSelect("127.0.0.256", 3392, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> LoginMessages.pdChaMoveServer("127.0.0.1", 3392, new byte[31]));
    }

    @Test
    void capturedPrWorldSelectDecodesToTheT1Address() throws Exception {
        // T1-1 c0 PrWorldSelect: the real server pointed the client at its own IP:3392
        var fixture = dev.everplanet.server.fixture.CaptureFixture.load(ReferenceData.require("tools/local_server/fixtures/T1-1.json"));
        PacketReader r = PacketReader.afterHash(fixture.s2c(0, "PrWorldSelect", 0));
        assertEquals(0, r.i32());
        r.bytes(4);                                     // ip (not asserted: real server address)
        assertEquals(3392, r.u16());
        assertEquals(0, r.u16());
        assertEquals(1, r.u8());
        assertEquals(32, r.u32());
        r.bytes(32);
        assertEquals(0, r.remaining());
    }
}
