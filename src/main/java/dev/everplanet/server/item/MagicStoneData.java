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

    private record Db(Map<Integer, Upgrade> upgrade, long reward, List<double[]> counts) {
    }

    private final Lazy<Db> db;

    public MagicStoneData(DataRoot root) {
        this.db = Lazy.of(() -> load(root));
    }

    private static Db load(DataRoot root) {
        Map<Integer, Upgrade> up = new HashMap<>();
        List<double[]> counts = new ArrayList<>();
        long reward = DUST;
        if (root.exists(DataRoot.GAMEDB_K + "GameConstDbLocal.bml.xml")) {
            XmlFile x = root.kGameDb("GameConstDbLocal");
            Element mu = x.first("MagicStoneUpgrade");
            for (Element u : mu == null ? List.<Element>of() : XmlFile.all(mu, "UpgradePb")) {
                up.put(Integer.parseInt(u.getAttribute("grade").trim()), new Upgrade(XmlFile.number(u.getAttribute("pbUp")), XmlFile.number(u.getAttribute("pbSame")),
                        XmlFile.number(u.getAttribute("pbDown")), XmlFile.number(u.getAttribute("pbBreak")), Integer.parseInt(u.getAttribute("downLv").trim()),
                        Long.parseLong(u.getAttribute("requireItemId").trim()), Integer.parseInt(u.getAttribute("requireItemCount").trim())));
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
        return new Db(Map.copyOf(up), reward, List.copyOf(counts));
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
