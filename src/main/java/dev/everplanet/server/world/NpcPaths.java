package dev.everplanet.server.world;

import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongFunction;

/**
 * Patrol routes of path NPCs (MoNpc idleMoveType="path" idlePathId=..): the map file MoPath of that id. One leg per
 * vertex to the next, taking the vertex frame / the path fps seconds (CONFIRMED T1-20261004 Mr.좀비 4020110 on 513,
 * ZomPath1 fps 200: 45 / 45 legs vertex to vertex, the gap to the next leg = frame / 200 within 0.1 s, circular).
 */
public final class NpcPaths {

    /**
     * one leg in packet units (x 4), its time and its speed: the straight leg / its time, so the client arrives when the
     * next leg starts (T1 sent 8.00 - 8.03 on ZomPath1, where this gives 7.6 - 8.3).
     */
    public record Leg(int x0, int y0, int x1, int y1, double seconds, double speed, String say) {
        public Leg(int x0, int y0, int x1, int y1, double seconds, double speed) {
            this(x0, y0, x1, y1, seconds, speed, null);
        }
    }

    private static final int ARC_STEPS = 16;
    /** frame-less vertex (the closing vertex of a circular path): the leg is walked at this speed (T1 8.0). */
    private static final double DEFAULT_SPEED = 8.0;

    private final LongFunction<Path> mapFiles;
    private final Map<String, List<Leg>> cache = new ConcurrentHashMap<>();

    public NpcPaths(LongFunction<Path> mapFiles) {
        this.mapFiles = mapFiles;
    }

    /** the legs of one route, an empty list when the map file or the path is missing. */
    public List<Leg> route(long mapId, String pathId) {
        return cache.computeIfAbsent(mapId + "/" + pathId, k -> load(mapId, pathId));
    }

    private List<Leg> load(long mapId, String pathId) {
        Path f = mapFiles.apply(mapId);
        if (f == null || pathId == null || !Files.exists(f)) {
            return List.of();
        }
        XmlFile x = XmlFile.load(f);
        for (Element mp : x.all("MoPath")) {
            if (pathId.equals(mp.getAttribute("id"))) {
                return legs(mp);
            }
        }
        return List.of();
    }

    static List<Leg> legs(Element mp) {
        double[] off = floats(XmlFile.attr(mp, "pos"), 3, new double[] {0, 0, 0});
        Element path = XmlFile.first(mp, "Path");
        boolean circular = path != null && "1".equals(path.getAttribute("isCircular"));
        double fps = path == null || path.getAttribute("fps").isEmpty() ? 100 : Double.parseDouble(path.getAttribute("fps"));
        List<double[][]> vs = new ArrayList<>();
        List<Double> frames = new ArrayList<>();
        List<String> says = new ArrayList<>();
        for (Element v : XmlFile.all(mp, "Vertex")) {
            Element say = null;
            for (Element h : XmlFile.all(v, "PiSay")) {
                say = h;
            }
            says.add(say == null ? null : say.getAttribute("msg"));          // vertex SimpleHandler PiSay: said on arrival
            double[] p = floats(v.getAttribute("pos"), 3, new double[] {0, 0, 0});
            vs.add(new double[][] {{p[0] + off[0], p[1] + off[1]}, floats(XmlFile.attr(v, "control0"), 2, new double[] {0, 0}),
                    floats(XmlFile.attr(v, "control1"), 2, new double[] {0, 0})});
            frames.add(v.getAttribute("frame").isEmpty() ? null : Double.parseDouble(v.getAttribute("frame")));
        }
        List<Leg> out = new ArrayList<>();
        int n = vs.size();
        if (n < 2) {
            return out;
        }
        int pairs = circular ? n : n - 1;
        for (int i = 0; i < pairs; i++) {
            double[][] a = vs.get(i);
            double[][] b = vs.get((i + 1) % n);
            int x0 = (int) Math.rint(a[0][0] * 4);
            int y0 = (int) Math.rint(a[0][1] * 4);
            int x1 = (int) Math.rint(b[0][0] * 4);
            int y1 = (int) Math.rint(b[0][1] * 4);
            double len = 4 * arc(a[0], a[2], b[0], b[1]);
            if (Math.hypot(x1 - x0, y1 - y0) < 1) {
                continue;                                    // closing vertex on top of the first one
            }
            Double fr = frames.get(i);
            double secs = fr != null && fr > 0 ? fr / fps : len / DEFAULT_SPEED;
            out.add(new Leg(x0, y0, x1, y1, secs, Math.hypot(x1 - x0, y1 - y0) / secs, says.get(i)));
        }
        if (!circular) {                                     // GUESS: an open path is walked back (no open-path sample)
            for (int i = out.size() - 1; i >= 0; i--) {
                Leg l = out.get(i);
                out.add(new Leg(l.x1(), l.y1(), l.x0(), l.y0(), l.seconds(), l.speed()));
            }
        }
        return List.copyOf(out);
    }

    private static double[] floats(String text, int n, double[] dflt) {
        if (text == null || text.isBlank()) {
            return dflt;
        }
        double[] v = Numbers.floats(text);
        return v.length < n ? dflt : java.util.Arrays.copyOf(v, n);
    }

    private static double arc(double[] p0, double[] c1, double[] p3, double[] c0) {
        double[] p1 = {p0[0] + c1[0], p0[1] + c1[1]};
        double[] p2 = {p3[0] + c0[0], p3[1] + c0[1]};
        double len = 0;
        double px = p0[0];
        double py = p0[1];
        for (int i = 1; i <= ARC_STEPS; i++) {
            double t = i / (double) ARC_STEPS;
            double u = 1 - t;
            double x = u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0];
            double y = u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1];
            len += Math.hypot(x - px, y - py);
            px = x;
            py = y;
        }
        return len;
    }
}
