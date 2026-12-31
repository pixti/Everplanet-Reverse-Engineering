package dev.everplanet.server.character;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.network.GameServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** a damaged item record is set aside in the save instead of stopping the character from loading (WORK.md 4.119). */
class BrokenRecordsTest {

    @TempDir
    Path dir;

    private static final String SWORD = "0519c3ff0b04001e00";

    /** cut item, cut date, cut vint, cut equipment, negative 0x20 count, trailing byte, not hex, empty. */
    private static final List<String> BROKEN = List.of("0119c3", "1119c3ff0b", "8119c3ff0b", "0519c3ff0b0400", "0519c3ff0b2000ffffffff",
            SWORD + "00", "zz", "");

    private static CharacterSave save() {
        CharacterSave s = new CharacterSave();
        s.charId = 1;
        s.name = "x";
        s.records.put("200", SWORD);
        s.records.put("201", "00");
        return s;
    }

    @Test
    @DisplayName("each kind of damage is found, moved with its bytes, and written back")
    void isolate() {
        CharacterSave s = save();
        for (int i = 0; i < BROKEN.size(); i++) {
            s.records.put(Integer.toString(210 + i), BROKEN.get(i));
        }
        s.records.put("bag", SWORD);
        CharacterStore store = new CharacterStore(dir, true);
        assertTrue(store.save(s, "test"));
        CharacterSave r = store.read(1);
        assertEquals(Map.of("200", SWORD, "201", "00"), r.records);
        assertEquals(BROKEN.size() + 1, r.brokenRecords.size());
        for (int i = 0; i < BROKEN.size(); i++) {
            assertEquals(BROKEN.get(i), r.brokenRecords.get(Integer.toString(210 + i)));
        }
        assertTrue(store.save(r, "test"));
        assertEquals(r.brokenRecords, store.read(1).brokenRecords, "kept by the next save");
    }

    @Test
    @DisplayName("a set aside record goes back when it is readable and its slot is free; a second one of the slot is kept too")
    void restore() {
        CharacterSave s = save();
        s.brokenRecords.put("200", SWORD);
        s.brokenRecords.put("205", SWORD);
        s.brokenRecords.put("206", "0119c3");
        s.records.put("206", "zz");
        assertEquals(2, s.isolateBroken().size());
        assertEquals(SWORD, s.records.get("205"));
        assertEquals(Map.of("200", SWORD, "206", "0119c3", "206#2", "zz"), s.brokenRecords);
        assertNull(s.records.get("206"));
    }

    @Test
    @DisplayName("the server starts with a damaged save, the other items are there and the damaged bytes survive its save")
    void server() throws IOException {
        ServerConfig.Builder b = TestServers.config(dir);
        b.game.save = true;
        long id;
        try (GameServer server = GameServer.start(b.build()); TestClient c = new TestClient(server.port())) {
            assertNotNull(c.read());
            var pc = server.context().character().get();
            id = pc.charId();
            pc.inventory().put(230, 201311001, 1, java.util.HexFormat.of().parseHex(SWORD));
        }
        CharacterStore store = new CharacterStore(dir, true);
        CharacterSave s = store.read(id);
        assertEquals(SWORD, s.records.get("230"));
        s.records.put("231", "0119c3");
        store.save(s, "damage");
        try (GameServer server = GameServer.start(b.build())) {
            var pc = server.context().character().get();
            assertEquals(id, pc.charId());
            assertEquals(201311001L, pc.inventory().itemAt(230));
            assertNull(pc.inventory().itemAt(231));
            assertEquals("0119c3", pc.toSave().brokenRecords.get("231"));
        }
        assertEquals("0119c3", store.read(id).brokenRecords.get("231"));
    }

    @Test
    @DisplayName("no record of the existing saves is set aside")
    void existingSaves() throws IOException {
        Path saves = ReferenceData.root().resolve("tools/local_server/saves");
        int n = 0;
        try (Stream<Path> files = Files.list(saves)) {
            for (Path p : files.filter(f -> f.getFileName().toString().matches("character-\\d+\\.json")).toList()) {
                CharacterSave s = CharacterStore.MAPPER.readValue(p.toFile(), CharacterSave.class);
                s.records.forEach((slot, hex) -> assertNull(ItemRecord.problem(hex), p.getFileName() + " slot " + slot));
                n += s.records.size();
            }
        }
        assertTrue(n > 0);
    }
}
