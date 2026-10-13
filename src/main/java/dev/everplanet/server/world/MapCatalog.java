package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The map catalog of the reference project (analysis/catalog/map-catalog.json): every MapDb row with its K map file
 * objects (NPCs, monster spawn points, portals, reactors). Rows are indexed by numeric map id; dungeon rows
 * ('i1:L1V1') get their 0x400000 id.
 */
public final class MapCatalog {

    private final DataRoot root;
    private final Lazy<Map<Long, JsonNode>> rows;
    private final Lazy<Map<String, Long>> byKey;
    private final Map<String, MapFile> files = new HashMap<>();

    public MapCatalog(DataRoot root) {
        this.root = root;
        this.rows = Lazy.of(this::load);
        this.byKey = Lazy.of(() -> {
            Map<String, Long> m = new HashMap<>();
            rows.get().forEach((id, r) -> m.putIfAbsent(r.path("key").asText(), id));
            return m;
        });
    }

    private Map<Long, JsonNode> load() {
        Path f = root.require(DataRoot.CATALOG + "map-catalog.json");
        Map<Long, JsonNode> out = new LinkedHashMap<>();
        for (JsonNode r : Json.read(f).path("maps")) {
            Long m = r.hasNonNull("map_id_numeric") ? r.get("map_id_numeric").asLong() : null;
            String k = r.path("key").asText("");
            if (m == null && k.startsWith("i") && k.contains(":L") && k.contains("V")) {
                String[] gl = k.substring(1).split(":L");
                String[] lv = gl[1].split("V");
                if (digits(gl[0]) && digits(lv[0]) && lv.length > 1 && digits(lv[1])) {
                    m = MapIds.dungeonMapId(Integer.parseInt(gl[0]), Integer.parseInt(lv[0]), Integer.parseInt(lv[1]));
                }
            }
            if (m != null) {
                out.putIfAbsent(m, r);
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static boolean digits(String s) {
        return !s.isEmpty() && s.chars().allMatch(Character::isDigit);
    }

    public JsonNode row(long mapId) {
        return rows.get().get(mapId);
    }

    public boolean has(long mapId) {
        return rows.get().containsKey(mapId);
    }

    public Map<Long, JsonNode> rows() {
        return rows.get();
    }

    /** numeric id of a MapDb key ('n1:3' -> 259), or null. */
    public Long byKey(String key) {
        return key == null ? null : byKey.get().get(key);
    }

    /** dungeon map ids of MapDb group iN in id order. */
    public List<Long> dungeonMaps(int n) {
        return rows.get().keySet().stream().filter(m -> MapIds.isDungeon(m) && MapIds.dungeonParts(m)[0] == n).sorted().toList();
    }

    /** the K map file of a row (parsed once), or null. */
    public synchronized MapFile file(String relative) {
        if (relative == null || relative.isEmpty()) {
            return null;
        }
        return files.computeIfAbsent(relative, r -> {
            Path p = root.resolve(r);
            return Files.isRegularFile(p) ? new MapFile(p) : null;
        });
    }
}
