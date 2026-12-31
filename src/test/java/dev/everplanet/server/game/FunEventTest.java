package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.world.MapState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static dev.everplanet.server.game.GameScenario.all;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WORK.md 4.106: the fun event NPCs in the world (slot band 0xE00 + i) and the map entry, the 스쿨플래닛 포털 reactor on
 * zone entry. Instances / z = REGRESSION-LOCK (server choices), ids and positions = K GameDb data.
 */
class FunEventTest {

    @TempDir
    Path saves;

    /** the PdNpcAppear frames of this npc id: [hash][u32 inst][u32 npc][u16 x4][u16 y4].. */
    private static List<byte[]> npcAppears(List<byte[]> got, long npc) {
        return all(got, "PdNpcAppear").stream().filter(f -> new PacketReader(f, 8).u32() == npc).toList();
    }

    private static List<byte[]> warp(GameScenario sc, long map) throws IOException {
        sc.adminFrames("warp", "map", Long.toString(map));
        return sc.send(PacketWriter.message("PuChaMoveZoneAck").u32(0));
    }

    @Test
    @DisplayName("[K GameDb ids/positions; REGRESSION-LOCK instances 0xE00+i, z 0] event NPCs on n1:7 / n8:1, portal reactor on n8:1")
    void eventNpcsAndReactor() throws IOException {
        try (GameScenario sc = GameScenario.entered(TestServers.config(saves))) {
            MapState n17 = sc.server.context().services().world().map(263);
            assertEquals(1, n17.eventNpcs().size());
            assertEquals(0x70107E00L, n17.eventNpcs().get(0).inst());
            assertEquals(4010051L, n17.eventNpcs().get(0).npcId());
            assertTrue(n17.visibleNpcs().containsAll(n17.eventNpcs()), "not hidden by the stacked-name rule");
            MapState n81 = sc.server.context().services().world().map(2049);
            assertEquals(List.of(0x70801E00L, 0x70801E01L), n81.eventNpcs().stream().map(n -> n.inst()).toList());
            assertEquals(List.of(4081166L, 4000040L), n81.eventNpcs().stream().map(n -> n.npcId()).toList());

            // the 263 entry batch has 모코 exactly once: the capture snapshot of n1:7 already shows 4010051, so the event NPC is
            // not added a second time (MapEntry: an NPC id already captured on the map is not doubled)
            assertEquals(1, npcAppears(warp(sc, 263), 4010051L).size());

            // 2049: 시튼 once, and PdReactorSpawn 15080264 at (164.5, 198, z 0) [world units]
            List<byte[]> got = warp(sc, 2049);
            assertEquals(1, npcAppears(got, 4081166L).size());
            List<byte[]> portal = all(got, "PdReactorSpawn").stream().filter(f -> new PacketReader(f, 8).u32() == 15080264L).toList();
            assertEquals(1, portal.size());
            PacketReader p = new PacketReader(portal.get(0), 20);
            assertEquals(164.5, p.f32(), 1e-6);
            assertEquals(198.0, p.f32(), 1e-6);
            assertEquals(0.0, p.f32(), 1e-6);
            // a map without fun event reactors gets none
            assertTrue(all(warp(sc, 263), "PdReactorSpawn").stream().noneMatch(f -> new PacketReader(f, 8).u32() == 15080264L));
        }
    }
}
