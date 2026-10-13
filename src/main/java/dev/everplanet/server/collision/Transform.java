package dev.everplanet.server.collision;

import dev.everplanet.server.data.Numbers;

import java.util.Map;

/**
 * Affine transform (translate, rotate quaternion w x y z, scale) composed parent x child - Python reference
 * tools/collision/prop_collision.Tf (scale composition assumes uniform parent scale: props are uniform).
 */
public record Transform(double[] t, double[] q, double[] s) {

    public static final Transform IDENTITY = new Transform(new double[] {0, 0, 0}, new double[] {1, 0, 0, 0}, new double[] {1, 1, 1});

    static double[] rotate(double[] q, double[] v) {
        double w = q[0];
        double x = q[1];
        double y = q[2];
        double z = q[3];
        double tx = 2 * (y * v[2] - z * v[1]);
        double ty = 2 * (z * v[0] - x * v[2]);
        double tz = 2 * (x * v[1] - y * v[0]);
        return new double[] {v[0] + w * tx + (y * tz - z * ty), v[1] + w * ty + (z * tx - x * tz), v[2] + w * tz + (x * ty - y * tx)};
    }

    public double[] apply(double[] p) {
        double[] r = rotate(q, new double[] {p[0] * s[0], p[1] * s[1], p[2] * s[2]});
        return new double[] {r[0] + t[0], r[1] + t[1], r[2] + t[2]};
    }

    public double[] apply(float[] p) {
        return apply(new double[] {p[0], p[1], p[2]});
    }

    /** this x c: p -> this(c(p)). */
    public Transform child(Transform c) {
        double[] tt = apply(c.t);
        double w1 = q[0];
        double x1 = q[1];
        double y1 = q[2];
        double z1 = q[3];
        double w2 = c.q[0];
        double x2 = c.q[1];
        double y2 = c.q[2];
        double z2 = c.q[3];
        double[] qq = {w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2, w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
                w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2, w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2};
        return new Transform(tt, qq, new double[] {s[0] * c.s[0], s[1] * c.s[1], s[2] * c.s[2]});
    }

    /** a scene node's translate / rotate / scale attributes. */
    public static Transform ofNode(Map<String, String> attrs) {
        return new Transform(floats(attrs.get("translate"), 3, new double[] {0, 0, 0}), floats(attrs.get("rotate"), 4, new double[] {1, 0, 0, 0}),
                floats(attrs.get("scale"), 3, new double[] {1, 1, 1}));
    }

    /** a placed prop: position, orient (w x y z), uniform scale. */
    public static Transform ofPlacement(double[] pos, double[] orient, double scale) {
        return new Transform(new double[] {pos[0], pos[1], pos[2]}, orient == null ? new double[] {1, 0, 0, 0} : orient, new double[] {scale, scale, scale});
    }

    /** "1 2 3" / "m(1 2 3)" style float lists, the first n values, or the default when absent. */
    static double[] floats(String text, int n, double[] dflt) {
        if (text == null || text.isBlank()) {
            return dflt;
        }
        double[] v = Numbers.floats(text.replace("m(", "").replace("M(", "").replace(")", ""));
        if (v.length < n) {
            return dflt;
        }
        double[] out = new double[n];
        System.arraycopy(v, 0, out, 0, n);
        return out;
    }
}
