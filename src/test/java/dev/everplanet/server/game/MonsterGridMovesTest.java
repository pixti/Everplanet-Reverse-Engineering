package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.world.MoveGrids;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static dev.everplanet.server.game.GameScenario.all;
import static dev.everplanet.server.game.GameScenario.has;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** chase and return never head for a cell the client refuses (QUEUE 4.111, WORK.md 4.122). */
class MonsterGridMovesTest {

    /** longer than the approach delay after an alert. */
    private static final long APPROACH_MS = 1500;

    @TempDir
    Path saves;

    private GameScenario sc;
    private GameSession s;

    private void enter(Integer map) throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.startMap = map;
        b.game.monsterAttack = false;
        sc = GameScenario.entered(b);
        s = (GameSession) sc.server.context().gameConnection();
        sc.send(PacketWriter.message("PuChaMoveZoneAck").u32(1));
    }

    private static int[] move(byte[] f) {                          // [inst][seq][x0][y0][x1][y1]
        PacketReader r = new PacketReader(f, 12);
        return new int[] {r.u16(), r.u16(), r.u16(), r.u16()};
    }

    /** a monster on a free cell and a blocked point 20 .. 400 packet units away with a free cell in between. */
    private Object[] blockedCase(MoveGrids.Grids g) {
        for (LiveMonster m : s.zoneMonsters().values()) {
            int grid = s.services().moveGrids().gridOf(m.monsterId);
            if (m.run == null || m.walk == null || !g.free(grid, m.pos[0], m.pos[1])) {
                continue;
            }
            for (int d = 20; d <= 400; d += 4) {
                for (int k = 0; k < 16; k++) {
                    double x = Math.rint(m.pos[0] + d * Math.cos(k * Math.PI / 8));
                    double y = Math.rint(m.pos[1] + d * Math.sin(k * Math.PI / 8));
                    if (x > 0 && y > 0 && !g.free(grid, x, y)) {
                        int[] e = g.endTowards(grid, m.pos[0], m.pos[1], x, y);
                        if (Math.hypot(e[0] - m.pos[0], e[1] - m.pos[1]) >= 12) {
                            return new Object[] {m, new double[] {x, y}, grid};
                        }
                    }
                }
            }
        }
        throw new AssertionError("no blocked point near a monster of map " + s.curMap());
    }

    @Test
    @DisplayName("with a grid: a blocked target / home is replaced by the last free point, a free target is approached")
    void withGrid() throws Exception {
        enter(260);
        try (GameScenario scenario = sc) {
            MoveGrids.Grids g = s.services().moveGrids().of(s.curMap());
            assertNotNull(g, "map " + s.curMap());
            Object[] c = blockedCase(g);
            LiveMonster m = (LiveMonster) c[0];
            double[] bad = (double[]) c[1];
            int grid = (int) c[2];
            double[] start = m.pos.clone();

            s.setPlayerPos(bad);
            s.monsters().alert(m);
            Thread.sleep(APPROACH_MS);
            List<byte[]> got = scenario.game.barrier();
            assertFalse(has(got, "PcIntelMoveApproach"), "the client would ignore it");
            int[] mv = move(all(got, "PcIntelMoveTo").get(0));
            assertArrayEquals(new int[] {(int) start[0], (int) start[1]}, new int[] {mv[0], mv[1]});
            assertTrue(g.free(grid, mv[2], mv[3]), "the end cell is free");
            assertEquals(LiveMonster.State.CHASE, m.state);

            // already within its range: it stands
            m.pos = start.clone();
            m.seg = null;
            m.state = LiveMonster.State.IDLE;
            m.approachRange = Math.hypot(bad[0] - start[0], bad[1] - start[1]) + 1;
            s.monsters().alert(m);
            Thread.sleep(APPROACH_MS);
            got = scenario.game.barrier();
            assertFalse(has(got, "PcIntelMoveTo") || has(got, "PcIntelMoveApproach"));
            assertEquals(LiveMonster.State.CHASE, m.state);

            // the home of a monster is a blocked cell: the return ends at a free one
            double[] home = m.home.clone();
            m.pos = start.clone();
            m.seg = null;
            m.home[0] = bad[0];
            m.home[1] = bad[1];
            s.monsters().leash(m);
            mv = move(all(scenario.game.barrier(), "PcIntelMoveTo").get(0));
            assertTrue(g.free(grid, mv[2], mv[3]), "the return ends on a free cell");
            m.home[0] = home[0];
            m.home[1] = home[1];

            // a free target: the approach goes to the target itself as before
            m.seg = null;
            m.pos = bad.clone();
            m.state = LiveMonster.State.IDLE;
            s.setPlayerPos(start);
            s.monsters().alert(m);
            Thread.sleep(APPROACH_MS);
            assertTrue(has(scenario.game.barrier(), "PcIntelMoveApproach"));
        }
    }

    @Test
    @DisplayName("without a grid nothing changes: approach to the target, return to the spawn point")
    void withoutGrid() throws Exception {
        enter(null);
        try (GameScenario scenario = sc) {
            scenario.server.context().character().get().setProgress(48, 0);
            scenario.send(PacketWriter.message("PuEnterDungeon").u32(0).u32(3).u32(1));
            scenario.send(PacketWriter.message("PuChaMoveZoneAck").u32(2));
            assertEquals(null, s.services().moveGrids().of(s.curMap()), "map " + s.curMap());
            LiveMonster m = s.zoneMonsters().values().stream().filter(x -> x.run != null && x.walk != null).findFirst().orElseThrow();
            double[] home = m.home.clone();
            s.setPlayerPos(new double[] {m.pos[0] + 40, m.pos[1]});
            s.monsters().alert(m);
            Thread.sleep(APPROACH_MS);
            assertTrue(has(scenario.game.barrier(), "PcIntelMoveApproach"));
            s.monsters().leash(m);
            List<byte[]> to = all(scenario.game.barrier(), "PcIntelMoveTo");
            int[] mv = move(to.get(to.size() - 1));
            assertArrayEquals(new int[] {(int) Math.rint(home[0]), (int) Math.rint(home[1])}, new int[] {mv[2], mv[3]});
        }
    }
}
