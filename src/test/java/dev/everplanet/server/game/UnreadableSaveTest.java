package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** a start with a damaged save file must not lose it: the template character's save replaces the file (WORK.md 4.120). */
class UnreadableSaveTest {

    @TempDir
    Path saves;

    @Test
    @DisplayName("the damaged file is kept beside the new save")
    void kept() throws IOException {
        Path file = saves.resolve("character-899.json");
        String broken = "{\"char_id\": 899, \"level\": 48, \"name\": \"cut of";
        Files.writeString(file, broken);
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.save = true;
        try (GameScenario sc = GameScenario.entered(b)) {
            sc.server.context().character().get().inventory().moneyDelta(5);
            sc.server.context().character().save("test");
        }
        assertNotEquals(broken, Files.readString(file));
        try (Stream<Path> l = Files.list(saves)) {
            List<Path> kept = l.filter(p -> p.getFileName().toString().startsWith("character-899.json.unreadable-")).toList();
            assertEquals(1, kept.size());
            assertEquals(broken, Files.readString(kept.get(0)));
        }
    }
}
