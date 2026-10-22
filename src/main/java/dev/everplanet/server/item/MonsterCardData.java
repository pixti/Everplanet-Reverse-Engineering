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
    public record Card(int id, long monster, double dropPb, double goldPb, long item, Long goldItem) {
    }

    private record Db(Map<Long, Card> byMonster, Set<String> disabled) {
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
        Set<String> disabled = new HashSet<>();
        if (!root.exists(DataRoot.GAMEDB_K + "MonsterCardTable.bml.xml")) {
            return new Db(out, disabled);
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
            out.put(Long.parseLong(c.getAttribute("monsterId")), new Card(id, Long.parseLong(c.getAttribute("monsterId")),
                    prob(c.getAttribute("dropPb")), prob(c.getAttribute("goldPb")), item, all.contains(gold) ? gold : null));
        }
        if (root.exists(DataRoot.GAMEDB_K + "MonsterCardSetup.bml.xml")) {
            Element s = root.kGameDb("MonsterCardSetup").first("MonsterCardSetup");
            String d = s == null ? "" : s.getAttribute("dropDisabledMapId");
            for (String k : d.split(";")) {
                if (!k.isBlank()) {
                    disabled.add(k.trim());
                }
            }
        }
        return new Db(Map.copyOf(out), Set.copyOf(disabled));
    }

    public Card card(long monster) {
        return db.get().byMonster().get(monster);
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
