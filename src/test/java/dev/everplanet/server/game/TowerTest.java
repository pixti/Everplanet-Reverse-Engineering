package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.dungeon.TowerData;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.MoveZone;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.world.World;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.has;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static dev.everplanet.server.game.GameScenario.u32;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 시련의 탑 (WORK.md 4.108; K GameDb DunTowerTable + K messages, flow GUESS): the table data, the entry rules (codes of
 * the K table), the layer start from the layer 1 NPC dialog (PiTriggerEvent [3]), reward / exit before a result and the
 * death without penalty. Kills, layer moves, the 60 s time limit and the result need combat or a clock seam - not here.
 */
class TowerTest {

    private static final long TOWER = 38;
    private static final long TICKET = 206090003L;
    private static final long SHADOW_NPC = 4081004L;      // 검은 코어의 그림자 (layer 1, b11 start -> run1)

    @TempDir
    Path saves;

    @Test
    @DisplayName("[K GameDb DunTowerTable data] tower 38: level 60, ticket, 4 a day, n8:1, 25 layers, spawns / times / rewards")
    void towerData() {
        ReferenceData.require("extracted/official/GameDb/@kr/DunTowerTable.bml.xml");
        TowerData d = new TowerData(new DataRoot(ReferenceData.root()));
        TowerData.Tower t = d.tower(TOWER);
        assertNotNull(t);
        assertEquals("의지와 시련의 탑", t.name());
        assertEquals(60, t.minLevel());
        assertEquals(TICKET, t.ticket());
        assertEquals(4, t.perDay());
        assertEquals("n8:1", t.entrance());
        assertEquals(25, t.layers().size());
        assertNull(t.layer(0));
        assertNull(t.layer(26));
        TowerData.Layer l1 = t.layer(1);
        assertEquals(9, l1.spawns().size());
        assertEquals(new TowerData.Spawn(6081002, 3086001, 60, "normal", 1051117L), l1.spawns().get(0));
        assertEquals(60000, l1.playTimeMs());
        assertEquals(0, l1.autoTransferMs());
        for (int n : new int[] {5, 10, 15, 20}) {
            assertEquals(120000, t.layer(n).playTimeMs(), "layer " + n);
            assertEquals(30000, t.layer(n).autoTransferMs(), "layer " + n);
            assertEquals(4, t.layer(n).spawns().get(0).rankNumber(), "layer " + n + " miniBoss");
        }
        assertEquals(120000, t.layer(25).playTimeMs());
        assertEquals(0, t.layer(25).autoTransferMs());
        assertEquals(new TowerData.Spawn(6081007, 3086039, 60, "boss", 1051129L), t.layer(25).spawns().get(0));
        assertEquals(5, t.layer(25).spawns().get(0).rankNumber());
        List<Integer> rewarded = new ArrayList<>();
        for (TowerData.Layer l : t.layers()) {
            if (l.rewards().stream().anyMatch(r -> !r.items().isEmpty())) {
                rewarded.add(l.number());
            }
        }
        assertEquals(List.of(5, 7, 9, 10, 13, 15, 20, 25), rewarded);
        assertEquals(7, t.layer(5).rewards().get(0).items().size());
        assertEquals(60, t.layer(5).rewards().get(0).xpBaseLevel());
        List<TowerData.RewardItem> l7 = t.layer(7).rewards().get(0).items();
        assertEquals(3, l7.size());
        for (TowerData.RewardItem it : l7) {
            assertEquals(204880001L, it.item());
            assertEquals(0.319345, it.pb(), 1e-9);
        }
        assertNull(d.tower(37));
    }

    private static List<byte[]> enter(GameScenario sc) throws IOException {
        return sc.send(PacketWriter.message("PuEnterDungeon").u32(0).u32(TOWER).u32(1));
    }

    private static String refused(int code) {
        return hash("PdEnterDungeon") + u32(code) + u32(TOWER) + "00000000";
    }

    private static long ack(GameScenario sc, List<byte[]> got) throws IOException {
        long map = MoveZone.mapId(answer(got, "PdChaMoveZone"));
        sc.send(PacketWriter.message("PuChaMoveZoneAck").u32(0));
        return map;
    }

