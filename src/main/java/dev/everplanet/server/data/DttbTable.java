package dev.everplanet.server.data;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One extracted client table (analysis/dttb-json/*.json: a list of rows {"id": .., "b0": .., "b1": ..}).
 * Field names b0, b1, ... are the column order of the client's DTTB reader; their meanings are documented next to the
 * code that uses them (reference: analysis/catalog/dttb-field-names.json).
 *
 * <p>A missing file yields an empty table (the Python reference behaves the same with {@code os.path.exists}); callers
 * that cannot work without a table check {@link #isEmpty()}.
 */
public final class DttbTable {

    private final Path source;
    private final Map<Long, JsonNode> rows;

    private DttbTable(Path source, Map<Long, JsonNode> rows) {
        this.source = source;
        this.rows = Collections.unmodifiableMap(rows);
    }

    public static DttbTable load(Path file) {
        Map<Long, JsonNode> rows = new LinkedHashMap<>();
        if (Files.isRegularFile(file)) {
            for (JsonNode r : Json.read(file)) {
                rows.putIfAbsent(Json.asLong(r.get("id")), r);
            }
        }
        return new DttbTable(file, rows);
    }

    /** the row, or {@code null}. */
    public JsonNode row(long id) {
        return rows.get(id);
    }

    /** field {@code bN} of a row, or {@code null} when the row or field is absent. */
    public JsonNode field(long id, String field) {
        JsonNode r = rows.get(id);
        JsonNode v = r == null ? null : r.get(field);
        return v == null || v.isNull() ? null : v;
    }

    public Collection<JsonNode> rows() {
        return rows.values();
    }

    public boolean isEmpty() {
        return rows.isEmpty();
    }

    public Path source() {
        return source;
    }
}
