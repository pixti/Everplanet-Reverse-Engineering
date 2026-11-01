package dev.everplanet.server.dungeon;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 시련의 탑 (K GameDb DunTowerTable, WORK.md 4.108): one tower, id 38 '의지와 시련의 탑' (entrance n8:1, level 60+, ticket
 * 206090003, 4 a day), 25 layers = the maps i38:L1..L25 (no monster points of their own). A layer: play time (60 s, every
 * fifth 120 s with an automatic transfer after 30 s), monsters per region (normal / miniBoss / boss, an inborn buff),
 * sometimes a reward (items with pb, a DungeonWorldDrop, xpBaseLevel / xpAsMonsterCount).
 */
public final class TowerData {

    public record Spawn(long region, long monster, int level, String rank, Long buff) {

        /** MonsterTable rank number of the table's name (normal 0, miniBoss 4, boss 5). */
        public int rankNumber() {
            return switch (rank) {
                case "veteran" -> 2;
                case "chief" -> 3;
                case "miniBoss" -> 4;
                case "boss" -> 5;
                default -> 0;
            };
        }
    }

    public record RewardItem(long item, double pb) {
    }

    public record Reward(int xpBaseLevel, int xpAsMonsterCount, List<RewardItem> items) {
    }

    public record Layer(int number, long playTimeMs, long autoTransferMs, List<Spawn> spawns, List<Reward> rewards) {
    }

    public record Tower(long id, String name, int minLevel, Long ticket, int perDay, String entrance, List<Layer> layers) {

        public Layer layer(int n) {
            return n >= 1 && n <= layers.size() ? layers.get(n - 1) : null;
        }
    }

    private final Lazy<Map<Long, Tower>> towers;

    public TowerData(DataRoot root) {
        this.towers = Lazy.of(() -> load(root));
    }

    private static Map<Long, Tower> load(DataRoot root) {
        Map<Long, Tower> out = new HashMap<>();
        if (!root.exists(DataRoot.GAMEDB_K + "DunTowerTable.bml.xml")) {
            return out;
        }
        XmlFile x = root.kGameDb("DunTowerTable");
        for (Element t : x.all("DunTower")) {
            List<Layer> layers = new ArrayList<>();
            Element v = XmlFile.first(t, "EachLayerDataVector");
            int n = 0;
            for (Element l : v == null ? List.<Element>of() : XmlFile.children(v)) {
                if (!l.getTagName().equals("DunTowerEachLayerData")) {
                    continue;
                }
                n++;
                List<Spawn> spawns = new ArrayList<>();
                for (Element sp : XmlFile.all(l, "DunTowerSpawn")) {
                    String buff = sp.getAttribute("inbornBuffId").trim();
                    spawns.add(new Spawn(num(sp, "regionId"), num(sp, "monsterId"), (int) num(sp, "monsterLv"), sp.getAttribute("monsterRank").trim(),
                            buff.isEmpty() ? null : Long.parseLong(buff)));
                }
                List<Reward> rewards = new ArrayList<>();
                for (Element r : XmlFile.all(l, "Reward")) {
                    List<RewardItem> items = new ArrayList<>();
                    for (Element ri : XmlFile.all(r, "DungeonRewardItem")) {
                        Element d = XmlFile.first(ri, "ItemDelta");
                        if (d != null) {
                            items.add(new RewardItem(Long.parseLong(d.getAttribute("itemId").trim()), XmlFile.number(ri.getAttribute("pb"))));
                        }
                    }
                    rewards.add(new Reward((int) num(r, "xpBaseLevel"), (int) num(r, "xpAsMonsterCount"), List.copyOf(items)));
                }
                layers.add(new Layer(n, num(l, "basePlayTime"), num(l, "autoTransferTime"), List.copyOf(spawns), List.copyOf(rewards)));
            }
            String ticket = t.getAttribute("baseTicketId").trim();
            out.put(num(t, "id"), new Tower(num(t, "id"), t.getAttribute("name"), (int) num(t, "baseMinLevel"),
                    ticket.isEmpty() ? null : Long.parseLong(ticket), (int) num(t, "enterableCountPerDay"), t.getAttribute("entranceMapId"),
                    List.copyOf(layers)));
        }
        return out;
    }

    private static long num(Element e, String a) {
        String v = e.getAttribute(a).trim();
        return v.isEmpty() ? 0 : (long) XmlFile.number(v);
    }

    /** the tower of a dungeon group id (iN), or null. */
    public Tower tower(long id) {
        return towers.get().get(id);
    }
}
