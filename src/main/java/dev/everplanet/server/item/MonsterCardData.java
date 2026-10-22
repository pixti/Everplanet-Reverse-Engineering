package dev.everplanet.server.item;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Monster card drops (K GameDb MonsterCardTable 101 cards + MonsterCardSetup; nothing of it in the monster drop lists):
 * <pre>
 *   MonsterCard id / monsterId / dropPb / goldPb   'P' numbers = n / 2^20 (P10485 = 1 %, P52428 = 5 % - LIKELY from the
 *                                                 round values); 6 boss cards carry no dropPb (no drop)
 *   card items                                    ItemClass 115 (monsterCard), ItemTable b63 = the card id; two per card:
 *                                                 208[1]xxxxx normal, 208[2]xxxxx '[골드]' (= normal + 100000)
 *   MonsterCardSetup dropDisabledMapId            maps without card drops (i50 .. i71 dungeons, n8:5)
 * </pre>
 * One roll per kill of that monster: dropPb x (1 + cardDropRate buffs); a dropped card is gold with goldPb (GUESS: the
 * gold roll follows the drop).
 */
public final class MonsterCardData {

    /** one card: its normal / gold items and chances. */
    public record Card(int id, long monster, String rank, double dropPb, double goldPb, long item, Long goldItem) {
    }

    /**
     * MonsterCardSetup EnhanceInfo: bigSuccessPb 0.07 x bigSuccessAcquireRatio 1.5, a material gives (its rank's lv 0
     * accumXp + its own xp) x consumeXpRateSame 0.5 (same card) / consumeXpRateDiff 0.05 (another card) - the setup
     * comment's example; XpTable by card rank: lv 0 = the material base value, lv 1..20 = the xp a level needs
     * (accumulated); EnhanceCostPerLevel by rank; defaultMaxLevel '7 10' = normal / gold card (GUESS order).
     */
    public record Enhance(double bigPb, double bigRatio, double same, double diff, Map<String, int[]> xp, Map<String, Long> cost,
                          long defaultCost, int maxNormal, int maxGold, int baseSlots) {
    }

    private record Db(Map<Long, Card> byMonster, Map<Integer, Card> byId, Set<String> disabled, Enhance enhance) {
    }

    private final Lazy<Db> db;

    public MonsterCardData(DataRoot root) {
        this.db = Lazy.of(() -> load(root));
    }

    /** a 'P' / 'F' / plain number of the card tables. */
    static double prob(String text) {
        String t = text.trim();
        if (t.isEmpty()) {
            return 0;
        }
        if (t.startsWith("P")) {
            return Double.parseDouble(t.substring(1)) / (1 << 20);
        }
        return XmlFile.number(t);
    }

