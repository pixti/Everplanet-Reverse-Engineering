package dev.everplanet.server.world;

import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A K client map file (extracted/official/Map/...bml.xml) for the objects the catalog does not carry:
 * MoDummy points ('#start', stop positions), MoRegion circles, MoBreakable barrels.
 */
public final class MapFile {

    /** a MoRegion circle the client tests itself (PuChaEsNotify); tag = its map file tag ('dungeonClearPortal' = where a cleared dungeon's exit portal stands), or "". */
    public record Region(long region, double[] pos, double radius, String tag) {

        public Region(long region, double[] pos, double radius) {
            this(region, pos, radius, "");
        }
    }

    /** a MoBreakable with its first BreakableSpawn candidate. */
    public record Breakable(int index, long breakableId, double[] pos, Long regenMs, float[] orient, float scale) {
    }

    private final Path path;
    private final Lazy<XmlFile> xml;

    /** a map file by path (event / room maps that have no map number). */
    public static MapFile of(Path path) {
        return new MapFile(path);
    }

    MapFile(Path path) {
        this.path = path;
        this.xml = Lazy.of(() -> XmlFile.load(path));
    }

    public Path path() {
        return path;
    }

    /** position of {@code <MoDummy id=name pos=...>}, or null. */
    public double[] dummy(String name) {
        for (Element e : xml.get().all("MoDummy")) {
            if (name.equals(e.getAttribute("id"))) {
                double[] p = Numbers.floats(e.getAttribute("pos"));
                return p.length >= 3 ? new double[] {p[0], p[1], p[2]} : null;
            }
        }
        return null;
    }

    public List<Region> regions() {
        List<Region> out = new ArrayList<>();
        for (Element e : xml.get().all("MoRegion")) {
            String id = e.getAttribute("regionId");
            double[] p = Numbers.floats(e.getAttribute("pos"));
            if (Numbers.isDigits(id) && p.length >= 3) {
                String r = e.getAttribute("radius");
                out.add(new Region(Long.parseLong(id), new double[] {p[0], p[1], p[2]}, r.isEmpty() ? 0 : Double.parseDouble(r), e.getAttribute("tag")));
            }
        }
        return out;
    }

    public List<Breakable> breakables() {
        List<Breakable> out = new ArrayList<>();
        int k = 0;
        for (Element e : xml.get().all("MoBreakable")) {
            Map<String, String> a = XmlFile.attributes(e);
            Element spawn = XmlFile.all(e, "*").stream().filter(c -> c.hasAttribute("breakableId")).findFirst().orElse(null);
            double[] p = Numbers.floats(a.get("pos"));
            if (spawn != null && p.length >= 3) {
                double[] o = Numbers.floats(a.get("orient"));
                float[] orient = o.length == 4 ? new float[] {(float) o[0], (float) o[1], (float) o[2], (float) o[3]} : null;
                String regen = a.get("regenTime");
                String scale = a.get("scale");
                out.add(new Breakable(k, Long.parseLong(spawn.getAttribute("breakableId")), new double[] {p[0], p[1], p[2]},
                        Numbers.isDigits(regen) ? Long.parseLong(regen) : null, orient,
                        scale == null || scale.isEmpty() ? 1f : (float) Double.parseDouble(scale)));
            }
            k++;
        }
        return out;
    }
}
