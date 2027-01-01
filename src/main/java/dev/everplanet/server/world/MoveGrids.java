package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * The K client's monster movement grids (WORK.md 4.109), dumped from the client by tools/k_grid_dump.py into
 * analysis/world/grids/&lt;map&gt;.bin: b'EPG1' [u32 W][u32 H][u32 3] + 3 x W*H bytes (1 byte per 1x1 world cell, row major,
 * origin 0, 0). The client's path finder (K 0x475b10) fails when the start or end cell is not 0, and the client then
 * ignores the move (PdIntelIdlePathMove) - the server must only send moves the client will walk. Grid of a monster =
 * monster-grid.json (MonsterTable id -&gt; world grid index, K selector 0x70a240), 0 when unknown.
 */
public final class MoveGrids {

    private static final Logger LOG = Logger.getLogger(MoveGrids.class.getName());

    /** one map's grids. */
    public record Grids(int w, int h, byte[][] cells) {

        /** the cell value under a packet-unit point (4 packet units = 1 world = 1 cell); 255 outside. */
        public int cell(int grid, double px, double py) {
            int x = (int) Math.floor(px / 4.0);
            int y = (int) Math.floor(py / 4.0);
            if (grid < 0 || grid >= cells.length || x < 0 || y < 0 || x >= w || y >= h) {
                return 255;
            }
            return cells[grid][y * w + x] & 0xff;
        }

        public boolean free(int grid, double px, double py) {
            return cell(grid, px, py) == 0;
        }

        /**
         * the point a move from (x0, y0) to (x1, y1) may end at: (x1, y1) itself when its cell is free, else the free point
         * nearest to it on the line back to the start (the client ignores a move whose end cell is not free, K 0x475f20);
         * null when no point of the line is free.
         */
        public int[] endTowards(int grid, double x0, double y0, double x1, double y1) {
            int n = Math.max(1, (int) Math.ceil(Math.hypot(x1 - x0, y1 - y0)));
            for (int i = n; i >= 0; i--) {
                double f = (double) i / n;
                int x = (int) Math.rint(x0 + (x1 - x0) * f);
                int y = (int) Math.rint(y0 + (y1 - y0) * f);
                if (free(grid, x, y)) {
                    return new int[] {x, y};
                }
            }
            return null;
        }

        /** every cell on the straight segment is 0 (sampled each quarter cell), start and end included. */
        public boolean straightFree(int grid, double x0, double y0, double x1, double y1) {
            double len = Math.hypot(x1 - x0, y1 - y0);
            int n = Math.max(1, (int) Math.ceil(len));
            for (int i = 0; i <= n; i++) {
                double f = (double) i / n;
                if (!free(grid, x0 + (x1 - x0) * f, y0 + (y1 - y0) * f)) {
                    return false;
                }
            }
            return true;
        }
    }

    private final DataRoot root;
    private final Map<Long, Optional<Grids>> maps = new ConcurrentHashMap<>();
    private volatile Map<Long, Integer> monsterGrid;

    public MoveGrids(DataRoot root) {
        this.root = root;
    }

    /** the grids of a map, or null when not dumped. */
    public Grids of(Long map) {
        if (map == null) {
            return null;
        }
        return maps.computeIfAbsent(map, this::load).orElse(null);
    }

    /** world grid index of a monster (K template +0x44): 0 ground (default), 1 water, 2 the other. */
    public int gridOf(long monsterId) {
        Map<Long, Integer> m = monsterGrid;
        if (m == null) {
            m = new HashMap<>();
            Path p = root.resolve("analysis/world/grids/monster-grid.json");
            if (Files.isRegularFile(p)) {
                JsonNode j = Json.read(p);
                for (var it = j.fields(); it.hasNext(); ) {
                    var e = it.next();
                    m.put(Long.parseLong(e.getKey()), e.getValue().asInt());
                }
            }
            monsterGrid = m;
        }
        return m.getOrDefault(monsterId, 0);
    }

    private Optional<Grids> load(Long map) {
        Path p = root.resolve("analysis/world/grids/" + map + ".bin");
        if (!Files.isRegularFile(p)) {
            return Optional.empty();
        }
        try {
            ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(p)).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt() != 0x31475045) {             // 'EPG1'
                return Optional.empty();
            }
            int w = b.getInt();
            int h = b.getInt();
            int n = b.getInt();
            byte[][] cells = new byte[n][w * h];
            for (byte[] c : cells) {
                b.get(c);
            }
            LOG.info("client move grid for map " + map + ": " + w + " x " + h + " x " + n);
            return Optional.of(new Grids(w, h, cells));
        } catch (IOException | RuntimeException e) {
            LOG.warning("client move grid " + p + ": " + e);
            return Optional.empty();
        }
    }
}
