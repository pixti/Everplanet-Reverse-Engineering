package dev.everplanet.server.collision;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Walls of one map + grid index + 2D collide-and-slide (Python reference tools/collision/world.py; analysis
 * collision-analysis.md 16~19). World units (map file / PuChaPosNotify); monster packets use packet units = world x 4.
 *
 * <p>The original client collides only the local player (Physics per CzCharacterBase); monsters have no Physics, so the
 * server keeps them out of walls. Walls: near-vertical triangles of every '$' prop mesh, MoPath block lines, map border.
 */
public final class CollisionWorld {

    public static final double RADIUS = 0.3;     // Physics ctor argument 0.3 - LIKELY the character radius
    public static final double STEP = 0.35;      // walls lower than this above the feet are stepped over (UNKNOWN)
    public static final double HEIGHT = 1.8;     // body top above the feet (UNKNOWN)
    static final double SKIN = 0.02;

    /** one 2D wall segment with its height band; {@code ent} = prop instance (>= 0), -1 MoPath, -2 border, dynamic >= 10^7. */
    public record Wall(double x0, double y0, double x1, double y1, double zmin, double zmax, double baseZ, String kind, String src, int ent) {

        public String name() {
            int i = src.lastIndexOf('/');
            return kind + ":" + (i < 0 ? src : src.substring(i + 1));
        }
    }

    /** end of a move, the walls hit, the path polyline. */
    public record MoveResult(double x, double y, List<Wall> hits, List<double[]> path) {

        public boolean blocked() {
            return !hits.isEmpty();
        }
    }

    private final long mapId;
    private final List<Wall> walls;
    private final double cell;
    private final Map<Long, List<Integer>> grid = new HashMap<>();
    private final Map<Long, List<Wall>> dynamic = new LinkedHashMap<>();

    public CollisionWorld(long mapId, List<Wall> walls) {
        this(mapId, walls, 4.0);
    }

    CollisionWorld(long mapId, List<Wall> walls, double cell) {
        this.mapId = mapId;
        this.walls = List.copyOf(walls);
        this.cell = cell;
        for (int n = 0; n < this.walls.size(); n++) {
            Wall w = this.walls.get(n);
            for (long gx = cellOf(Math.min(w.x0, w.x1)); gx <= cellOf(Math.max(w.x0, w.x1)); gx++) {
                for (long gy = cellOf(Math.min(w.y0, w.y1)); gy <= cellOf(Math.max(w.y0, w.y1)); gy++) {
                    grid.computeIfAbsent(key(gx, gy), k -> new ArrayList<>()).add(n);
                }
            }
        }
    }

    private long cellOf(double v) {
        return (long) Math.floor(v / cell);
    }

    private static long key(long gx, long gy) {
        return gx << 32 ^ (gy & 0xffffffffL);
    }

    public long mapId() {
        return mapId;
    }

    public List<Wall> walls() {
        return walls;
    }

    public Map<String, Integer> stats() {
        Map<String, Integer> c = new LinkedHashMap<>();
        walls.forEach(w -> c.merge(w.kind, 1, Integer::sum));
        return c;
    }

    public synchronized void setDynamic(long key, List<Wall> ws) {
        if (ws == null || ws.isEmpty()) {
            dynamic.remove(key);
        } else {
            dynamic.put(key, List.copyOf(ws));
        }
    }

    public synchronized void clearDynamic() {
        dynamic.clear();
    }

    public synchronized boolean hasDynamic() {
        return !dynamic.isEmpty();
    }

