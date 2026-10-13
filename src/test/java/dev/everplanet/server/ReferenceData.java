package dev.everplanet.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Test access to the two kinds of reference data:
 * <ul>
 *   <li>golden values exported from the Python server (src/test/resources/golden, part of this repository);</li>
 *   <li>the Python reference project itself (capture fixtures, catalogs), found through the system property
 *       {@code ep.referenceRoot} set by Gradle. It holds captured game traffic and is not copied into this
 *       repository; tests that need it are <em>skipped</em> (not passed) when it is absent.</li>
 * </ul>
 */
public final class ReferenceData {

    private ReferenceData() {
    }

    public static JsonNode golden() {
        try (InputStream in = ReferenceData.class.getResourceAsStream("/golden/python-messages.json")) {
            if (in == null) {
                throw new IllegalStateException("golden/python-messages.json missing from the test resources");
            }
            return new ObjectMapper().readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * a golden file derived from the reference project's data (skipped when the reference project is absent: the
     * values only mean something next to the data they were computed from).
     */
    public static JsonNode goldenFile(String name) {
        require("tools/local_server/ep_server.py");
        try (InputStream in = ReferenceData.class.getResourceAsStream("/golden/" + name)) {
            if (in == null) {
                throw new IllegalStateException("golden/" + name + " missing - run EverPlanet tools/java_golden_export.py");
            }
            return new ObjectMapper().readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] goldenMessage(String key) {
        String hex = golden().path("messages").path(key).asText(null);
        if (hex == null) {
            throw new IllegalArgumentException("no golden message " + key);
        }
        return HexFormat.of().parseHex(hex);
    }

    public static Path root() {
        return Path.of(System.getProperty("ep.referenceRoot", "../EverPlanet"));
    }

    /** a file of the reference project; skips the calling test when it is not there. */
    public static Path require(String relative) {
        Path p = root().resolve(relative);
        assumeTrue(Files.exists(p), "reference data not available: " + p.toAbsolutePath().normalize());
        return p;
    }
}
