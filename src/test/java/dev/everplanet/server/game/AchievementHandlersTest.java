package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.achievement.AchievementData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** achievements against the T3 2nd capture: answer bytes, AchvTable reading, a socket session on the saved character 899. */
class AchievementHandlersTest {

    @TempDir
    Path saves;

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    @Test
    void answersMatchT3() {
        assertEquals("ff4b83182172f400000000000f000000", hex(AchievementHandlers.update(0xf47221, 0, 15)));
        assertEquals("ff4b83182272f4000000000011000000", hex(AchievementHandlers.update(0xf47222, 0, 17)));
        assertEquals("60f6100e2172f4000000000000000000000000000000000000000000", hex(AchievementHandlers.rewardAnswer(0xf47221, List.of())));
    }

    @Test
    void achvTable() {
        ReferenceData.require("analysis/dttb-json/AchvTable.json");
        AchievementData d = new AchievementData(new DataRoot(ReferenceData.root()));
        assertEquals(new AchievementData.Mission("level", 15), d.mission(16020001));
        assertEquals(new AchievementData.Mission(null, 1000000), d.mission(16050002));
        assertEquals(new AchievementData.Mission("hunt", 8), d.mission(16110006));
        assertEquals(List.of(new AchievementData.Reward(203065030, 1), new AchievementData.Reward(203020003, 20),
                new AchievementData.Reward(203021003, 20)), d.rewards(16020001));
        assertTrue(d.next(16020001).contains(16020002L));
    }

    /** T3 requests on the saved L48 character: the level mission reports the current level, the reward comes once. */
    @Test
    void levelAchievementSession() throws IOException {
        var cfg = TestServers.config(saves);
        cfg.game.importSaves = ReferenceData.require("tools/local_server/saves");
        cfg.game.save = true;
        try (GameServer server = GameServer.start(cfg.build()); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            List<byte[]> got = c.exchange(HexFormat.of().parseHex("bd25af562172f40000000000"));      // T3 PuAchvCompleteStMission
            assertEquals(List.of(hex(AchievementHandlers.update(0xf47221, 0, 48))), got.stream().map(AchievementHandlersTest::hex).toList());
            List<byte[]> reward = c.exchange(HexFormat.of().parseHex("217268132172f400"));              // T3 PqAchvReceiveReward
            assertTrue(hex(reward.get(0)).startsWith("60f6100e2172f40000000000"), "reward answer first");
            assertTrue(reward.stream().anyMatch(b -> hex(b).equals(hex(AchievementHandlers.update(0xf47222, 0, 48)))), "the next of the chain pushed");
            assertEquals(0, c.exchange(HexFormat.of().parseHex("217268132172f400")).size(), "a second claim is not answered");
        }
    }
}
