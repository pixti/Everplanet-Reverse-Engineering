package dev.everplanet.server.collision;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client container formats needed to read prop models (Python reference tools/epcrypt.py, tools/collision/xdic.py;
 * reversed from the Thai GameClient.exe the::ChiFs):
 * <pre>
 * cipher   plain[i] = c[i] ^ ks(key + i) ^ acc, acc += plain[i] (dwords; tail bytes with ks(key + n) and acc)
 *          ks(k) = T0[k & ff] ^ T1[k >> 8 & ff] ^ T2[k >> 16 & ff] ^ T3[k >> 24]   (tools/chi_keytab.bin, 4 x 256 u32)
 * QuickLZ  0xaf3000 / 0xaf2ac0 (level-3 opcodes + RLE)
 * BML      binary XML: [u8 1][str tag][i32 n](str, str) x n [i32 n] child x n; 8 = text, 3 = comment;
 *          str = i32 n: n > 0 UTF-16 chars (interned), 0 '', n < 0 table[-n-1]
 * XDIC     ['XDIC'][8 subtype][u32 n][n x 12 B table (cipher key 0xf491a012): u32 id, u32 fourcc, u32 size][chunks]
 *          chunk = ['R' raw | 'Z' QuickLZ | other: raw incl. the first byte]
 * </pre>
 */
public final class ChiFormats {

    static final int XDIC_KEY = 0xf491a012;

    private final int[][] tab;

    private ChiFormats(int[][] tab) {
        this.tab = tab;
    }

