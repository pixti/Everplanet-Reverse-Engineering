package dev.everplanet.server.data;

/**
 * Number conversions that must give the same result as the Python reference (and so as the captures it was checked
 * against). Each one documents the Python expression it reproduces.
 */
public final class Numbers {

    private Numbers() {
    }

    /** Python {@code round(x)}: round half to EVEN (Java's Math.round rounds half up - 2.5 would become 3, not 2). */
    public static long pyRound(double x) {
        return (long) Math.rint(x);
    }

    /** Python {@code int(x)} of a float: truncation toward zero. */
    public static long trunc(double x) {
        return (long) x;
    }

    /**
     * Python {@code struct.unpack('<f', struct.pack('<f', float(text)))}: text -> double -> nearest float32.
     * {@code Float.parseFloat} rounds the decimal text to float32 directly, which differs from this two-step rounding
     * for rare inputs; the reference (and the captured client values) used the two-step form.
     */
    public static float f32(String text) {
        return (float) Double.parseDouble(text.trim());
    }

    /** a double rounded to float32 and widened back (Python {@code _f32(x)} helpers). */
    public static double f32(double x) {
        return (float) x;
    }

    /** the float32 whose bit pattern is the low 32 bits of {@code bits} (Python {@code _f32(int)}). */
    public static double f32Bits(long bits) {
        return Float.intBitsToFloat((int) bits);
    }

    /** "x y z" -> doubles (Python {@code [float(v) for v in s.split()]}); empty array for null / blank. */
    public static double[] floats(String s) {
        if (s == null || s.isBlank()) {
            return new double[0];
        }
        String[] p = s.trim().split("\\s+");
        double[] out = new double[p.length];
        for (int i = 0; i < p.length; i++) {
            out[i] = Double.parseDouble(p[i]);
        }
        return out;
    }

    /** map file probability "P1048576" -> 1048576 (out of 2^20); anything else 0 (Python {@code _pb}). */
    public static long pb(String v) {
        if (v != null && v.length() > 1 && v.charAt(0) == 'P' && v.substring(1).chars().allMatch(Character::isDigit)) {
            return Long.parseLong(v.substring(1));
        }
        return 0;
    }

    /** Python {@code str.isdigit()} for ASCII text. */
    public static boolean isDigits(String s) {
        return s != null && !s.isEmpty() && s.chars().allMatch(c -> c >= '0' && c <= '9');
    }
}
