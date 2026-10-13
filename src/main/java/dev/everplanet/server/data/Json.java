package dev.everplanet.server.data;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * JSON helpers for the extracted game tables.
 *
 * <p>Table rows store loosely typed value lists ({@code "b7": [2, "Birth", {"@": "PiItemGive", "v": [...]}, ...]}),
 * exactly as the client's serializer wrote them. These helpers read such lists the way the Python reference does
 * ({@code isinstance(x, int)}, {@code x.get('@')}), so table code stays close to the reference it was ported from.
 */
public final class Json {

    /** shared mapper: thread-safe once configured; integers above Long.MAX_VALUE become BigInteger nodes (u64 values). */
    public static final ObjectMapper MAPPER = new ObjectMapper();

    static {
        MAPPER.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxStringLength(200_000_000).build());
    }

    private Json() {
    }

    public static JsonNode read(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            return MAPPER.readTree(in);
        } catch (IOException e) {
            throw new DataException("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /** Python {@code isinstance(x, int)}: an integral JSON number (booleans are not numbers in JSON). */
    public static boolean isInt(JsonNode n) {
        return n != null && n.isIntegralNumber();
    }

    public static boolean isStr(JsonNode n) {
        return n != null && n.isTextual();
    }

    /** an action / record dict {@code {"@": name, "v": [...]}}. */
    public static boolean isDict(JsonNode n) {
        return n != null && n.isObject();
    }

    /** low 64 bits of an integral value (u64 fields above Long.MAX_VALUE wrap like the C++ uint64). */
    public static long asLong(JsonNode n) {
        return n.isBigInteger() ? n.bigIntegerValue().longValue() : n.asLong();
    }

    /** the int value, or {@code dflt} when the node is absent or not an integer. */
    public static long intOr(JsonNode n, long dflt) {
        return isInt(n) ? asLong(n) : dflt;
    }

    /** element i of a list node, or {@code null} past the end (Python {@code v[i]} guarded by a length check). */
    public static JsonNode at(JsonNode list, int i) {
        return list != null && list.isArray() && i >= 0 && i < list.size() ? list.get(i) : null;
    }

    public static int size(JsonNode list) {
        return list != null && list.isArray() ? list.size() : 0;
    }

    /** {@code dict['@']} of an action record, or null. */
    public static String action(JsonNode n) {
        return isDict(n) && n.has("@") ? n.get("@").asText() : null;
    }

    /** {@code dict['v']} of an action record (an empty array when absent). */
    public static JsonNode values(JsonNode n) {
        JsonNode v = n == null ? null : n.get("v");
        return v != null && v.isArray() ? v : MAPPER.createArrayNode();
    }

    /** the elements of a list node as a Java list (empty for a missing / non-list node). */
    public static List<JsonNode> list(JsonNode n) {
        List<JsonNode> out = new ArrayList<>();
        if (n != null && n.isArray()) {
            n.forEach(out::add);
        }
        return out;
    }

    /** Python truthiness of a JSON value ({@code if r.get('b11'):}). */
    public static boolean truthy(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return false;
        }
        if (n.isBoolean()) {
            return n.booleanValue();
        }
        if (n.isNumber()) {
            return n.asDouble() != 0;
        }
        if (n.isTextual()) {
            return !n.asText().isEmpty();
        }
        return n.size() > 0;
    }
}