    /** the cipher with the client key table file (4096 bytes). */
    public static ChiFormats load(Path keyTable) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(keyTable)).order(ByteOrder.LITTLE_ENDIAN);
        if (b.capacity() != 4096) {
            throw new IOException("key table must be 4096 bytes: " + keyTable);
        }
        int[][] t = new int[4][256];
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 256; j++) {
                t[i][j] = b.getInt();
            }
        }
        return new ChiFormats(t);
    }

    /** the client keystream word of a counter (also the hit roll table of 0xa030f0: T0..T3 at 0xd18e98, identical bytes). */
    public int keystream(int k) {
        return ks(k);
    }

    private int ks(int k) {
        return tab[0][k & 0xff] ^ tab[1][(k >>> 8) & 0xff] ^ tab[2][(k >>> 16) & 0xff] ^ tab[3][k >>> 24];
    }

    public byte[] decrypt(byte[] src, int key) {
        int n = src.length / 4;
        ByteBuffer in = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = ByteBuffer.allocate(src.length).order(ByteOrder.LITTLE_ENDIAN);
        int acc = 0;
        for (int i = 0; i < n; i++) {
            int p = in.getInt(i * 4) ^ ks(key + i) ^ acc;
            out.putInt(i * 4, p);
            acc += p;
        }
        if (src.length % 4 != 0) {
            int k = ks(key + n);
            for (int i = 0; i < src.length % 4; i++) {
                out.put(n * 4 + i, (byte) (src[n * 4 + i] ^ (k >>> (8 * i)) ^ (acc >>> (8 * i))));
            }
        }
        return out.array();
    }

    // ---- QuickLZ ------------------------------------------------------------------------------------------------------

    private static final int[] LITN = {4, 0, 1, 0, 2, 0, 1, 0, 3, 0, 1, 0, 2, 0, 1, 0};

    private static int u32(byte[] b, int o) {
        if (o + 4 > b.length) {
            int v = 0;
            for (int i = 3; i >= 0; i--) {
                v = v << 8 | (o + i < b.length ? b[o + i] & 0xff : 0xff);   // out of range reads as 0xff (original)
            }
            return v;
        }
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    private static byte byteAt(byte[] b, int i) {
        return i < b.length ? b[i] : (byte) 0xff;
    }

    public static byte[] qlzDecompress(byte[] src) {
        int flags = src[0] & 0xff;
        int hl = (flags & 2) != 0 ? 9 : 3;
        int size = hl == 9 ? u32(src, 5) : src[2] & 0xff;
        if ((flags & 1) == 0) {
            return Arrays.copyOfRange(src, hl, hl + size);
        }
        int s = hl;
        if (size < 4) {
            return Arrays.copyOfRange(src, s + 4, s + 4 + size);
        }
        byte[] dst = new byte[size];
        int d = 0;
        long cword = 1;
        while (d < size - 4) {
            if (cword == 1) {
                cword = (u32(src, s) & 0xffffffffL) | 0x80000000L;
                s += 4;
            }
            int fetch = u32(src, s);
            if ((cword & 1) != 0) {
                cword >>>= 1;
                long off;
                long ml;
                if ((fetch & 3) == 0) {
                    off = (fetch >>> 2) & 0x3f;
                    ml = 3;
                    s += 1;
                } else if ((fetch & 2) == 0) {
                    off = (fetch >>> 2) & 0x3fff;
                    ml = 3;
                    s += 2;
                } else if ((fetch & 1) == 0) {
                    ml = ((fetch >>> 2) & 0xf) + 3;
                    off = (fetch >>> 6) & 0x3ff;
                    s += 2;
                } else if ((fetch & 4) == 0) {
                    ml = ((fetch >>> 3) & 0x1f) + 3;
                    off = (fetch >>> 8) & 0xffff;
                    s += 3;
                } else if ((fetch & 8) == 0) {
                    off = fetch >>> 15;
                    if (off != 0) {
                        ml = ((fetch >>> 4) & 0x7ff) + 3;
                        s += 4;
                    } else {
                        ml = u32(src, s + 4) & 0xffffffffL;
                        off = u32(src, s + 8) & 0xffffffffL;
                        s += 12;
                    }
                } else {
                    ml = (fetch >>> 4) & 0xfff;
                    byte b = (byte) (fetch >>> 16);
                    if (ml != 0) {
                        s += 3;
                    } else {
                        ml = u32(src, s + 3) & 0xffffffffL;
                        s += 7;
                    }
                    for (long i = 0; i < ml; i++) {
                        dst[d++] = b;
                    }
                    continue;
                }
                if (off == 0 || off > d) {
                    throw new IllegalArgumentException("bad QuickLZ match offset " + off + " at " + d);
                }
                int st = d - (int) off;
                for (int i = 0; i < ml; i++) {
                    dst[d++] = dst[st + i];
                }
            } else {
                int n = LITN[(int) (cword & 0xf)];
                for (int i = 0; i < n && d < size; i++) {
                    dst[d++] = byteAt(src, s + i);
                }
                s += n;
                cword >>>= n;
            }
        }
        while (d < size) {
            if (cword == 1) {
                cword = 0x80000000L;
                s += 4;
            }
            dst[d++] = byteAt(src, s++);
            cword >>>= 1;
        }
        return dst;
    }

    // ---- binary XML ---------------------------------------------------------------------------------------------------

    /** a binary XML element ({@code #text} / {@code #comment} nodes carry their value as attribute "value"). */
    public record Node(String tag, Map<String, String> attrs, List<Node> children) {

        public boolean isElement() {
            return !tag.startsWith("#");
        }

        public String attr(String name) {
            return attrs.get(name);
        }
    }

    public static Node parseBml(byte[] buf) {
        int[] pos = {0};
        List<String> table = new ArrayList<>();
        Node root = node(buf, pos, table);
        if (pos[0] != buf.length) {
            throw new IllegalArgumentException("trailing " + (buf.length - pos[0]) + " bytes after the binary XML");
        }
        return root;
    }

    private static int i32(byte[] b, int[] pos) {
        int v = u32(b, pos[0]);
        pos[0] += 4;
        return v;
    }

    private static String str(byte[] b, int[] pos, List<String> table) {
        int n = i32(b, pos);
        if (n > 0) {
            String s = new String(b, pos[0], 2 * n, StandardCharsets.UTF_16LE);
            pos[0] += 2 * n;
            table.add(s);
            return s;
        }
        return n == 0 ? "" : table.get(-n - 1);
    }

    private static Node node(byte[] b, int[] pos, List<String> table) {
        int t = b[pos[0]++] & 0xff;
        if (t == 8 || t == 3) {
            return new Node(t == 8 ? "#text" : "#comment", Map.of("value", str(b, pos, table)), List.of());
        }
        if (t != 1) {
            throw new IllegalArgumentException("unknown binary XML node type " + t + " at " + (pos[0] - 1));
        }
        String tag = str(b, pos, table);
        int na = i32(b, pos);
        Map<String, String> attrs = new LinkedHashMap<>();
        for (int i = 0; i < na; i++) {
            String k = str(b, pos, table);
            attrs.put(k, str(b, pos, table));
        }
        int nc = i32(b, pos);
        List<Node> kids = new ArrayList<>(nc);
        for (int i = 0; i < nc; i++) {
            kids.add(node(b, pos, table));
        }
        return new Node(tag, attrs, kids);
    }

    // ---- XDIC ---------------------------------------------------------------------------------------------------------

    /** one XDIC chunk: id, fourcc type, payload (after the R / Z mark). */
    public record Chunk(int id, String type, byte[] data) {
    }

    public List<Chunk> xdicChunks(byte[] data) {
        if (data.length < 16 || data[0] != 'X' || data[1] != 'D' || data[2] != 'I' || data[3] != 'C') {
            throw new IllegalArgumentException("not an XDIC container");
        }
        int n = u32(data, 12);
        byte[] t = decrypt(Arrays.copyOfRange(data, 16, 16 + n * 12), XDIC_KEY);
        int p = 16 + n * 12;
        List<Chunk> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int id = u32(t, i * 12);
            int typ = u32(t, i * 12 + 4);
            int sz = u32(t, i * 12 + 8);
            byte[] raw = Arrays.copyOfRange(data, p, p + sz);
            p += sz;
            byte[] body;
            if (raw.length > 0 && raw[0] == 'R') {
                body = Arrays.copyOfRange(raw, 1, raw.length);
            } else if (raw.length > 0 && raw[0] == 'Z') {
                body = qlzDecompress(Arrays.copyOfRange(raw, 1, raw.length));
            } else {
                body = raw;
            }
            String type = new String(new byte[] {(byte) (typ >>> 24), (byte) (typ >>> 16), (byte) (typ >>> 8), (byte) typ}, StandardCharsets.ISO_8859_1);
            out.add(new Chunk(id, type, body));
        }
        return out;
    }

    /** positions and triangle indices of a MESH chunk (Python xdic.decode_mesh layout, LIKELY by bounding boxes). */
    public record Mesh(float[][] verts, int[][] tris) {
    }

    public static Mesh decodeMesh(byte[] data) {
        int nv = u32(data, 3);
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        float[][] verts = new float[nv][3];
        for (int i = 0; i < nv; i++) {
            for (int k = 0; k < 3; k++) {
                verts[i][k] = b.getFloat(11 + 12 * i + 4 * k);
            }
        }
        int[][] tris = new int[0][];
        for (int i = data.length - 3; i > 11 + 12 * nv - 1; i--) {
            if ((data[i] & 0xff) == 0x31) {
                int n = (data[i + 1] & 0xff) | (data[i + 2] & 0xff) << 8;
                int rest = data.length - (i + 3 + 2 * n);
                if (n != 0 && n % 3 == 0 && rest >= 0 && rest <= 8) {
                    int[] idx = new int[n];
                    int max = 0;
                    for (int k = 0; k < n; k++) {
                        idx[k] = b.getShort(i + 3 + 2 * k) & 0xffff;
                        max = Math.max(max, idx[k]);
                    }
                    if (max < nv) {
                        tris = new int[n / 3][];
                        for (int k = 0; k < n / 3; k++) {
                            tris[k] = new int[] {idx[3 * k], idx[3 * k + 1], idx[3 * k + 2]};
                        }
                        break;
                    }
                }
            }
        }
        return new Mesh(verts, tris);
    }
}
