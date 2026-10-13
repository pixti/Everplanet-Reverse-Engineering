package dev.everplanet.server.collision;

import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Walls of a map from the game's own data (Python reference tools/collision/world.build_walls / model_walls):
 * <ul>
 *   <li>mesh / block: near-vertical triangles (|normal z| < 0.5, height >= 0.3) of every collision mesh of every
 *       self-closing MoProp, projected to the 2D segment between their two most distant points</li>
 *   <li>mopath: MoPath id="block*" polylines, cubic Bezier through the vertex control points (8 steps per segment,
 *       tessellation count UNKNOWN)</li>
 *   <li>border: chunkCountX x 8 by chunkCountY x 8 world units</li>
 * </ul>
 */
public final class WallBuilder {

    static final double MOPATH_ZMIN = -30.0;
    static final double MOPATH_ZMAX = 30.0;
    static final int BEZIER_STEPS = 8;

    private final ModelLibrary models;

    public WallBuilder(ModelLibrary models) {
        this.models = models;
    }

    public List<CollisionWorld.Wall> build(Path mapFile) {
        XmlFile x = XmlFile.load(mapFile);
        List<CollisionWorld.Wall> walls = new ArrayList<>();
        int ent = 0;
        for (Element p : x.all("MoProp")) {
            if (hasElementChild(p)) {
                continue;                                   // the reference reads self-closing MoProps only
            }
            ent++;
            List<ModelLibrary.ModelMesh> ms = models.meshes(p.getAttribute("propPath"));
            if (ms.isEmpty()) {
                continue;
            }
            double[] pos = Transform.floats(p.getAttribute("pos"), 3, new double[] {0, 0, 0}).clone();
            pos[2] += attrDouble(p, "heightOffset", 0);
            Transform ptf = Transform.ofPlacement(pos, Transform.floats(attr(p, "orient"), 4, null), attrDouble(p, "scale", 1));
            for (ModelLibrary.ModelMesh m : ms) {
                if (!m.collision()) {
                    continue;
                }
                String kind = m.name().equals("$block") ? "block" : "mesh";
                Transform w = ptf.child(m.tf());
                double[][] wv = new double[m.verts().length][];
                for (int i = 0; i < wv.length; i++) {
                    wv[i] = w.apply(m.verts()[i]);
                }
                for (int[] t : m.tris()) {
                    double[] seg = steepSegment(wv[t[0]], wv[t[1]], wv[t[2]]);
                    if (seg != null) {
                        walls.add(new CollisionWorld.Wall(seg[0], seg[1], seg[2], seg[3], seg[4], seg[5], pos[2], kind, p.getAttribute("propPath"), ent));
                    }
                }
            }
        }
        for (Element mp : x.all("MoPath")) {
            String id = mp.getAttribute("id");
            if (id.length() < 5 || !id.substring(0, 5).equalsIgnoreCase("block")) {
                continue;
            }
            List<double[]> pts = mopath(mp);
            int cat = id.length() > 5 && id.charAt(5) == '1' ? 1 : 0;
            for (int i = 0; i + 1 < pts.size(); i++) {
                double[] a = pts.get(i);
                double[] b = pts.get(i + 1);
                if ((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) > 1e-8) {
                    walls.add(new CollisionWorld.Wall(a[0], a[1], b[0], b[1], MOPATH_ZMIN, MOPATH_ZMAX, 0.0, "mopath", id + "/cat" + cat, -1));
                }
            }
        }
        Element map = x.first("Map");
        if (map != null && !map.getAttribute("chunkCountX").isEmpty() && !map.getAttribute("chunkCountY").isEmpty()) {
            double w = Integer.parseInt(map.getAttribute("chunkCountX")) * 8.0;
            double h = Integer.parseInt(map.getAttribute("chunkCountY")) * 8.0;
            double[][] edges = {{0, 0, w, 0}, {w, 0, w, h}, {w, h, 0, h}, {0, h, 0, 0}};
            for (double[] e : edges) {
                walls.add(new CollisionWorld.Wall(e[0], e[1], e[2], e[3], MOPATH_ZMIN, MOPATH_ZMAX, 0.0, "border", "map", -2));
            }
        }
        return walls;
    }

    /**
     * walls of one placed model cut at the body band above its base (pos z + STEP .. + HEIGHT) - server-placed entities
     * (reactor gates / bars) whose model changes with their state.
     */
    public List<CollisionWorld.Wall> modelWalls(String model, double[] pos, double[] orient, double scale, int ent) {
        List<ModelLibrary.ModelMesh> ms = models.meshes(model);
        List<CollisionWorld.Wall> out = new ArrayList<>();
        Transform ptf = Transform.ofPlacement(pos, orient, scale);
        double z0 = pos[2] + CollisionWorld.STEP;
        double z1 = pos[2] + CollisionWorld.HEIGHT;
        for (ModelLibrary.ModelMesh m : ms) {
            if (!m.collision()) {
                continue;
            }
            Transform w = ptf.child(m.tf());
            double[][] wv = new double[m.verts().length][];
            for (int i = 0; i < wv.length; i++) {
                wv[i] = w.apply(m.verts()[i]);
            }
            for (int[] t : m.tris()) {
                double[] seg = bandSegment(wv[t[0]], wv[t[1]], wv[t[2]], z0, z1);
                if (seg != null) {
                    out.add(new CollisionWorld.Wall(seg[0], seg[1], seg[2], seg[3], seg[4], seg[5], pos[2], "entity", model, ent));
                }
            }
        }
        return out;
    }

