package dev.everplanet.server.item;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Planet item drops (K GameConstDb_StarDrop; T3 data audit W1 '행성 드롭 (전 행성 + 맵 그룹, 레벨 보간 확률)'):
 * StarItemDropTable isAllStar = every planet, mapGroupId = that group (n1 .. n7); each StarItemDrop [minLevel, maxLevel]
 * with minLevelPb / maxLevelPb (the chance at the two ends, linear between - LIKELY by the names) gives one of its items.
 * countryCode rows other than kr are skipped. One roll per row per kill.
 */
public final class StarDropData {

    private record Row(String group, int minLevel, double minPb, int maxLevel, double maxPb, List<Long> items) {
    }

    private final Lazy<List<Row>> rows;

    public StarDropData(DataRoot root) {
        this.rows = Lazy.of(() -> load(root));
    }

    private static List<Row> load(DataRoot root) {
        List<Row> out = new ArrayList<>();
        if (!root.exists(DataRoot.GAMEDB_K + "GameConstDb_StarDrop.bml.xml")) {
            return out;
        }
        for (Element t : root.kGameDb("GameConstDb_StarDrop").all("StarItemDropTable")) {
            String group = "true".equals(t.getAttribute("isAllStar")) ? "*" : t.getAttribute("mapGroupId");
            for (Element d : XmlFile.all(t, "StarItemDrop")) {
                String cc = d.getAttribute("countryCode");
                if (!cc.isEmpty() && !cc.contains("kr")) {
                    continue;
                }
                List<Long> items = new ArrayList<>();
                for (Element it : XmlFile.all(d, "Item")) {
                    items.add(Long.parseLong(it.getAttribute("id")));
                }
                if (!items.isEmpty()) {
                    out.add(new Row(group, Integer.parseInt(d.getAttribute("minLevel")), XmlFile.number(d.getAttribute("minLevelPb")),
                            Integer.parseInt(d.getAttribute("maxLevel")), XmlFile.number(d.getAttribute("maxLevelPb")), List.copyOf(items)));
                }
            }
        }
        return out;
    }

    /** the chance of a row at a monster level (0 outside its range). */
    static double chance(int minLevel, double minPb, int maxLevel, double maxPb, int level) {
        if (level < minLevel || level > maxLevel) {
            return 0;
        }
        return maxLevel == minLevel ? minPb : minPb + (maxPb - minPb) * (level - minLevel) / (double) (maxLevel - minLevel);
    }

    /** the planet drops of one kill in a map group (nN; null = only the every-planet rows). */
    public List<Long> roll(String group, int monsterLevel, RandomGenerator rng) {
        List<Long> out = new ArrayList<>();
        for (Row r : rows.get()) {
            if (!r.group().equals("*") && !r.group().equals(group)) {
                continue;
            }
            double p = chance(r.minLevel(), r.minPb(), r.maxLevel(), r.maxPb(), monsterLevel);
            if (p > 0 && rng.nextDouble() < p) {
                out.add(r.items().get(rng.nextInt(r.items().size())));
            }
        }
        return out;
    }

    public int rowCount() {
        return rows.get().size();
    }
}
