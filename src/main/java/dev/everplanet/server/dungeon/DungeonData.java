package dev.everplanet.server.dungeon;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import dev.everplanet.server.protocol.PacketWriter;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Instance dungeons (Python reference dungeon.py; T1 2026-10-04 i1 entry / death / clear / exit, i2 entry x2).
 * <pre>
 * PqQueryDungeonStatus [u32 dungeon] -> PrQueryDungeonStatus [dungeon][a][b] (first visit [N][0][0], 3/3)
 * PuEnterDungeon [u32 portal][u32 dungeon][u32 flag] -> PdChaMoveZone (portal form, zoneKey type 2) at '#start'
 * kill missions -> PdDunNormalMissionProgressOnEnter / OnUpdate; all done -> PdDungeonClear x2, PdDunNormalResult,
 * PdDungeonRankUpdate, signal 'clear' to the map's reactors, exit PdPortalAppear (43 B position form)
 * </pre>
 */
public final class DungeonData {

    public static final long EXIT_INST = 0x70000E38L;      // T1 exit portal instance (1/1)
    public static final long REVIVE_BUFF = 1023003;         // '기절 후유증' 60 s, T1 dungeon revive 1/1

    /** one mission: type ('killMonster' ...), target id, goal, description. */
    public record Mission(String type, long target, int goal, String desc) {
    }

    /** one DungeonRewardItem: chance, the ItemDelta item and its expireDateDelta (ItemExpiry, may be empty). */
    public record RewardItem(double pb, long item, String expire) {
    }

    /** reward table of one difficulty: money range, items with probability, star seed item. */
    public record Reward(long moneyMin, long moneyMax, List<RewardItem> items, Long seed, List<WorldDrop> worldDrops) {
    }

    /** DungeonWorldDrop [level][pb][type]: a world drop roll of that table type (treasureHighClass ..) at that level. */
    public record WorldDrop(int level, double pb, String type) {
    }

    /** rewards by difficulty (EachDifficultyData; the first one of a difficulty when a raid lists one per layer). */
    private record Dungeon(String name, String entrance, List<List<Mission>> layers, Map<Integer, Reward> rewards, boolean raid,
                           Entry entry) {
    }

    /**
     * entry rules of a dungeon (DunNormalTable): baseMinLevel, baseTicketId (1 used a new entry), enterableCountPerDay
     * (0 = no limit), requiredDungeonId (cleared before), the difficulties marked isNoCountNoTicket (raid difficulty 4).
     */
    public record Entry(String name, int minLevel, Long ticket, int perDay, Long required, java.util.Set<Integer> free) {
    }

    private final Lazy<Map<Long, Dungeon>> table;

    public DungeonData(DataRoot root) {
        this.table = Lazy.of(() -> load(root));
    }

    private static Map<Long, Dungeon> load(DataRoot root) {
        Map<Long, Dungeon> out = new HashMap<>();
        if (!root.exists(DataRoot.GAMEDB_K + "DunNormalTable.bml.xml")) {
            return out;
        }
        for (Element d : root.kGameDb("DunNormalTable").all("DunNormal")) {
            List<List<Mission>> layers = new ArrayList<>();
            for (Element l : XmlFile.all(d, "EachLayerMission")) {
                List<Mission> ms = new ArrayList<>();
                for (Element m : XmlFile.all(l, "DunNormalMission")) {
                    ms.add(new Mission(m.getAttribute("type"), num(m.getAttribute("id"), 0), (int) num(m.getAttribute("goalCount"), 1),
                            m.getAttribute("desc")));
                }
                layers.add(ms);
            }
            Map<Integer, Reward> rewards = new java.util.TreeMap<>();
            java.util.Set<Integer> free = new java.util.TreeSet<>();
            for (Element ed : XmlFile.all(d, "EachDifficultyData")) {
                int diff = (int) num(ed.getAttribute("difficulty"), 1);
                if ("1".equals(ed.getAttribute("isNoCountNoTicket"))) {
                    free.add(diff);
                }
                Element rw = XmlFile.first(ed, "DungeonRewardTable");
                rewards.putIfAbsent(diff, rw == null ? null : reward(rw));
            }
            String ticket = d.getAttribute("baseTicketId");
            String req = d.getAttribute("requiredDungeonId");
            Entry entry = new Entry(d.getAttribute("name"), (int) num(d.getAttribute("baseMinLevel"), 0), ticket.isEmpty() ? null : Long.parseLong(ticket),
                    (int) num(d.getAttribute("enterableCountPerDay"), 0), req.isEmpty() ? null : Long.parseLong(req), free);
            out.put(Long.parseLong(d.getAttribute("id")), new Dungeon(d.getAttribute("name"), d.getAttribute("entranceMapId"), layers, rewards,
                    "1".equals(d.getAttribute("baseIsForRaid")), entry));
        }
        return out;
    }

