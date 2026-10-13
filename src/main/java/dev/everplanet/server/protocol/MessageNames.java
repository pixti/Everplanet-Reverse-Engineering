package dev.everplanet.server.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Class hash -> message class name, for logs and dispatch.
 *
 * <p>Source: the reference project's analysis/net/proto-catalog.json (all 862 classes registered in the
 * client). The hash is recomputed with {@link ClassHash} instead of trusting the file, and a mismatch is a
 * load error - so the catalog doubles as a test of the hash function.
 *
 * <p>Immutable after construction: a plain {@link HashMap} wrapped by {@link Map#copyOf} can be shared by
 * all connection threads without locking.
 */
public final class MessageNames {

    private final Map<Integer, String> byHash;

    private MessageNames(Map<Integer, String> byHash) {
        this.byHash = Map.copyOf(byHash);
    }

    public static MessageNames of(Collection<String> names) {
        Map<Integer, String> m = new HashMap<>();
        for (String n : names) {
            String previous = m.put(ClassHash.of(n), n);
            if (previous != null && !previous.equals(n)) {
                throw new IllegalArgumentException("class hash collision: " + previous + " / " + n);
            }
        }
        return new MessageNames(m);
    }

    /** names of proto-catalog.json plus {@code extra} (the classes the server handles). */
    public static MessageNames load(Path protoCatalog, Collection<String> extra) throws IOException {
        Map<Integer, String> m = new HashMap<>(of(extra).byHash);
        JsonNode root = new ObjectMapper().readTree(Files.readString(protoCatalog));
        for (JsonNode e : root) {
            String name = e.path("name").asText();
            int expected = Integer.parseUnsignedInt(e.path("hash").asText(), 16);
            if (ClassHash.of(name) != expected) {
                throw new IOException(protoCatalog + ": " + name + " hash " + e.path("hash").asText()
                        + " != computed " + Integer.toHexString(ClassHash.of(name)));
            }
            m.put(expected, name);
        }
        return new MessageNames(m);
    }

    public String nameOf(int hash) {
        String n = byHash.get(hash);
        return n != null ? n : String.format("unknown(%08x)", hash);
    }

    public int size() {
        return byHash.size();
    }
}
