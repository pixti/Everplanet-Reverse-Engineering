package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.protocol.MoveZone;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static dev.everplanet.server.game.GameScenario.all;
import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.has;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WORK.md 4.104: 순간이동 장치 PuWarpPointRun [u32 map][u32 device slot] (K 0x6e17e5; ItemClass 110 성간 / 111 행성 내, the
 * K map window 0xa518a0 checks 'theSamePlace' and the planet = map byte 1), the GM requests and the '!' chat commands.
 */
class WarpDeviceTest {

    private static final long STAR_DEVICE = 253050002L;    // 성간 순간이동 장치 (110, used up)
    private static final long PLANET_DEVICE = 253050003L;  // 행성 내 순간이동 장치 (111)
    private static final long STAR_TICKET = 253050004L;    // 성간 순간이동 이용권 (110, b18 = 1 reusable)
    private static final long BOW = 201333608L;
    private static final long N1_1 = 257;
    private static final long N1_7 = 263;
    private static final long N8_1 = 2049;

    @TempDir
    Path saves;

    private static List<byte[]> run(GameScenario sc, long map, int slot) throws IOException {
        return sc.send(PacketWriter.message("PuWarpPointRun").u32(map).u32(slot));
    }

    /** a move answer: ack it like the client (the session's current map changes with the ack). */
    private static long moved(GameScenario sc, List<byte[]> got) throws IOException {
        long map = MoveZone.mapId(answer(got, "PdChaMoveZone"));
        sc.send(PacketWriter.message("PuChaMoveZoneAck").u32(0));
        return map;
    }

    private static void warp(GameScenario sc, long map) throws IOException {
        assertEquals(map, moved(sc, sc.adminFrames("warp", "map", Long.toString(map))));
    }

    private static Inventory bag(GameScenario sc) {
        return sc.server.context().character().get().inventory();
    }

    private static List<byte[]> say(GameScenario sc, String text) throws IOException {
        return sc.send(PacketWriter.message("PuChaSay").u32(0).wstr("").wstr(text));
    }

    @Test
    @DisplayName("[K 0x6e17e5 request / 0xa518a0 checks; REGRESSION-LOCK handling] warp devices, GM warps, '!' commands")
    void warpDevicesAndGmRequests() throws IOException {
        try (GameScenario sc = GameScenario.start(TestServers.config(saves))) {
            // G2 [REGRESSION-LOCK] PuGmWarpPos before the first zone ack (no current map) -> nothing
            sc.game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            assertTrue(sc.send(PacketWriter.message("PuGmWarpPos").f32(100).f32(100)).isEmpty());
            sc.send(PacketWriter.message("PuChaMoveZoneAck").u32(0));

            warp(sc, N1_7);
            int star = sc.give(STAR_DEVICE, 2);
            int ticket = sc.give(STAR_TICKET);
            int planet = sc.give(PLANET_DEVICE);
            int bow = sc.give(BOW);

            // W7 short request, W5 'theSamePlace', W8 unknown map, W6 not a device / empty slot -> no answer, nothing used
            assertTrue(sc.send(PacketWriter.message("PuWarpPointRun").u32(N8_1)).isEmpty());
            assertTrue(run(sc, N1_7, star).isEmpty(), "same map");
            assertTrue(run(sc, 9999, star).isEmpty(), "unknown map");
            assertTrue(run(sc, N8_1, bow).isEmpty(), "a bow is no warp device");
            assertTrue(run(sc, N8_1, 299).isEmpty(), "empty slot");
            assertEquals(2, bag(sc).countOf(STAR_DEVICE));

            // W1 110 device: one used (PdStatArchive) + PdChaMoveZone to the map's '#start'
            List<byte[]> got = run(sc, N8_1, star);
            assertTrue(has(got, "PdStatArchive"), "the device is used up");
            assertEquals(N8_1, moved(sc, got));
            assertEquals(1, bag(sc).countOf(STAR_DEVICE));

            // W3 [K 0xa518a0: planet = map byte 1] a 111 device to another planet (2049 -> 263: 8 != 1) -> nothing
            assertTrue(run(sc, N1_7, planet).isEmpty());
            assertEquals(1, bag(sc).countOf(PLANET_DEVICE));

            // W2 [b18 reusable] the 110 ticket moves and stays
            got = run(sc, N1_7, ticket);
            assertFalse(has(got, "PdStatArchive"), "a reusable ticket is not removed");
            assertEquals(N1_7, moved(sc, got));
            assertEquals(1, bag(sc).countOf(STAR_TICKET));

            // W4 a 111 device on the same planet (263 -> 257) moves
            got = run(sc, N1_1, planet);
            assertEquals(N1_1, moved(sc, got));
            assertEquals(0, bag(sc).countOf(PLANET_DEVICE));

            // G1 [msg-schema PdGmWarpZoneError [u32]; value 1 REGRESSION-LOCK] unknown map -> error, a real map -> move
            got = sc.send(PacketWriter.message("PuGmWarpZone").u32(9999).u32(0));
            assertEquals(hash("PdGmWarpZoneError") + "01000000", hex(answer(got, "PdGmWarpZoneError")));
            assertFalse(has(got, "PdChaMoveZone"));
            assertEquals(N8_1, moved(sc, sc.send(PacketWriter.message("PuGmWarpZone").u32(N8_1).u32(0))));
            // PuGmWarpPos [f32 x][f32 y] in a map: a move in the same map; short -> nothing
            assertEquals(N8_1, moved(sc, sc.send(PacketWriter.message("PuGmWarpPos").f32(150).f32(150))));
            assertTrue(sc.send(PacketWriter.message("PuGmWarpPos").f32(150)).isEmpty());

            // G3 '!마블 1000': PdUiMessage kind 12 lines [0c000000][wstr][wstr ""], no chat echo, the money is given
            long money = bag(sc).money();
            got = say(sc, "!마블 1000");
            assertFalse(has(got, "PdChaSay"));
            List<byte[]> lines = all(got, "PdUiMessage");
            assertFalse(lines.isEmpty());
            for (byte[] l : lines) {
                assertTrue(hex(l).startsWith(hash("PdUiMessage") + "0c000000"));
                assertTrue(hex(l).endsWith("00000000"), "empty second wstr");
            }
            assertEquals(money + 1000, bag(sc).money());
            // G4 an unknown '!' word is ordinary chat; G5 '!help' = one help line
            assertTrue(has(say(sc, "!foo"), "PdChaSay"));
            got = say(sc, "!help");
            assertEquals(1, got.size());
            assertEquals(hex(dev.everplanet.server.protocol.GameMessages.uiMessage(12,
                    "명령: !이동 <맵|마을>, !아이템 <id> [개수], !경험치 <n|n%>, !마블 <n>, !회복, !위치, !저장, !직업 <id>, !몬스터 <id> [레벨] [수], !제자리", "")),
                    hex(answer(got, "PdUiMessage")));

            // W6 dead -> nothing, the device stays
            sc.admin("die");
            sc.game.barrier();
            assertTrue(run(sc, N1_7, star).isEmpty(), "dead");
            assertEquals(1, bag(sc).countOf(STAR_DEVICE));
        }
    }
}
