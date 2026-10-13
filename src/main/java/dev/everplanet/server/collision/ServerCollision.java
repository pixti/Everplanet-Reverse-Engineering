package dev.everplanet.server.collision;

import dev.everplanet.server.world.Collision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.logging.Logger;

/**
 * Server side of the collision world (Python reference tools/local_server/collision_move.ServerCollision).
 * Monsters: every move becomes the collide-and-slide path (the client has no monster collision). Player: the client
 * collides itself; the server only checks and logs a move that passed through a wall (no correction packet is known).
 * Units: packet units = world units x 4.
 */
public final class ServerCollision implements Collision {

    private static final Logger LOG = Logger.getLogger(ServerCollision.class.getName());
    static final double PU = 4.0;
    static final double MIN_LEG = 0.25;
    static final double PASS_LOG_MIN = 0.25;
    static final int ENT_BASE = 10_000_000;

    private final LongFunction<Path> mapFiles;
    private final WallBuilder builder;
    private final boolean monsters;
    private final Map<Long, Optional<CollisionWorld>> worlds = new ConcurrentHashMap<>();

    /**
     * @param mapFiles map id -> K map file (null when unknown)
     * @param monsters keep monsters out of walls (false = straight moves, like {@link Collision#NONE})
     */
    public ServerCollision(LongFunction<Path> mapFiles, WallBuilder builder, boolean monsters) {
        this.mapFiles = mapFiles;
        this.builder = builder;
        this.monsters = monsters;
    }

    /** the collision world of a map (built once), or null when it cannot be built. */
    public CollisionWorld world(Long map) {
        if (map == null) {
            return null;
        }
        return worlds.computeIfAbsent(map, m -> {
            Path f = mapFiles.apply(m);
            if (f == null || !Files.isRegularFile(f)) {
                LOG.info(() -> "COLLISION world map " + m + ": no map file - no collision on this map");
                return Optional.empty();
            }
            try {
                long t = System.nanoTime();
                CollisionWorld cw = new CollisionWorld(m, builder.build(f));
                LOG.info(String.format("COLLISION world map %d: %s walls in %.2f s (monsters %s)", m, cw.stats(), (System.nanoTime() - t) / 1e9,
                        monsters ? "blocked by the server" : "not blocked"));
                return Optional.of(cw);
            } catch (RuntimeException e) {
                LOG.info(() -> "COLLISION world map " + m + ": not loaded (" + e + ") - no collision on this map");
                return Optional.empty();
            }
        }).orElse(null);
    }

    @Override
    public List<int[]> monsterLegs(Long map, int x0, int y0, int x1, int y1) {
        CollisionWorld cw = monsters ? world(map) : null;
        if (cw == null) {
            return List.of(new int[] {x0, y0, x1, y1});
        }
        CollisionWorld.MoveResult r = cw.move(x0 / PU, y0 / PU, x1 / PU, y1 / PU, null);
        List<int[]> pts = new ArrayList<>();
        for (double[] p : r.path()) {
            pts.add(new int[] {(int) Math.rint(p[0] * PU), (int) Math.rint(p[1] * PU)});
        }
        pts.set(0, new int[] {x0, y0});
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i + 1 < pts.size(); i++) {
            int[] a = pts.get(i);
            int[] b = pts.get(i + 1);
            if (Math.hypot(b[0] - a[0], b[1] - a[1]) >= MIN_LEG * PU) {
                int[] leg = {a[0], a[1], b[0], b[1]};
                if (!out.isEmpty()) {                   // chain exactly: each leg starts where the previous one ended
                    leg[0] = out.get(out.size() - 1)[2];
                    leg[1] = out.get(out.size() - 1)[3];
                }
                out.add(leg);
            }
        }
        return out;
    }

    @Override
    public boolean sightBlocked(Long map, double x0, double y0, double x1, double y1) {
        CollisionWorld cw = world(map);
        return cw != null && cw.hasDynamic() && !cw.dynamicCrossing(x0 / PU, y0 / PU, x1 / PU, y1 / PU).isEmpty();
    }

    @Override
    public void setEntity(Long map, long key, int index, String model, double[] pos, float[] orient, float scale) {
        CollisionWorld cw = world(map);
        if (cw == null) {
            return;
        }
        if (model == null || model.isEmpty() || pos == null) {
            cw.setDynamic(key, null);
            return;
        }
        double[] o = orient == null ? null : new double[] {orient[0], orient[1], orient[2], orient[3]};
        try {
            cw.setDynamic(key, builder.modelWalls(model, pos, o, scale, ENT_BASE + index));
        } catch (RuntimeException e) {
            LOG.info(() -> "COLLISION entity " + key + " model " + model + ": not loaded (" + e + ")");
            cw.setDynamic(key, null);
        }
    }

    @Override
    public void resetEntities(Long map) {
        CollisionWorld cw = world(map);
        if (cw != null) {
            cw.clearDynamic();
        }
    }

    /**
     * checks one client move prev -> cur (world x, y, z) and reports a move through a wall to {@code log}; never
     * changes the position. Jumps over 12 world units (teleport, respawn) are not walks.
     */
    public void checkPlayerStep(Long map, double[] prev, double[] cur, Consumer<String> log) {
        CollisionWorld cw = prev == null || cur == null ? null : world(map);
        if (cw == null || Math.hypot(cur[0] - prev[0], cur[1] - prev[1]) > 12.0) {
            return;
        }
        CollisionWorld.MoveResult r = cw.move(prev[0], prev[1], cur[0], cur[1], prev.length > 2 ? prev[2] : null);
        if (r.blocked() && Math.hypot(r.x() - cur[0], r.y() - cur[1]) > PASS_LOG_MIN) {
            log.accept(String.format("COLLISION player passed (%.2f,%.2f) -> (%.2f,%.2f) through %s (server slide end (%.2f,%.2f))",
                    prev[0], prev[1], cur[0], cur[1], r.hits().stream().map(CollisionWorld.Wall::name).distinct().limit(3).toList(), r.x(), r.y()));
        }
    }
}
