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
        // server-counted kinds: the official T1 day-2 session updated these together
        assertEquals(List.of(16090002L, 16090003L, 16090011L, 16090012L, 16090032L, 16110041L, 16130028L),
                d.missionsOfKind(AchievementHandlers.QUEST_COMPLETE_COUNT).stream()
                        .filter(m -> m.stats().equals(List.of(new AchievementData.Stat("questCompleteCount", 0))))
                        .map(AchievementData.MissionDef::achv).filter(a -> List.of(16090002L, 16090003L, 16090011L, 16090012L, 16090032L,
                                16110041L, 16130028L).contains(a)).sorted().toList());
        assertTrue(d.missionsOfKind(AchievementHandlers.HUNT).contains(new AchievementData.MissionDef(16030003, 2, 2,
                List.of(new AchievementData.Stat("hunt", 3010009)), null, 5L)));
        assertTrue(d.missionsOfKind(AchievementHandlers.EMOTION).stream().anyMatch(m -> m.achv() == 16120002 && m.stats().size() == 8));
    }

    /** emotion 1 -> 16120002 '8 emotions' mission 0 = 1 (T3 1/1); PqAchvInit: PrAchvInit, the T1 watch list, the counted value. */
    @Test
    void countedAchievementSession() throws IOException {
        var cfg = TestServers.config(saves);
        cfg.game.importSaves = ReferenceData.require("tools/local_server/saves");
        try (GameServer server = GameServer.start(cfg.build()); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            List<String> got = c.exchange(PacketWriter.message("PuChaEmotion").u32(1).toBytes()).stream().map(AchievementHandlersTest::hex).toList();
            String want = hex(AchievementHandlers.update(16120002, 0, 1));
            assertTrue(got.contains(want), "emotion counted: " + got);
            List<String> init = c.exchange(PacketWriter.message("PqAchvInit").toBytes()).stream().map(AchievementHandlersTest::hex).toList();
            assertTrue(init.indexOf(want) > 0, "PrAchvInit first, then the counted value: " + init);
            // T1 watch list: client-judged chain heads with value 0 (T1 98 of the 102 heads)
            assertTrue(init.contains(hex(AchievementHandlers.update(16020001, 0, 0))), "15레벨 달성 head");
            assertTrue(init.contains(hex(AchievementHandlers.update(16100006, 0, 0))), "mapOpen head");
            assertTrue(!init.contains(hex(AchievementHandlers.update(16020002, 0, 0))), "not a head");
            assertEquals(102, init.stream().filter(h -> h.endsWith("0000000000000000")).count(), "102 heads with value 0");
        }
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
