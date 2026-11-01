package dev.everplanet.server.item;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * 마석 rules of K GameConstDbLocal (WORK.md 4.101): MagicStoneUpgrade UpgradePb grade -> pbUp / pbSame / pbDown / pbBreak,
 * downLv, requireItemId x requireItemCount (마석 가루 204890003 x 1); DecomposeMagicStone rewardItem + CountPb (3 / 4 / 5).
 * Stone ids are 2061 0GG T P (ItemTable b47 = GG = the grade): another grade of the same stone = id + 100 x the difference.
 */
public final class MagicStoneData {

    public static final long DUST = 204890003L;

    public record Upgrade(double up, double same, double down, double broken, int downLevels, long requireItem, int requireCount) {
    }

    /** OverlayDecomposeConst: stone count weights, the grade weights of the first stone (OrderGroup 0), dust count weights. */
    public record OverlayDecompose(boolean expireCheck, List<double[]> stoneCounts, List<double[]> grades, List<double[]> dustCounts) {
    }

    private record Db(Map<Integer, Upgrade> upgrade, long reward, List<double[]> counts, OverlayDecompose overlay) {
    }

    private final Lazy<Db> db;

    public MagicStoneData(DataRoot root) {
        this.db = Lazy.of(() -> load(root));
    }

    private static Db load(DataRoot root) {
        Map<Integer, Upgrade> up = new HashMap<>();
        List<double[]> counts = new ArrayList<>();
        long reward = DUST;
        OverlayDecompose ov = new OverlayDecompose(true, List.of(new double[] {1, 1}), List.of(new double[] {1, 1}), List.of(new double[] {4, 1}));
        if (root.exists(DataRoot.GAMEDB_K + "GameConstDbLocal.bml.xml")) {
            XmlFile x = root.kGameDb("GameConstDbLocal");
            Element mu = x.first("MagicStoneUpgrade");
            for (Element u : mu == null ? List.<Element>of() : XmlFile.all(mu, "UpgradePb")) {
                up.put(Integer.parseInt(u.getAttribute("grade").trim()), new Upgrade(XmlFile.number(u.getAttribute("pbUp")), XmlFile.number(u.getAttribute("pbSame")),
                        XmlFile.number(u.getAttribute("pbDown")), XmlFile.number(u.getAttribute("pbBreak")), Integer.parseInt(u.getAttribute("downLv").trim()),
                        Long.parseLong(u.getAttribute("requireItemId").trim()), Integer.parseInt(u.getAttribute("requireItemCount").trim())));
            }
            Element od = x.first("OverlayDecomposeConst");
            if (od != null) {
                Element order0 = null;
                Element gt = XmlFile.first(od, "MagicStoneGradePbTable");
                for (Element g : gt == null ? List.<Element>of() : XmlFile.all(gt, "OrderGroup")) {
                    if ("0".equals(g.getAttribute("orderIdx").trim())) {
                        order0 = g;
                    }
                }
                ov = new OverlayDecompose(!"false".equals(od.getAttribute("expireSetCheck").trim()), weights(XmlFile.first(od, "MagicStoneCountPbTable"), "CountPb", "count"),
                        weights(order0, "GradePb", "grade"), weights(XmlFile.first(od, "MagicStoneDustCountPbTable"), "CountPb", "count"));
            }
            Element dm = x.first("DecomposeMagicStone");
            if (dm != null) {
                if (!dm.getAttribute("rewardItem").isEmpty()) {
                    reward = Long.parseLong(dm.getAttribute("rewardItem").trim());
                }
                for (Element c : XmlFile.all(dm, "CountPb")) {
                    counts.add(new double[] {Integer.parseInt(c.getAttribute("count").trim()), XmlFile.number(c.getAttribute("pb"))});
                }
            }
        }
        if (counts.isEmpty()) {
            counts.add(new double[] {3, 1});
        }
        return new Db(Map.copyOf(up), reward, List.copyOf(counts), ov);
    }

    private static List<double[]> weights(Element scope, String tag, String key) {
        List<double[]> out = new ArrayList<>();
        for (Element c : scope == null ? List.<Element>of() : XmlFile.all(scope, tag)) {
            out.add(new double[] {Integer.parseInt(c.getAttribute(key).trim()), XmlFile.number(c.getAttribute("pb"))});
        }
        return List.copyOf(out);
    }

    /** a weighted pick of [value, weight] lines (weights need not add up to 1: 0.86 / 0.22 / 0.02 - normalized). */
    public static int pick(List<double[]> lines, RandomGenerator rng) {
        double total = lines.stream().mapToDouble(l -> l[1]).sum();
        if (lines.isEmpty() || total <= 0) {
            return lines.isEmpty() ? 0 : (int) lines.get(0)[0];
        }
        double roll = rng.nextDouble() * total;
        for (double[] l : lines) {
            roll -= l[1];
            if (roll < 0) {
                return (int) l[0];
            }
        }
        return (int) lines.get(lines.size() - 1)[0];
    }

    public OverlayDecompose overlayDecompose() {
        return db.get().overlay();
    }

    /** a stone id 2061 0GG T P (T = color 1..4, P = part 1..6). */
    public static long stone(int grade, int color, int part) {
        return 206100000L + grade * 100L + color * 10L + part;
    }

    /** the stone's grade: the GG digits of 2061 0GG T P. */
    public static int grade(long stone) {
        return (int) (stone / 100 % 100);
    }

    public static long withGrade(long stone, int grade) {
        return stone - (long) grade(stone) * 100 + (long) grade * 100;
    }

    /** the upgrade line of a grade, or null (grade 10 has none: cannot go up). */
    public Upgrade upgrade(int grade) {
        return db.get().upgrade().get(grade);
    }

    public long decomposeReward() {
        return db.get().reward();
    }

    public int decomposeCount(RandomGenerator rng) {
        double roll = rng.nextDouble();
        for (double[] c : db.get().counts()) {
            roll -= c[1];
            if (roll < 0) {
                return (int) c[0];
            }
        }
        return (int) db.get().counts().get(db.get().counts().size() - 1)[0];
    }
}
