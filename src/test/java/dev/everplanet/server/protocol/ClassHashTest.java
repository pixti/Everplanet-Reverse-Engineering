package dev.everplanet.server.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClassHashTest {

    @Test
    void matchesPythonReference() {
        JsonNode hashes = ReferenceData.golden().path("classHash");
        hashes.properties().forEach((Map.Entry<String, JsonNode> e) ->
                assertEquals(Integer.parseUnsignedInt(e.getValue().asText(), 16), ClassHash.of(e.getKey()), e.getKey()));
    }

    @Test
    void knownHashesFromStaticAnalysis() {
        // analysis/reports/net-protocol.md 4 (hashes read from the client)
        assertEquals(0x40c38368, ClassHash.of("PqLogin"));
        assertEquals(0x56efe4a7, ClassHash.of("PrLogin"));
        assertEquals(0x5b561ea4, ClassHash.of("PuChaEnterServer"));
    }

    /** every class registered in the client (proto-catalog.json, hashes read from the client's registry). */
    @Test
    void allClientClassesMatchTheCatalog() throws IOException {
        Path catalog = ReferenceData.require("analysis/net/proto-catalog.json");
        JsonNode root = new ObjectMapper().readTree(Files.readString(catalog));
        assertEquals(862, root.size());
        for (JsonNode e : root) {
            assertEquals(Integer.parseUnsignedInt(e.path("hash").asText(), 16), ClassHash.of(e.path("name").asText()),
                    e.path("name").asText());
        }
        assertEquals(862, MessageNames.load(catalog, List.of()).size());
    }

    @Test
    void bodyHashIsLittleEndian() {
        assertEquals(0x40c38368, ClassHash.ofBody(new byte[] {0x68, (byte) 0x83, (byte) 0xc3, 0x40, 1}));
        assertThrows(PacketFormatException.class, () -> ClassHash.ofBody(new byte[3]));
    }
}