    /** frames until (and with) the first of this class, read without a barrier (timer output). */
    private static List<byte[]> until(GameScenario sc, String cls) throws IOException {
        List<byte[]> out = new ArrayList<>();
        while (true) {
            byte[] f = sc.game.read();
            assertNotNull(f, "connection closed before " + cls);
            out.add(f);
            if (ClassHash.ofBody(f) == ClassHash.of(cls)) {
                return out;
            }
        }
    }

    @Test
    @DisplayName("[K table codes 324/341/340, K messages; flow REGRESSION-LOCK] entry rules, layer 1 start, reward/exit before a result, death")
    void entryStartExitDeath() throws IOException {
        try (GameScenario sc = GameScenario.entered(TestServers.config(saves))) {
            World world = sc.server.context().services().world();
            // D2 [K catalog] layer maps i38:L<n>V1; the tower group's first map is layer 1
            Long l1 = world.mapByKey("i38:L1V1");
            assertEquals(0x409809L, l1);
            assertEquals(0x4098C9L, world.mapByKey("i38:L25V1"));
            for (int n = 1; n <= 25; n++) {
                assertNotNull(world.mapByKey("i38:L" + n + "V1"), "layer " + n);
            }
            assertEquals(l1, world.dungeonByGroup((int) TOWER));

            // D3 [K codes] level 1 -> 324 [44010000][26000000][0]; level 60 without a ticket -> 341
            assertEquals(refused(324), hex(answer(enter(sc), "PdEnterDungeon")));
            for (int i = 0; i < 200 && sc.server.context().character().get().level() < 60; i++) {
                sc.adminFrames("exp", "amount", 0x7fffffff);
            }
            assertTrue(sc.server.context().character().get().level() >= 60);
            assertEquals(refused(341), hex(answer(enter(sc), "PdEnterDungeon")));
            sc.give(TICKET, 5);

            // entry 1: the ticket is used, PdChaMoveZone to layer 1
            List<byte[]> got = enter(sc);
            assertTrue(has(got, "PdStatArchive"), "ticket removal");
            assertEquals((long) l1, ack(sc, got));
            assertEquals(4, sc.server.context().character().get().inventory().countOf(TICKET));

            // D6 [REGRESSION-LOCK] the reward before a result: [u32 1][16 B 0]
            assertEquals(hash("PrGetSpecialDungeonReward") + "01000000" + "00".repeat(16),
                    hex(answer(sc.send(PacketWriter.message("PqGetSpecialDungeonReward")), "PrGetSpecialDungeonReward")));

            // D4 [K NpcTable b11: start -> run1 = PiCheckPartyLeader, PiTriggerEvent [3]] the layer start: GetReady at once, then
            // after 3 s (GUESS) the layer's monsters, progress [0][total], stop watch [60000 ms]
            long npc = world.map(l1).npcs().values().stream().filter(n -> n.npcId() == SHADOW_NPC).findFirst().orElseThrow().inst();
            assertTrue(has(sc.send(PacketWriter.message("PuNpcInteractHello").u32(npc)), "PdNpcInteractResponse"));
            got = sc.send(PacketWriter.message("PuNpcInteractSelect").u32(npc).u32(0));
            assertEquals(hash("PdDunTowerNotifyGetReady"), hex(answer(got, "PdDunTowerNotifyGetReady")), "an empty message");
            assertFalse(has(got, "PcMonsterAppear"), "the monsters come after the get-ready time");
            got = until(sc, "PdDunTowerStopWatchStart");
            long monsters = got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of("PcMonsterAppear")).count();
            assertEquals(9, monsters, "DunTowerTable layer 1: 9 spawns");
            assertEquals(hash("PdDunTowerMissionProgressOnUpdate") + "00000000" + "09000000",
                    hex(answer(got, "PdDunTowerMissionProgressOnUpdate")));
            assertEquals(hash("PdDunTowerStopWatchStart") + "60ea0000", hex(answer(got, "PdDunTowerStopWatchStart")));
            // D5 the NPC again while the layer runs: no second start
            sc.send(PacketWriter.message("PuNpcInteractHello").u32(npc));
            got = sc.send(PacketWriter.message("PuNpcInteractSelect").u32(npc).u32(0));
            assertFalse(has(got, "PdDunTowerNotifyGetReady"));

            // D7 [REGRESSION-LOCK] PuExitSpecialDungeon -> the entrance n8:1; outside a tower -> nothing
            assertEquals(2049, ack(sc, sc.send(PacketWriter.message("PuExitSpecialDungeon"))));
            assertTrue(sc.send(PacketWriter.message("PuExitSpecialDungeon")).isEmpty());

            // entries 2 .. 4 pass, the 5th of the day is 340 (enterableCountPerDay 4)
            for (int i = 2; i <= 4; i++) {
                assertEquals((long) l1, ack(sc, enter(sc)), "entry " + i);
                if (i < 4) {
                    assertEquals(2049, ack(sc, sc.send(PacketWriter.message("PuExitSpecialDungeon"))));
                }
            }
            assertEquals(1, sc.server.context().character().get().inventory().countOf(TICKET));
            assertEquals(refused(340), hex(answer(enter(sc), "PdEnterDungeon")));
            assertEquals(1, sc.server.context().character().get().inventory().countOf(TICKET), "a refused entry keeps the ticket");

            // D8 ['noPenaltyInTowerDungeon'] a death in the tower: the revive window, no durability event (mask byte 12 0x10)
            got = sc.adminFrames("die");
            assertTrue(has(got, "PdOpenRebirthDlg"));
            for (byte[] f : got) {
                if (ClassHash.ofBody(f) == ClassHash.of("PdStatArchive")) {
                    assertEquals(0, f[4 + 12] & 0x10, "no death durability event in the tower: " + hex(f));
                }
            }
        }
    }

    @Test
    @DisplayName("reward items the full bags could not take are saved and given at a later request, without a run too")
    void owedRewards() throws IOException {
        dev.everplanet.server.config.ServerConfig.Builder b = TestServers.config(saves);
        b.game.save = true;
        long sword = 201311001;
        try (GameScenario sc = GameScenario.entered(b)) {
            var pc = sc.server.context().character().get();
            while (pc.inventory().add(sword, 1).added() > 0) {
                assertTrue(pc.inventory().countOf(sword) < 1000);
            }
            int full = pc.inventory().countOf(sword);
            pc.setTowerRewards(List.of(sword, TICKET));
            List<byte[]> got = sc.send(PacketWriter.message("PqGetSpecialDungeonReward"));
            assertTrue(hex(answer(got, "PrGetSpecialDungeonReward")).startsWith(hash("PrGetSpecialDungeonReward") + "00000000"));
            assertEquals(1, pc.inventory().countOf(TICKET));
            assertEquals(List.of(sword), pc.towerRewards(), "the sword is still owed");
            assertTrue(sc.server.context().character().get() == pc);
            var data = sc.server.context().services().data();
            var again = dev.everplanet.server.character.PlayerCharacter.fromSave(pc.toSave(), true, data.chaSelect().templateJob(), data.items(),
                    data.bagSize(), data.progression());
            assertEquals(List.of(sword), again.towerRewards(), "owed after a relog");

            int slot = pc.inventory().snapshot().entrySet().stream().filter(e -> e.getKey() >= 200 && e.getValue()[0] == sword).findFirst().orElseThrow().getKey();
            pc.inventory().remove(slot, 1);
            sc.send(PacketWriter.message("PqGetSpecialDungeonReward"));
            assertEquals(full, pc.inventory().countOf(sword));
            assertEquals(List.of(), pc.towerRewards());
            assertEquals(hash("PrGetSpecialDungeonReward") + "01000000" + "00".repeat(16),
                    hex(answer(sc.send(PacketWriter.message("PqGetSpecialDungeonReward")), "PrGetSpecialDungeonReward")), "nothing twice");
        }
    }
}
