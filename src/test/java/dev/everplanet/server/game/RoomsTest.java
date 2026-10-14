package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.room.RoomData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** rooms (좀비 모드) against the T3 2nd capture 2666 .. 3054. */
class RoomsTest {

    @TempDir
    Path saves;

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    @Test
    void answersMatchT3() {
        assertEquals("5a72f02800000000000000000300020000000000010000000000000000000000", hex(Rooms.enterArchive()));
        assertEquals("5a72f02800000000000000000000060000000000010000000101", hex(Rooms.stateArchive(1)));
        assertEquals("5a72f02800000000000000000000060000000000420000000101", hex(Rooms.stateArchive(0x42)));
        assertEquals("8e9a610c01000000010000000100000003000000acc0e5b0bcaf0a0000000000000000000000000000", hex(Rooms.playerList("사냥꾼", 10)));
        assertEquals("8e9a610c01000000010000000100000003000000acc0e5b0bcaf070000000000000000000000000000", hex(Rooms.playerList("사냥꾼", 7)));
        assertEquals("c4af602c0100000003000000acc0e5b0bcaf0a0000000000010000000000000000", hex(Rooms.playerChanged("사냥꾼", 10, true)));
    }

    @Test
    void stagesFromRdZombieTable() {
        RoomData d = new RoomData(new DataRoot(ReferenceData.root()));
        ReferenceData.require("extracted/official/GameDb/@kr/RdZombieTable.bml.xml");
        assertEquals(6, d.stages(1).size());
        // T3 positions: entry = stage 1 '#start', PdRoomChangeMap 2 / 3 / 6 = their '#start'
        assertEquals("7dd60c2b0500000001000000010000000000000002000000b84f0a42a81d274200000000", hex(Rooms.changeMap(1, 2, d.stage(1, 2).start())));
        assertEquals("7dd60c2b05000000010000000100000000000000030000005edd6c426463584200000000", hex(Rooms.changeMap(1, 3, d.stage(1, 3).start())));
        assertEquals("7dd60c2b050000000100000001000000000000000600000004ed15429fd1094200000000", hex(Rooms.changeMap(1, 6, d.stage(1, 6).start())));
        assertEquals((float) 60.07776, (float) d.stage(1, 1).start()[0]);
    }

    @Test
    void enterChangeLeaveSession() throws IOException {
        var cfg = TestServers.config(saves);
        cfg.game.importSaves = ReferenceData.require("tools/local_server/saves");
        try (GameServer server = GameServer.start(cfg.build()); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            List<String> in = c.exchange(HexFormat.of().parseHex(
                    "0e06713c01000000000000000f0000001cc800b35cb820005cd5200088bc200080b144c52000f4bc44c594c621000000000001000000"))
                    .stream().map(RoomsTest::hex).toList();
            assertEquals("f39d35620400000001000000", in.get(0));
            assertTrue(in.get(2).startsWith("057a6e6b050000000100000001000000000000000101c000"), in.get(2));
            List<String> ack = c.exchange(HexFormat.of().parseHex("d596d62c05000000010000000100000000000000")).stream().map(RoomsTest::hex).toList();
            assertTrue(ack.get(0).startsWith("8e9a610c010000000100000001000000"), ack.toString());
            List<String> ch = c.exchange(HexFormat.of().parseHex("9169bc7a02000000")).stream().map(RoomsTest::hex).toList();
            assertEquals("7dd60c2b0500000001000000010000000000000002000000b84f0a42a81d274200000000", ch.get(1));
            assertEquals(3, c.exchange(HexFormat.of().parseHex("dddb5b2b0500000001000000010000000000000002000000")).size());
            List<String> out = c.exchange(HexFormat.of().parseHex("ede64767")).stream().map(RoomsTest::hex).toList();
            assertEquals("ab76e91601000000ffffffff", out.get(1));
            assertTrue(out.get(2).startsWith("057a6e6b"), "back to the map: " + out);
        }
    }
}