    private static Reward reward(Element rw) {
        List<RewardItem> items = new ArrayList<>();
        for (Element it : XmlFile.all(rw, "DungeonRewardItem")) {
            Element delta = XmlFile.first(it, "ItemDelta");
            if (delta != null && it.hasAttribute("pb")) {
                items.add(new RewardItem(XmlFile.number(it.getAttribute("pb")), Long.parseLong(delta.getAttribute("itemId")), delta.getAttribute("expireDateDelta")));
            }
        }
        String seed = rw.getAttribute("starSeedItemId");
        List<WorldDrop> wds = new ArrayList<>();
        for (Element w : XmlFile.all(rw, "DungeonWorldDrop")) {
            if (w.hasAttribute("type")) {
                wds.add(new WorldDrop((int) num(w.getAttribute("level"), 1), w.hasAttribute("pb") ? XmlFile.number(w.getAttribute("pb")) : 1.0, w.getAttribute("type")));
            }
        }
        return new Reward(num(rw.getAttribute("moneyMin"), 0), num(rw.getAttribute("moneyMax"), 0), items,
                seed.chars().allMatch(Character::isDigit) && !seed.isEmpty() ? Long.parseLong(seed) : null, wds);
    }

    private static long num(String s, long dflt) {
        return s == null || s.isEmpty() ? dflt : Long.parseLong(s);
    }

    public List<Mission> missions(long dungeon, int layer) {
        Dungeon d = table.get().get(dungeon);
        if (d == null || layer < 1 || layer > d.layers().size()) {
            return List.of();
        }
        return d.layers().get(layer - 1);
    }

    /** the reward table of a difficulty, else of difficulty 1. */
    public Reward reward(long dungeon, int difficulty) {
        Dungeon d = table.get().get(dungeon);
        if (d == null) {
            return null;
        }
        Reward r = d.rewards().get(difficulty);
        return r != null ? r : d.rewards().get(1);
    }

    public Reward reward(long dungeon) {
        return reward(dungeon, 1);
    }

    /** the difficulties a dungeon offers (DunNormalTable EachDifficultyData: every dungeon has 1). */
    public java.util.Set<Integer> difficulties(long dungeon) {
        Dungeon d = table.get().get(dungeon);
        return d == null ? java.util.Set.of(1) : d.rewards().keySet();
    }

    /** entranceMapId of a dungeon ('n1:7'), or null. */
    public String entrance(long dungeon) {
        Dungeon d = table.get().get(dungeon);
        return d == null || d.entrance().isEmpty() ? null : d.entrance();
    }

    /** the entry rules of a dungeon, or null. */
    public Entry entry(long dungeon) {
        Dungeon d = table.get().get(dungeon);
        return d == null ? null : d.entry();
    }

    /** baseIsForRaid="1" (원더랜드, 검은 궁전, 얼음 성 ..): XP / money use the RaidDungeonDifficulty rates. */
    public boolean raid(long dungeon) {
        Dungeon d = table.get().get(dungeon);
        return d != null && d.raid();
    }

    // ---- messages ----------------------------------------------------------------------------------------------------

    public static byte[] queryStatus(long dungeon) {
        return PacketWriter.message("PrQueryDungeonStatus").u32(dungeon).u32(0).u32(0).toBytes();
    }

    /** [u32 n][(u32 progress, u32 goal) x n] (n pairs: a wrong count made the original reader close the client, 2026-10-06). */
    public static byte[] missionEnter(List<int[]> pairs) {
        PacketWriter w = PacketWriter.message("PdDunNormalMissionProgressOnEnter").u32(pairs.size());
        pairs.forEach(p -> w.u32(p[0]).u32(p[1]));
        return w.toBytes();
    }

    public static byte[] missionUpdate(int index, int count, int goal) {
        return PacketWriter.message("PdDunNormalMissionProgressOnUpdate").u32(index).u32(count).u32(goal).toBytes();
    }

    /** 16 B: T1 [1][1][1][1] then [1][1][1][0] (SUSPECTED [dungeon][layer][difficulty][flag]). */
    public static byte[] clear(long dungeon, int layer, int difficulty, int last) {
        return PacketWriter.message("PdDungeonClear").u32(dungeon).u32(layer).u32(difficulty).u32(last).toBytes();
    }

    /** T1 [15][16][0] (meaning UNKNOWN) - sent as captured. */
    public static byte[] result() {
        return PacketWriter.message("PdDunNormalResult").u32(15).u32(16).u32(0).toBytes();
    }

    /** T1 5 (meaning UNKNOWN) - sent as captured. */
    public static byte[] rankUpdate() {
        return PacketWriter.message("PdDungeonRankUpdate").u32(5).toBytes();
    }

    /** exit PdPortalAppear 43 B (T1 1/1): [inst][u16 x*4][u16 y*4][u8 0][f32 x4 1,0,0,0][u32 0][u32 0][u8 0][u8 1][u32 0]. */
    public static byte[] exitPortal(long inst, double x, double y) {
        return PacketWriter.message("PdPortalAppear").u32(inst).u16((int) (x * 4)).u16((int) (y * 4)).u8(0)
                .f32(1f).f32(0f).f32(0f).f32(0f).u32(0).u32(0).u8(0).u8(1).u32(0).toBytes();
    }
}
