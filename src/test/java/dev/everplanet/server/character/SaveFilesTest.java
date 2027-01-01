package dev.everplanet.server.character;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** replacing a save file another program has open, unreadable and newer save files (WORK.md 4.120). */
class SaveFilesTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("a refused rename is repeated, the last error comes out, hopeless errors at once")
    void retry() throws IOException {
        Path tmp = Files.writeString(dir.resolve("a.tmp"), "new");
        Path target = Files.writeString(dir.resolve("a.json"), "old");
        AtomicInteger n = new AtomicInteger();
        SaveFiles.replace(tmp, target, (a, b) -> {
            if (n.incrementAndGet() < 4) {
                throw new AccessDeniedException(b.toString());
            }
        });
        assertEquals(4, n.get());
        n.set(0);
        assertThrows(AccessDeniedException.class, () -> SaveFiles.replace(tmp, target, (a, b) -> {
            n.incrementAndGet();
            throw new AccessDeniedException(b.toString());
        }));
        assertEquals(6, n.get());
        n.set(0);
        assertThrows(AtomicMoveNotSupportedException.class, () -> SaveFiles.replace(tmp, target, (a, b) -> {
            n.incrementAndGet();
            throw new AtomicMoveNotSupportedException("a", "b", "");
        }));
        assertEquals(1, n.get());
        assertEquals("old", Files.readString(target));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @DisplayName("a real save while another program has the file open: written once it is free, the old file stays until then")
    void openElsewhere() throws Exception {
        CharacterStore store = new CharacterStore(dir, true);
        CharacterSave s = new CharacterSave();
        s.charId = 7;
        s.name = "old";
        assertTrue(store.save(s, "test"));
        s.name = "new";
        try (RandomAccessFile open = new RandomAccessFile(store.path(7).toFile(), "r")) {
            assertThrows(UncheckedIOException.class, () -> store.save(s, "test"));
            assertEquals('{', open.read());
        }
        assertEquals("old", store.read(7).name);
        RandomAccessFile open = new RandomAccessFile(store.path(7).toFile(), "r");
        Thread t = Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(60);
                open.close();
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        assertTrue(store.save(s, "test"), "the failed text was not remembered as written");
        t.join();
        assertEquals("new", store.read(7).name);
    }

    @Test
    @DisplayName("an unreadable save is copied before anything can replace it; a missing one is not")
    void unreadable() throws IOException {
        CharacterStore store = new CharacterStore(dir, true);
        assertNull(store.keepUnreadable(7, "x"));
        Files.writeString(store.path(7), "{\"name\": \"half");
        assertNull(store.read(7));
        Path copy = store.keepUnreadable(7, "x");
        assertEquals("{\"name\": \"half", Files.readString(copy));
        assertEquals(List.of(7L), store.characterIds(), "the copy is no character");
        assertThrows(UncheckedIOException.class, () -> store.keepUnreadable(7, "x"), "never over an earlier copy");
    }

    @Test
    @DisplayName("a save of a newer version loads and keeps its version and unknown keys")
    void newerVersion() throws IOException {
        CharacterStore store = new CharacterStore(dir, true);
        Files.writeString(store.path(7), "{\"version\": 9, \"char_id\": 7, \"name\": \"n\", \"future\": [1, 2]}");
        CharacterSave s = store.read(7);
        assertEquals(9, s.version);
        String text = store.json(s);
        assertTrue(text.contains("\"future\""), text);
        assertFalse(text.contains("\"version\" : 1,"), text);
    }
}
