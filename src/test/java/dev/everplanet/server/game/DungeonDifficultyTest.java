package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.dungeon.DungeonData;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.skill.SkillData;
import dev.everplanet.server.world.WorldMessages;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** dungeon difficulty: GameConstDb rates, DunNormalTable difficulties, the chosen difficulty's monster HP (WORK.md 4.83). */
class DungeonDifficultyTest {

    @TempDir
    Path saves;

    @Test
    void entryRules() {
        DungeonData d = new DungeonData(new DataRoot(ReferenceData.root()));
        DungeonData.Entry wonder = d.entry(42);
        assertEquals(60, wonder.minLevel());
        assertEquals(203054001L, wonder.ticket());
        assertTrue(wonder.free().contains(4), "difficulty 4: isNoCountNoTicket");
        assertEquals(1, d.entry(45).perDay(), "검은 궁전 once a day");
        assertEquals(7L, d.entry(8).required(), "용암 동굴 after dungeon 7");
    }

    @Test
    void ratesAndTables() {
        DataRoot root = new DataRoot(ReferenceData.root());
        CombatData c = new CombatData(root, new SkillData(root));
        assertEquals(1.0, c.dungeonMod("xp", 0, false), "outside dungeons");
        assertEquals(2.0, c.dungeonMod("xp", 1, false), "T1 i1 / i2 kills: base = 2 x the field formula");
        assertEquals(7.5, c.dungeonMod("xp", 1, true));
        assertEquals(10.0, c.dungeonMod("hp", 4, true), "no raid rate for hp");
        assertEquals(1.3, c.dungeonMod("damage", 2, false));
        assertEquals(1.125, c.dungeonMod("money", 2, false));
        DungeonData d = new DungeonData(root);
        assertEquals(Set.of(1), d.difficulties(1));
        assertTrue(d.difficulties(3).containsAll(List.of(1, 2)));
        assertTrue(d.raid(42), "원더랜드");
        assertFalse(d.raid(3));
        assertEquals(76, d.reward(3, 2).moneyMin(), "화살가시 둥지 difficulty 2 reward");
        assertEquals(28, d.reward(3, 1).moneyMin());
        assertEquals(28, d.reward(3, 9).moneyMin(), "unknown difficulty -> 1");
        assertEquals(List.of(new DungeonData.WorldDrop(9, 1.0, "treasureHighClass")), d.reward(1, 1).worldDrops(), "지붕 없는 동굴 chest");
        assertEquals("n1:7", d.entrance(1));
    }

    private static List<WorldMessages.MonsterAppear> enter(TestClient c, int flag) throws IOException {
        List<byte[]> mz = c.exchange(PacketWriter.message("PuEnterDungeon").u32(0).u32(3).u32(flag).toBytes());
        assertTrue(mz.stream().anyMatch(f -> ClassHash.ofBody(f) == ClassHash.of("PdChaMoveZone")), "dungeon 3 entered");
        return c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(2).toBytes()).stream()
                .filter(f -> ClassHash.ofBody(f) == ClassHash.of("PcMonsterAppear")).map(WorldMessages::parseMonsterAppear).toList();
    }

    @Test
    void chosenDifficultyScalesMonsterHp() throws IOException {
        DataRoot root = new DataRoot(ReferenceData.root());
        CombatData combat = new CombatData(root, new SkillData(root));
        // the template character is L1 (dungeon 3 needs 10): the saved character 899 (L48)
        dev.everplanet.server.config.ServerConfig.Builder cfg = TestServers.config(saves);
        cfg.game.importSaves = ReferenceData.require("tools/local_server/saves");
        cfg.game.save = true;            // reads the copied saves (writes go to the temp folder)
        try (GameServer server = GameServer.start(cfg.build()); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            // a dungeon without maps: PdEnterDungeon [21 zoneEnterNotExist][dungeon][0] (the client's moving flag is cleared)
            List<byte[]> no = c.exchange(PacketWriter.message("PuEnterDungeon").u32(0).u32(9999).u32(1).toBytes());
            assertEquals(java.util.HexFormat.of().formatHex(PacketWriter.message("PdEnterDungeon").u32(21).u32(9999).u32(0).toBytes()),
                    java.util.HexFormat.of().formatHex(no.get(0)));
            // 이타카 10레벨 영웅 수련장 (50) needs the ticket 203054012: 341
            assertEquals(java.util.HexFormat.of().formatHex(PacketWriter.message("PdEnterDungeon").u32(341).u32(50).u32(0).toBytes()),
                    java.util.HexFormat.of().formatHex(c.exchange(PacketWriter.message("PuEnterDungeon").u32(0).u32(50).u32(1).toBytes()).get(0)));
            for (int flag : new int[] {1, 2}) {
                List<WorldMessages.MonsterAppear> ms = enter(c, flag);
                assertFalse(ms.isEmpty(), "monsters of dungeon 3");
                for (WorldMessages.MonsterAppear m : ms) {
                    Integer base = combat.monsterMaxHp(m.monster(), m.level(), m.rank());
                    assertEquals(Math.round(base * (flag == 2 ? 2.0 : 1.0)), m.hp(), "monster " + m.monster() + " rank " + m.rank() + " flag " + flag);
                }
            }
        }
    }
}
