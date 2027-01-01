package dev.everplanet.server.character;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Character save files {@code <dir>/character-<id>.json} (Python reference char_store.Store).
 *
 * <p>Writes are atomic: the JSON goes to a temporary file which then replaces the save in one rename, so a crash
 * while saving never leaves a half-written character. Unchanged state is not rewritten.
 */
public final class CharacterStore {

    private static final Logger LOG = Logger.getLogger(CharacterStore.class.getName());
    private static final Pattern FILE = Pattern.compile("character-(\\d+)\\.json");

    /** sorted keys like the Python json.dump(sort_keys=True): saves diff cleanly between the two servers. */
    static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    private final Path dir;
    private final boolean enabled;
    private final Object writeLock = new Object();
    private String lastWritten;

    public CharacterStore(Path dir, boolean enabled) {
        this.dir = dir;
        this.enabled = enabled;
    }

    public Path dir() {
        return dir;
    }

    public boolean enabled() {
        return enabled;
    }

    public Path path(long charId) {
        return dir.resolve("character-" + charId + ".json");
    }

    /** the save of a character, or null (no file / unreadable). */
    public CharacterSave read(long charId) {
        Path p = path(charId);
        if (!enabled || !Files.isRegularFile(p)) {
            return null;
        }
        try {
            CharacterSave save = MAPPER.readValue(p.toFile(), CharacterSave.class);
            if (save.version > CharacterSave.VERSION) {
                LOG.warning("SAVE " + p.getFileName() + " has version " + save.version + ", this server writes " + CharacterSave.VERSION
                        + ": made by a newer server? Unknown keys are kept as they are");
            }
            save.isolateBroken().forEach(l -> LOG.warning("SAVE " + p.getFileName() + " " + l));
            return save;
        } catch (IOException e) {
            LOG.warning("SAVE " + p + " unreadable: " + e.getMessage());
            return null;
        }
    }

    /**
     * Keeps a copy of a save file that exists but cannot be read, before the caller goes on with a template character whose
     * next save replaces that file. Returns the copy, or null when there is no such file. Fails when the copy cannot be made:
     * better no start than a lost character.
     */
    public Path keepUnreadable(long charId, String stamp) {
        Path p = path(charId);
        if (!enabled || !Files.isRegularFile(p)) {
            return null;
        }
        Path copy = p.resolveSibling(p.getFileName() + ".unreadable-" + stamp);
        try {
            Files.copy(p, copy);
        } catch (IOException e) {
            throw new UncheckedIOException("save file " + p + " is unreadable and could not be copied", e);
        }
        LOG.warning("SAVE " + p.getFileName() + " is unreadable - kept as " + copy.getFileName());
        return copy;
    }

    /** writes the save if it changed since the last write; returns true when a file was written. */
    public boolean save(CharacterSave save, String why) {
        return enabled && write(save, json(save), why);
    }

    /**
     * the save file text of a save. The text is a detached copy of the state: {@link #write} of it may run after the
     * live objects the save still points to (planet maps, hatcheries) changed again.
     */
    public String json(CharacterSave save) {
        try {
            return MAPPER.writeValueAsString(save);
        } catch (IOException e) {
            throw new UncheckedIOException("save of character " + save.charId + " failed", e);
        }
    }

    /**
     * writes the text {@link #json} made of {@code save} if it changed since the last write; returns true when a file
     * was written. {@code save} is only read for the file name and the log line.
     */
    public boolean write(CharacterSave save, String text, String why) {
        if (!enabled || text == null) {
            return false;
        }
        try {
            synchronized (writeLock) {
                if (text.equals(lastWritten)) {
                    return false;
                }
                Files.createDirectories(dir);
                Path p = path(save.charId);
                Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
                Files.writeString(tmp, text);
                SaveFiles.replace(tmp, p);
                lastWritten = text;
            }
            LOG.info(String.format("SAVE write %s (%s): L%d exp %d money %d, %d records, quests active %s done %d, map %s",
                    path(save.charId).getFileName(), why, save.level, save.exp, save.money, save.records.size(),
                    save.activeQuests.keySet(), save.completedQuests.size(), save.map));
            return true;
        } catch (IOException e) {
            throw new UncheckedIOException("save of character " + save.charId + " failed", e);
        }
    }

    /** ids of every character file in the save folder. */
    public List<Long> characterIds() {
        List<Long> ids = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return ids;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "character-*.json")) {
            for (Path p : ds) {
                Matcher m = FILE.matcher(p.getFileName().toString());
                if (m.matches()) {
                    ids.add(Long.parseLong(m.group(1)));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ids.sort(null);
        return ids;
    }

    /**
     * one-time copy of another server's saves (the Python reference's saves folder) into an empty save folder, so the
     * characters made there are kept. The source is only read.
     */
    public int importFrom(Path source) {
        if (!enabled || !Files.isDirectory(source) || !characterIds().isEmpty()) {
            return 0;
        }
        int n = 0;
        try {
            Files.createDirectories(dir);
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(source, "{character-*.json,account-*.json}")) {
                for (Path p : ds) {
                    if (p.getFileName().toString().matches("(character-\\d+|account-[\\w-]+)\\.json")) {
                        Files.copy(p, dir.resolve(p.getFileName()));
                        n++;
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("save import from " + source + " failed", e);
        }
        return n;
    }

    /** moves a deleted character's file to {@code deleted/} (kept, never erased). */
    public void archiveDeleted(long charId, String stamp) {
        Path src = path(charId);
        if (!enabled || !Files.isRegularFile(src)) {
            return;
        }
        try {
            Path d = dir.resolve("deleted");
            Files.createDirectories(d);
            Files.move(src, d.resolve("character-" + charId + "." + stamp + ".json"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** ids of archived (deleted) characters - never reused for new characters. */
    public List<Long> deletedIds() {
        List<Long> ids = new ArrayList<>();
        Path d = dir.resolve("deleted");
        if (!Files.isDirectory(d)) {
            return ids;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(d, "character-*.json")) {
            Pattern p = Pattern.compile("character-(\\d+)");
            for (Path f : ds) {
                Matcher m = p.matcher(f.getFileName().toString());
                if (m.find()) {
                    ids.add(Long.parseLong(m.group(1)));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return ids;
    }
}