    private static Db load(DataRoot root) {
        Map<Long, Card> out = new HashMap<>();
        Map<Integer, Card> byId = new HashMap<>();
        Set<String> disabled = new HashSet<>();
        Enhance none = new Enhance(0, 1, 0, 0, Map.of(), Map.of(), 0, 7, 10, 25);
        if (!root.exists(DataRoot.GAMEDB_K + "MonsterCardTable.bml.xml")) {
            return new Db(out, byId, disabled, none);
        }
        Map<Integer, Long> normal = new HashMap<>();
        Set<Long> all = new HashSet<>();
        for (JsonNode r : root.kTable("ItemTable").rows()) {
            if (Json.isInt(r.get("b45")) && Json.asLong(r.get("b45")) == 115 && Json.isInt(r.get("b63"))) {
                long id = Json.asLong(r.get("id"));
                all.add(id);
                if (id / 100000 % 10 == 1) {
                    normal.put((int) Json.asLong(r.get("b63")), id);
                }
            }
        }
        for (Element c : root.kGameDb("MonsterCardTable").all("MonsterCard")) {
            int id = Integer.parseInt(c.getAttribute("id"));
            Long item = normal.get(id);
            if (item == null || c.getAttribute("monsterId").isEmpty()) {
                continue;
            }
            long gold = item + 100000;
            Card card = new Card(id, Long.parseLong(c.getAttribute("monsterId")), c.getAttribute("rank").isEmpty() ? "normal" : c.getAttribute("rank"),
                    prob(c.getAttribute("dropPb")), prob(c.getAttribute("goldPb")), item, all.contains(gold) ? gold : null);
            out.put(card.monster(), card);
            byId.put(id, card);
        }
        Enhance enhance = none;
        if (root.exists(DataRoot.GAMEDB_K + "MonsterCardSetup.bml.xml")) {
            XmlFile x = root.kGameDb("MonsterCardSetup");
            Element s = x.first("MonsterCardSetup");
            String d = s == null ? "" : s.getAttribute("dropDisabledMapId");
            for (String k : d.split(";")) {
                if (!k.isBlank()) {
                    disabled.add(k.trim());
                }
            }
            Map<String, int[]> xp = new HashMap<>();
            for (Element t : x.all("XpTable")) {
                int[] v = new int[21];
                for (Element e : XmlFile.all(t, "xp")) {
                    int lv = Integer.parseInt(e.getAttribute("lv"));
                    if (lv >= 0 && lv < v.length) {
                        v[lv] = Integer.parseInt(e.getAttribute("accumXp"));
                    }
                }
                xp.put(t.getAttribute("cardRank"), v);
            }
            Map<String, Long> cost = new HashMap<>();
            Element ec = x.first("EnhanceCostPerLevel");
            for (Element e : x.all("Cost")) {
                cost.put(e.getAttribute("rank"), Long.parseLong(e.getAttribute("value")));
            }
            Element ei = x.first("EnhanceInfo");
            String[] ml = s == null ? new String[0] : s.getAttribute("defaultMaxLevel").trim().split("\\s+");
            String inv = s == null ? "" : s.getAttribute("maxInvenCount");
            enhance = new Enhance(ei == null ? 0 : XmlFile.number(ei.getAttribute("bigSuccessPb")), ei == null ? 1 : XmlFile.number(ei.getAttribute("bigSuccessAcquireRatio")),
                    ei == null ? 0 : XmlFile.number(ei.getAttribute("consumeXpRateSame")), ei == null ? 0 : XmlFile.number(ei.getAttribute("consumeXpRateDiff")),
                    Map.copyOf(xp), Map.copyOf(cost), ec == null || ec.getAttribute("defaultCost").isEmpty() ? 0 : Long.parseLong(ec.getAttribute("defaultCost")),
                    ml.length > 0 && !ml[0].isEmpty() ? Integer.parseInt(ml[0]) : 7, ml.length > 1 ? Integer.parseInt(ml[1]) : 10, 25);
        }
        return new Db(Map.copyOf(out), Map.copyOf(byId), Set.copyOf(disabled), enhance);
    }

    public Card card(long monster) {
        return db.get().byMonster().get(monster);
    }

    public Card cardById(int id) {
        return db.get().byId().get(id);
    }

    public Enhance enhance() {
        return db.get().enhance();
    }

    /** the level of a card with this accumulated xp (XpTable lv 1..: the xp the level needs), capped at the card's max. */
    public int level(Card c, boolean gold, long xp) {
        Enhance e = enhance();
        int[] t = e.xp().get(c.rank());
        int max = gold ? e.maxGold() : e.maxNormal();
        int lv = 0;
        if (t != null) {
            for (int l = 1; l < t.length && l <= max; l++) {
                if (t[l] > 0 && xp >= t[l]) {
                    lv = l;
                }
            }
        }
        return lv;
    }

    /** the xp a material card gives: (rank lv 0 base + its xp) x same / diff rate (no big success here). */
    public double materialXp(Card material, long materialXp, boolean sameCard) {
        Enhance e = enhance();
        int[] t = e.xp().get(material.rank());
        double base = (t == null ? 0 : t[0]) + materialXp;
        return base * (sameCard ? e.same() : e.diff());
    }

    /** the marble cost of one enhancement: EnhanceCostPerLevel of the card's rank x (level + 1) (GUESS: 'per level'). */
    public long enhanceCost(Card c, int level) {
        Enhance e = enhance();
        return e.cost().getOrDefault(c.rank(), e.defaultCost()) * (level + 1L);
    }

    /** true when cards do not drop in a map (MapDb key 'i50:1' / 'n8:5'; a listed key matches itself or its 'key:' floors). */
    public boolean disabled(String mapKey) {
        if (mapKey == null) {
            return false;
        }
        for (String k : db.get().disabled()) {
            if (mapKey.equals(k) || mapKey.startsWith(k + ":")) {
                return true;
            }
        }
        return false;
    }

    /** the card item one kill drops, or null. */
    public Long roll(long monster, String mapKey, double bonus, RandomGenerator rng) {
        Card c = card(monster);
        if (c == null || c.dropPb() <= 0 || disabled(mapKey) || rng.nextDouble() >= c.dropPb() * (1 + bonus)) {
            return null;
        }
        return c.goldItem() != null && rng.nextDouble() < c.goldPb() ? c.goldItem() : c.item();
    }

    public int size() {
        return db.get().byMonster().size();
    }
}
