package dev.everplanet.server.planet;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * K CropTable (57 crops): seed item -> crop, soil use, growth steps, harvest results by quality (Fair / Good / Superb,
 * CropResultItem [item][count min max][pb = probability x 2^20]). T3 2nd capture: seed 304009005 -> crop 10015014
 * '1등급 장미', soil 1,000 -> 750 (consumeResSoil 250), harvest after its 3 x 10 min steps = Superb 3 / 4 / 3.
 */
public final class CropData {

    /** one harvest result line. */
    public record Result(long item, int min, int max, double chance) {
    }

    /** a crop. */
    public record Crop(long id, String name, long seed, int soil, long growMs, List<Result> fair, List<Result> good, List<Result> superb) {
    }

    private static final Pattern DURATION = Pattern.compile("\\+(\\d+)T(\\d+):(\\d+):(\\d+)");

    private final Lazy<Map<Long, Crop>> bySeed;

    public CropData(DataRoot root) {
        this.bySeed = Lazy.of(() -> load(root));
    }

    public Crop bySeed(long seedItem) {
        return bySeed.get().get(seedItem);
    }

    public Crop byId(long crop) {
        for (Crop c : bySeed.get().values()) {
            if (c.id() == crop) {
                return c;
            }
        }
        return null;
    }

    static long durationMs(String s) {
        Matcher m = DURATION.matcher(s == null ? "" : s);
        if (!m.matches()) {
            return 0;
        }
        return ((Long.parseLong(m.group(1)) * 24 + Long.parseLong(m.group(2))) * 3600 + Long.parseLong(m.group(3)) * 60 + Long.parseLong(m.group(4))) * 1000;
    }

    private static List<Result> results(Element crop, String tag) {
        List<Result> out = new ArrayList<>();
        Element h = XmlFile.first(crop, tag);
        if (h == null) {
            return out;
        }
        for (Element r : XmlFile.all(h, "CropResultItem")) {
            String[] mm = r.getAttribute("itemCountMinMax").trim().split("\\s+");
            String pb = r.getAttribute("pb");
            double chance = pb.startsWith("P") ? Long.parseLong(pb.substring(1)) / 1048576.0 : 1.0;
            if (!r.getAttribute("needBuffMask").isEmpty()) {
                continue;                     // extra drops behind a buff mask (UNKNOWN buffs): not given
            }
            out.add(new Result(Long.parseLong(r.getAttribute("itemId")), Integer.parseInt(mm[0]), Integer.parseInt(mm[mm.length - 1]), chance));
        }
        return out;
    }

    private static Map<Long, Crop> load(DataRoot root) {
        Map<Long, Crop> out = new HashMap<>();
        if (!root.exists("extracted/official/GameDb/@kr/CropTable.bml.xml")) {
            return out;
        }
        for (Element c : root.kGameDb("CropTable").all("Crop")) {
            long grow = 0;
            for (Element st : XmlFile.all(c, "Step")) {
                grow += durationMs(st.getAttribute("duration"));
            }
            Crop crop = new Crop(Long.parseLong(c.getAttribute("id")), c.getAttribute("name"), Long.parseLong(c.getAttribute("seedItemId")),
                    Integer.parseInt(c.getAttribute("consumeResSoil")), grow, results(c, "HarvestFair"), results(c, "HarvestGood"),
                    results(c, "HarvestSuperb"));
            out.put(crop.seed(), crop);
        }
        return out;
    }
}