    private static boolean hasElementChild(Element e) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                return true;
            }
        }
        return false;
    }

    private static String attr(Element e, String name) {
        return e.hasAttribute(name) ? e.getAttribute(name) : null;
    }

    private static double attrDouble(Element e, String name, double dflt) {
        String v = e.getAttribute(name);
        return v.isEmpty() ? dflt : Double.parseDouble(v);
    }

    private static List<double[]> mopath(Element mp) {
        double[] off = Transform.floats(attr(mp, "pos"), 3, new double[] {0, 0, 0});
        boolean circular = false;
        List<double[][]> vs = new ArrayList<>();
        for (Element e : XmlFile.all(mp, "*")) {
            if ("1".equals(e.getAttribute("isCircular"))) {
                circular = true;
            }
        }
        for (Element v : XmlFile.all(mp, "Vertex")) {
            if (hasElementChild(v)) {
                continue;                                   // the reference reads self-closing Vertex elements only
            }
            double[] p = Transform.floats(v.getAttribute("pos"), 3, new double[] {0, 0, 0});
            vs.add(new double[][] {{p[0] + off[0], p[1] + off[1]}, Transform.floats(attr(v, "control0"), 2, new double[] {0, 0}),
                    Transform.floats(attr(v, "control1"), 2, new double[] {0, 0})});
        }
        List<double[]> pts = new ArrayList<>();
        if (vs.size() < 2) {
            return pts;
        }
        pts.add(vs.get(0)[0]);
        int n = vs.size();
        int pairs = circular ? n : n - 1;
        for (int i = 0; i < pairs; i++) {
            double[][] a = vs.get(i);
            double[][] b = vs.get((i + 1) % n);
            pts.addAll(bezier(a[0], a[2], b[0], b[1]));
        }
        return pts;
    }

    private static List<double[]> bezier(double[] p0, double[] c1, double[] p3, double[] c0) {
        double[] p1 = {p0[0] + c1[0], p0[1] + c1[1]};
        double[] p2 = {p3[0] + c0[0], p3[1] + c0[1]};
        List<double[]> out = new ArrayList<>();
        for (int i = 1; i <= BEZIER_STEPS; i++) {
            double t = i / (double) BEZIER_STEPS;
            double u = 1 - t;
            out.add(new double[] {u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
                    u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1]});
        }
        return out;
    }

    /** the 2D extent of a near-vertical triangle {x0, y0, x1, y1, zmin, zmax}, or null. */
    static double[] steepSegment(double[] a, double[] b, double[] c) {
        double ux = b[0] - a[0];
        double uy = b[1] - a[1];
        double uz = b[2] - a[2];
        double vx = c[0] - a[0];
        double vy = c[1] - a[1];
        double vz = c[2] - a[2];
        double nx = uy * vz - uz * vy;
        double ny = uz * vx - ux * vz;
        double nz = ux * vy - uy * vx;
        double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nl == 0) {
            return null;
        }
        double zmin = Math.min(a[2], Math.min(b[2], c[2]));
        double zmax = Math.max(a[2], Math.max(b[2], c[2]));
        if (Math.abs(nz / nl) >= 0.5 || zmax - zmin < 0.3) {
            return null;
        }
        double[][] far = farthest(List.of(a, b, c));
        if (far == null) {
            return null;
        }
        return new double[] {far[0][0], far[0][1], far[1][0], far[1][1], zmin, zmax};
    }

    /** the two points with the largest 2D distance (first maximum, Python max() order), or null when all coincide. */
    private static double[][] farthest(List<double[]> pts) {
        double best = -1;
        double[][] pair = null;
        for (double[] p : pts) {
            for (double[] q : pts) {
                double d = (p[0] - q[0]) * (p[0] - q[0]) + (p[1] - q[1]) * (p[1] - q[1]);
                if (d > best) {
                    best = d;
                    pair = new double[][] {p, q};
                }
            }
        }
        return best <= 1e-6 ? null : pair;
    }

    private static List<double[]> clipZ(List<double[]> poly, double z, boolean keepAbove) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < poly.size(); i++) {
            double[] p = poly.get(i);
            double[] q = poly.get((i + 1) % poly.size());
            boolean pin = keepAbove ? p[2] >= z : p[2] <= z;
            boolean qin = keepAbove ? q[2] >= z : q[2] <= z;
            if (pin) {
                out.add(p);
            }
            if (pin != qin && q[2] != p[2]) {
                double t = (z - p[2]) / (q[2] - p[2]);
                out.add(new double[] {p[0] + t * (q[0] - p[0]), p[1] + t * (q[1] - p[1]), z});
            }
        }
        return out;
    }

    /** the part of a near-vertical triangle inside the band z0..z1 (keeps door openings), or null. */
    static double[] bandSegment(double[] a, double[] b, double[] c, double z0, double z1) {
        if (steepSegment(a, b, c) == null) {
            return null;
        }
        List<double[]> poly = clipZ(clipZ(List.of(a, b, c), z0, true), z1, false);
        if (poly.size() < 2) {
            return null;
        }
        double[][] far = farthest(poly);
        return far == null ? null : new double[] {far[0][0], far[0][1], far[1][0], far[1][1], z0, z1};
    }
}
