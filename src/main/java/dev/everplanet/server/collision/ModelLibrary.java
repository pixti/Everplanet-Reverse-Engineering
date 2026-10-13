package dev.everplanet.server.collision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Collision meshes of prop models (Python reference tools/collision/geometry.model_meshes): {@code <propPath>.xs} =
 * XDIC with chunk 0 = header (geometryBaseXdicId), chunk 1 = scene graph (BML), MESH chunks = geometry. A mesh is
 * collision when the client flags it: a named node gets flag = name starts with '$', an unnamed node inherits
 * (Thai 0xb62be0 / K 0xb617f0). Unreadable models give no meshes (cached like the reference).
 */
public final class ModelLibrary {

    /** one mesh of a model in model space. */
    public record ModelMesh(String name, Transform tf, boolean collision, float[][] verts, int[][] tris) {
    }

    private final Path dataRoot;
    private final ChiFormats formats;
    private final Map<String, List<ModelMesh>> cache = new ConcurrentHashMap<>();

    /** @param dataRoot extracted/official of the reference project */
    public ModelLibrary(Path dataRoot, ChiFormats formats) {
        this.dataRoot = dataRoot;
        this.formats = formats;
    }

    public List<ModelMesh> meshes(String propPath) {
        return cache.computeIfAbsent(propPath, this::load);
    }

    static boolean collisionFlag(String name, boolean parent) {
        return name.isEmpty() ? parent : name.startsWith("$");
    }

    private List<ModelMesh> load(String propPath) {
        Path f = dataRoot.resolve(propPath.replace('\\', '/') + ".xs");
        if (!Files.isRegularFile(f)) {
            return List.of();
        }
        List<ModelMesh> out = new ArrayList<>();
        try {
            List<ChiFormats.Chunk> cs = formats.xdicChunks(Files.readAllBytes(f));
            ChiFormats.Node head = ChiFormats.parseBml(cs.get(0).data());
            String b = head.attr("geometryBaseXdicId");
            int base = b == null || b.isEmpty() ? 0 : Integer.parseInt(b);
            Map<Integer, ChiFormats.Chunk> geo = new HashMap<>();
            for (ChiFormats.Chunk c : cs) {
                if (c.type().equals("MESH")) {
                    geo.put(c.id(), c);
                }
            }
            walk(ChiFormats.parseBml(cs.get(1).data()), Transform.IDENTITY, false, base, geo, out);
        } catch (IOException | RuntimeException e) {
            return List.copyOf(out);          // the reference keeps what was read before the error
        }
        return List.copyOf(out);
    }

    private static void walk(ChiFormats.Node el, Transform tf, boolean coll, int base, Map<Integer, ChiFormats.Chunk> geo, List<ModelMesh> out) {
        for (ChiFormats.Node ch : el.children()) {
            if (!ch.isElement()) {
                continue;
            }
            Transform t2 = tf.child(Transform.ofNode(ch.attrs()));
            String nm = ch.attrs().getOrDefault("name", "");
            boolean c2 = collisionFlag(nm, coll);
            String gi = ch.attr("geometryIdx");
            if (ch.tag().equals("SiMesh") && gi != null) {
                ChiFormats.Chunk g = geo.get(base + Integer.parseInt(gi));
                if (g != null) {
                    try {
                        byte[] d = g.data().length > 0 && g.data()[0] == 0x03 ? ChiFormats.qlzDecompress(g.data()) : g.data();
                        ChiFormats.Mesh m = ChiFormats.decodeMesh(d);
                        out.add(new ModelMesh(nm, t2, c2, m.verts(), m.tris()));
                    } catch (RuntimeException e) {
                        // undecodable mesh: skipped (reference: except: pass)
                    }
                }
            }
            walk(ch, t2, c2, base, geo, out);
        }
    }
}
