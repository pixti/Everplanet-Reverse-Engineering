package dev.everplanet.server.collision;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.world.MapCatalog;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The Java collision world against the Python reference tools/collision/world.py (golden/python-collision.json,
 * exported with numpy): wall counts per kind, a wall sample and 300 random collide-and-slide moves per map.
 */
class CollisionGoldenTest {

    private static JsonNode golden;
    private static WallBuilder builder;
    private static MapCatalog catalog;
    private static DataRoot root;

    @BeforeAll
    static void load() throws IOException {
        golden = ReferenceData.goldenFile("python-collision.json").path("maps");
        root = new DataRoot(ReferenceData.require("tools/chi_keytab.bin").getParent().getParent());
        builder = new WallBuilder(new ModelLibrary(root.resolve("extracted/official"), ChiFormats.load(root.resolve("tools/chi_keytab.bin"))));
        catalog = new MapCatalog(root);
    }

    private static Path mapFile(long m) {
        return root.resolve(catalog.row(m).path("sources").path("K_map_file").asText());
    }

    private static void close(double want, double got, String what) {
        assertEquals(want, got, 1e-6 * Math.max(1, Math.abs(want)), what);
    }

    @Test
    void everyMapMatchesPython() {
        golden.properties().forEach(e -> {
            long m = Long.parseLong(e.getKey());
            JsonNode g = e.getValue();
            CollisionWorld cw = new CollisionWorld(m, builder.build(mapFile(m)));
            Map<String, Integer> want = new TreeMap<>();
            g.path("stats").properties().forEach(s -> want.put(s.getKey(), s.getValue().asInt()));
            assertEquals(want, new TreeMap<>(cw.stats()), "map " + m + " wall counts");

            List<CollisionWorld.Wall> ws = new ArrayList<>(cw.walls());
            ws.sort(Comparator.comparing(CollisionWorld.Wall::kind).thenComparingDouble(CollisionWorld.Wall::x0).thenComparingDouble(CollisionWorld.Wall::y0)
                    .thenComparingDouble(CollisionWorld.Wall::x1).thenComparingDouble(CollisionWorld.Wall::y1));
            int step = Math.max(1, ws.size() / 60);
            JsonNode sample = g.path("sample");
            for (int i = 0; i < sample.size(); i++) {
                JsonNode s = sample.get(i);
                CollisionWorld.Wall w = ws.get(i * step);
                String k = "map " + m + " wall " + i * step;
                assertEquals(s.get(0).asText(), w.kind(), k);
                close(s.get(1).asDouble(), w.x0(), k + " x0");
                close(s.get(2).asDouble(), w.y0(), k + " y0");
                close(s.get(3).asDouble(), w.x1(), k + " x1");
                close(s.get(4).asDouble(), w.y1(), k + " y1");
                close(s.get(5).asDouble(), w.zmin(), k + " zmin");
                close(s.get(6).asDouble(), w.zmax(), k + " zmax");
                close(s.get(7).asDouble(), w.baseZ(), k + " base z");
                assertEquals(s.get(8).asInt(), w.ent(), k + " entity");
            }
            int n = 0;
            for (JsonNode mv : g.path("moves")) {
                double x0 = mv.get(0).asDouble();
                double y0 = mv.get(1).asDouble();
                double d = mv.get(2).asDouble();
                double a = mv.get(3).asDouble();
                CollisionWorld.MoveResult r = cw.move(x0, y0, x0 + d * Math.cos(a), y0 + d * Math.sin(a), null);
                String k = "map " + m + " move " + n++;
                close(mv.get(4).asDouble(), r.x(), k + " x");
                close(mv.get(5).asDouble(), r.y(), k + " y");
                assertEquals(mv.get(6).asInt(), r.hits().size(), k + " hits");
                assertEquals(mv.get(7).asInt(), r.path().size(), k + " path");
            }
        });
    }
}
