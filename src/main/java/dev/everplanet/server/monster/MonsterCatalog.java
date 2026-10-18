package dev.everplanet.server.monster;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.Numbers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Per-monster data of the Monster Catalog (analysis/catalog/monster-catalog.json; Python reference profile_t1):
 * <ul>
 *   <li>speeds in packet units / s: walk = MonsterTable b21 x 4 (idle moves, 11/11), run = b22 x 4 (approach 21/21)</li>
 *   <li>aggressive = MonsterTable b11 present (LIKELY: only b11 monsters alerted unprovoked in the captures)</li>
 *   <li>normal drops (b31: item, quantity, rate /2^20) and quest drops (quest, item, rate)</li>
 * </ul>
 */
public final class MonsterCatalog {

    public record Drop(long item, int quantity, double rate) {
    }

    public record QuestDrop(long quest, long item, double rate) {
    }

    private record Entry(Double walk, Double run, boolean aggressive, List<Drop> drops, List<QuestDrop> questDrops) {
    }

    private final Lazy<Map<Long, Entry>> entries;

    public MonsterCatalog(DataRoot root) {
        this.entries = Lazy.of(() -> load(root.resolve(DataRoot.CATALOG + "monster-catalog.json")));
    }

    private static Map<Long, Entry> load(Path f) {
        Map<Long, Entry> out = new HashMap<>();
        if (!Files.isRegularFile(f)) {
            return out;
        }
        for (JsonNode r : Json.read(f).path("monsters")) {
            JsonNode raw = r.path("raw");
            Double walk = Json.isInt(raw.get("b21")) ? 4 * Numbers.f32Bits(Json.asLong(raw.get("b21"))) : null;
            Double run = Json.isInt(raw.get("b22")) ? 4 * Numbers.f32Bits(Json.asLong(raw.get("b22"))) : null;
            if (walk != null && walk == 0) {
                walk = null;
            }
            if (run != null && run == 0) {
                run = null;
            }
            List<Drop> nd = new ArrayList<>();
            for (JsonNode d : r.path("normal_drops")) {
                if (Json.truthy(d.get("item")) && Json.truthy(d.get("rate_raw"))) {
                    int q = d.path("qty").asInt(0);
                    nd.add(new Drop(d.get("item").asLong(), q == 0 ? 1 : q, d.get("rate_raw").asDouble() / 1048576.0));
                }
            }
            List<QuestDrop> qd = new ArrayList<>();
            for (JsonNode l : r.path("quest_links")) {
                if ("quest_drop_source".equals(l.path("role").asText()) && Json.truthy(l.get("item"))) {
                    qd.add(new QuestDrop(l.path("quest").asLong(), l.get("item").asLong(), l.path("rate_raw").asDouble(0) / 1048576.0));
                }
            }
            out.put(r.path("monster_id").asLong(), new Entry(walk, run, Json.truthy(raw.get("b11")), List.copyOf(nd), List.copyOf(qd)));
        }
        return out;
    }

    /** walk speed, packet units / s, or null. */
    public Double walk(long monster) {
        Entry e = entries.get().get(monster);
        return e == null ? null : e.walk();
    }

    public Double run(long monster) {
        Entry e = entries.get().get(monster);
        return e == null ? null : e.run();
    }

    public boolean aggressive(long monster) {
        Entry e = entries.get().get(monster);
        return e != null && e.aggressive();
    }

    public List<Drop> drops(long monster) {
        Entry e = entries.get().get(monster);
        return e == null ? List.of() : e.drops();
    }

    /** the items any monster drops for a quest (quest drops inverted). */
    public java.util.Set<Long> questDropItems(long quest) {
        java.util.Set<Long> out = new java.util.TreeSet<>();
        for (Entry e : entries.get().values()) {
            for (QuestDrop q : e.questDrops()) {
                if (q.quest() == quest) {
                    out.add(q.item());
                }
            }
        }
        return out;
    }

    public List<QuestDrop> questDrops(long monster) {
        Entry e = entries.get().get(monster);
        return e == null ? List.of() : e.questDrops();
    }

    /** aggressive monster ids (for diagnostics). */
    public Set<Long> aggressiveIds() {
        Set<Long> out = new HashSet<>();
        entries.get().forEach((k, v) -> {
            if (v.aggressive()) {
                out.add(k);
            }
        });
        return out;
    }
}