    /** dynamic walls (closed gates) the straight segment crosses - sight test. */
    public synchronized List<Wall> dynamicCrossing(double x0, double y0, double x1, double y1) {
        List<Wall> out = new ArrayList<>();
        for (List<Wall> ws : dynamic.values()) {
            for (Wall w : ws) {
                if (cross(x0, y0, x1, y1, w.x0, w.y0, w.x1, w.y1)) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    private synchronized List<Wall> near(double x0, double y0, double x1, double y1, double pad) {
        Set<Integer> idx = new HashSet<>();
        for (long gx = cellOf(Math.min(x0, x1) - pad); gx <= cellOf(Math.max(x0, x1) + pad); gx++) {
            for (long gy = cellOf(Math.min(y0, y1) - pad); gy <= cellOf(Math.max(y0, y1) + pad); gy++) {
                List<Integer> l = grid.get(key(gx, gy));
                if (l != null) {
                    idx.addAll(l);
                }
            }
        }
        List<Wall> out = new ArrayList<>(idx.size());
        idx.stream().sorted().forEach(i -> out.add(walls.get(i)));
        double lx = Math.min(x0, x1) - pad;
        double hx = Math.max(x0, x1) + pad;
        double ly = Math.min(y0, y1) - pad;
        double hy = Math.max(y0, y1) + pad;
        for (List<Wall> ws : dynamic.values()) {
            for (Wall w : ws) {
                if (Math.max(w.x0, w.x1) >= lx && Math.min(w.x0, w.x1) <= hx && Math.max(w.y0, w.y1) >= ly && Math.min(w.y0, w.y1) <= hy) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    /** the wall overlaps the body [feet + STEP, feet + HEIGHT]; z null (monsters) -> feet = the prop's base z. */
    static boolean inBand(Wall w, Double z) {
        if (w.kind.equals("mopath") || w.kind.equals("border")) {
            return true;
        }
        double feet = z == null ? w.baseZ : z;
        return w.zmax >= feet + STEP && w.zmin <= feet + HEIGHT;
    }

    private static double[] closestOnSeg(double px, double py, Wall w) {
        double dx = w.x1 - w.x0;
        double dy = w.y1 - w.y0;
        double l = dx * dx + dy * dy;
        double t = l == 0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((px - w.x0) * dx + (py - w.y0) * dy) / l));
        return new double[] {w.x0 + dx * t, w.y0 + dy * t};
    }

    public List<Wall> overlapping(double x, double y, Double z, double r) {
        List<Wall> out = new ArrayList<>();
        for (Wall w : near(x, y, x, y, r)) {
            if (inBand(w, z)) {
                double[] c = closestOnSeg(x, y, w);
                if ((c[0] - x) * (c[0] - x) + (c[1] - y) * (c[1] - y) < r * r) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    /** prop instances overlapping the circle: ignored for a move that starts there (client anti-stuck 0x725a50). */
    public Set<Integer> stuckEntities(double x, double y, Double z, double r) {
        Set<Integer> out = new HashSet<>();
        for (Wall w : overlapping(x, y, z, r)) {
            if (w.ent >= 0) {
                out.add(w.ent);
            }
        }
        return out;
    }

    /** walls the straight segment crosses (no radius). */
    public List<Wall> crossing(double x0, double y0, double x1, double y1, Double z) {
        List<Wall> out = new ArrayList<>();
        for (Wall w : near(x0, y0, x1, y1, 0.0)) {
            if (inBand(w, z) && cross(x0, y0, x1, y1, w.x0, w.y0, w.x1, w.y1)) {
                out.add(w);
            }
        }
        return out;
    }

    /** 2D segment AB intersects CD (Python geometry.cross). */
    static boolean cross(double ax, double ay, double bx, double by, double cx, double cy, double dx, double dy) {
        double d1 = orient(cx, cy, dx, dy, ax, ay);
        double d2 = orient(cx, cy, dx, dy, bx, by);
        double d3 = orient(ax, ay, bx, by, cx, cy);
        double d4 = orient(ax, ay, bx, by, dx, dy);
        return (d1 > 0) != (d2 > 0) && (d3 > 0) != (d4 > 0);
    }

    private static double orient(double px, double py, double qx, double qy, double rx, double ry) {
        return (qx - px) * (ry - py) - (qy - py) * (rx - px);
    }

    private static Double rayCircle(double px, double py, double dx, double dy, double cx, double cy, double r) {
        double fx = px - cx;
        double fy = py - cy;
        double a = dx * dx + dy * dy;
        double b = 2 * (fx * dx + fy * dy);
        double c = fx * fx + fy * fy - r * r;
        if (a == 0) {
            return null;
        }
        double disc = b * b - 4 * a * c;
        if (disc < 0) {
            return null;
        }
        double t = (-b - Math.sqrt(disc)) / (2 * a);
        return t >= 0 ? t : null;
    }

    /** time of impact in [0, 1] of a circle moving p -> p + d against a wall, or null (approaching contacts only). */
    static Double sweep(double px, double py, double dx, double dy, double r, Wall w) {
        Double best = null;
        double ex = w.x1 - w.x0;
        double ey = w.y1 - w.y0;
        double l = Math.hypot(ex, ey);
        if (l > 0) {
            double nx = -ey / l;
            double ny = ex / l;
            double side = (px - w.x0) * nx + (py - w.y0) * ny;
            if (side < 0) {
                nx = -nx;
                ny = -ny;
                side = -side;
            }
            double vn = dx * nx + dy * ny;
            if (vn < 0) {
                double t = side > r ? (r - side) / vn : 0.0;
                if (t <= 1.0) {
                    double hx = px + dx * t - nx * r;
                    double hy = py + dy * t - ny * r;
                    double u = ((hx - w.x0) * ex + (hy - w.y0) * ey) / (l * l);
                    if (u >= 0.0 && u <= 1.0) {
                        best = t;
                    }
                }
            }
        }
        for (double[] c : new double[][] {{w.x0, w.y0}, {w.x1, w.y1}}) {
            double fx = px - c[0];
            double fy = py - c[1];
            if (fx * dx + fy * dy >= 0) {
                continue;
            }
            Double t = fx * fx + fy * fy <= r * r ? Double.valueOf(0.0) : rayCircle(px, py, dx, dy, c[0], c[1], r);
            if (t != null && t <= 1.0 && (best == null || t < best)) {
                best = t;
            }
        }
        return best;
    }

    private record Hit(double t, Wall wall) {
    }

    private Hit firstHit(double px, double py, double dx, double dy, Double z, double r, Set<Integer> ignore) {
        Hit best = null;
        for (Wall w : near(px, py, px + dx, py + dy, r)) {
            if (ignore.contains(w.ent) || !inBand(w, z)) {
                continue;
            }
            Double t = sweep(px, py, dx, dy, r, w);
            if (t != null && (best == null || t < best.t)) {
                best = new Hit(t, w);
            }
        }
        return best;
    }

    /** collide-and-slide of a circle from (x0, y0) towards (x1, y1); without a hit the end is exactly (x1, y1). */
    public MoveResult move(double x0, double y0, double x1, double y1, Double z) {
        return move(x0, y0, x1, y1, z, RADIUS, true, 4);
    }

    public MoveResult move(double x0, double y0, double x1, double y1, Double z, double r, boolean slide, int maxIter) {
        Set<Integer> ignore = stuckEntities(x0, y0, z, r);
        double px = x0;
        double py = y0;
        double dx = x1 - x0;
        double dy = y1 - y0;
        List<Wall> hits = new ArrayList<>();
        List<double[]> path = new ArrayList<>();
        path.add(new double[] {x0, y0});
        for (int it = 0; it < maxIter; it++) {
            if (dx * dx + dy * dy < 1e-10) {
                break;
            }
            Hit h = firstHit(px, py, dx, dy, z, r, ignore);
            if (h == null) {
                px += dx;
                py += dy;
                path.add(new double[] {px, py});
                break;
            }
            hits.add(h.wall);
            double ln = Math.hypot(dx, dy);
            double back = ln > 0 ? Math.min(h.t, SKIN / ln) : 0.0;
            px += dx * (h.t - back);
            py += dy * (h.t - back);
            path.add(new double[] {px, py});
            if (!slide) {
                break;
            }
            double[] c = closestOnSeg(px, py, h.wall);
            double nx = px - c[0];
            double ny = py - c[1];
            double nl = Math.hypot(nx, ny);
            if (nl < 1e-9) {
                double ex = h.wall.x1 - h.wall.x0;
                double ey = h.wall.y1 - h.wall.y0;
                double el = Math.hypot(ex, ey);
                el = el == 0 ? 1.0 : el;
                nx = -ey / el;
                ny = ex / el;
            } else {
                nx /= nl;
                ny /= nl;
            }
            double rx = dx * (1 - h.t + back);
            double ry = dy * (1 - h.t + back);
            double vn = rx * nx + ry * ny;
            dx = rx - vn * nx;
            dy = ry - vn * ny;
        }
        if (path.size() == 1) {
            path.add(new double[] {px, py});
        }
        return new MoveResult(px, py, List.copyOf(hits), List.copyOf(path));
    }
}
