package dev.everplanet.server.world;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.List;

/**
 * The always-on fun events of the K GameDb FunEventTableLocal (WORK.md 4.106): tags '[상시]', 8 events.
 * <ul>
 *   <li>Spawner: NPCs (and one reactor, the 스쿨플래닛 포털 15080264) placed on field maps - 모코 4010051 (monster card book,
 *       n1:7), 시튼 4081166 (buddymon shop, n8:1), 장비린내 4000038 / 황비린내 4000040 (quests, coin exchange) on 10 / 4 maps.
 *       The map files do not have them, so before this nothing placed them.</li>
 *   <li>ItemDrop: DungeonReward / DungeonRewardEntity id + pb (F = float, P = n / 2^20).</li>
 *   <li>QuestActivate: quest 65 - this server does not gate quests by events (no effect).</li>
 * </ul>
 * The start / end dates (all ended 2020 - 2022) are ignored: the events are permanent on the live server ('[상시]') and the
 * server clock here is current (GUESS: they would have been extended).
 */
public final class FunEventData {

    /** a placed object: npc (40xxxxx) or reactor (15xxxxxx) id, map 'nG:M' resolved, world position. */
    public record Spawn(long id, long mapId, double[] pos, String event) {

        public boolean reactor() {
            return id >= 10_000_000L;
        }
    }

    public record Drop(long item, double pb, String event) {
    }

    private final List<Spawn> spawns = new ArrayList<>();
    private final List<Drop> drops = new ArrayList<>();
    private final List<Long> quests = new ArrayList<>();

    public static FunEventData load(DataRoot root) {
        FunEventData d = new FunEventData();
        if (!root.exists(DataRoot.GAMEDB_K + "FunEventTableLocal.bml.xml")) {
            return d;
        }
        XmlFile x = root.kGameDb("FunEventTableLocal");
        for (Element e : x.all("FunEvent")) {
            String tag = e.getAttribute("tag");
            String type = e.getAttribute("type");
            Element p = XmlFile.first(e, "Param");
            if (p == null) {
                continue;
            }
            switch (type) {
                case "Spawner" -> {
                    for (Element s : XmlFile.all(p, "Spawn")) {
                        Integer map = MapIds.targetMapNumeric(s.getAttribute("mapId"));
                        double[] pos = Numbers.floats(s.getAttribute("pos"));
                        if (map != null && pos.length >= 2) {
                            d.spawns.add(new Spawn(Long.parseLong(s.getAttribute("id").trim()), map,
                                    new double[] {pos[0], pos[1], pos.length > 2 ? pos[2] : 0}, tag));
                        }
                    }
                }
                case "ItemDrop" -> {
                    List<Element> rs = new ArrayList<>(XmlFile.all(p, "DungeonReward"));
                    rs.addAll(XmlFile.all(p, "DungeonRewardEntity"));
                    for (Element r : rs) {
                        d.drops.add(new Drop(Long.parseLong(r.getAttribute("id").trim()), prob(r.getAttribute("pb")), tag));
                    }
                }
                case "QuestActivate" -> {
                    String q = p.getAttribute("questId").trim();
                    if (!q.isEmpty()) {
                        d.quests.add(Long.parseLong(q));
                    }
                }
                default -> {
                }
            }
        }
        return d;
    }

    /** 'F0.0001' = 0.0001, 'P41' = 41 / 2^20 (MonsterCardTable notation), plain = the number. */
    static double prob(String v) {
        String t = v == null ? "" : v.trim();
        if (t.isEmpty()) {
            return 0;
        }
        if (t.startsWith("P")) {
            return Double.parseDouble(t.substring(1)) / (1 << 20);
        }
        return XmlFile.number(t);
    }

    public List<Spawn> spawns() {
        return spawns;
    }

    public List<Spawn> spawnsOn(long mapId, boolean reactors) {
        return spawns.stream().filter(s -> s.mapId() == mapId && s.reactor() == reactors).toList();
    }

    public List<Drop> drops() {
        return drops;
    }

    public List<Long> quests() {
        return quests;
    }
}
