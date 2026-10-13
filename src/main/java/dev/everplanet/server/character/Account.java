package dev.everplanet.server.character;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * The account's character roster {@code saves/account-<name>.json} (Python reference account_store.Account): several
 * characters per account, create / delete / restore. Character state stays in the character files.
 *
 * <p>Deletion is two-step like the original: PqChaDelete marks the character (the list shows it as pending), the
 * client then confirms with PuChaDeleteComplete and the file is archived (never erased).
 */
public final class Account {

    private static final Logger LOG = Logger.getLogger(Account.class.getName());
    /** localhost limit; the original account slot count is not in the client data (T1 used 3). */
    public static final int MAX_CHARACTERS = 8;
    public static final int MAX_NAME_LENGTH = 12;

    /** roster file layout (same JSON as the Python reference). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Roster {
        public int version = 1;
        public String name;
        public List<Entry> characters = new ArrayList<>();
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Entry {
        public long charId;
        public int slot;
        public Pending delete;
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Pending {
        public double t;
        public long stamp = CharacterListSerializer.DELETE_STAMP;
    }

    /** outcome of a create request: result code for PrChaCreate, the new save (null when refused), reason. */
    public record CreateResult(long result, CharacterSave save, String reason) {
    }

    private final CharacterStore store;
    private final CharacterFactory factory;
    private final int bagSize;
    private final Path path;
    private final Roster roster;

    public Account(CharacterStore store, CharacterFactory factory, String name, int bagSize) {
        this.store = store;
        this.factory = factory;
        this.bagSize = bagSize;
        this.path = store.dir().resolve("account-" + name + ".json");
        this.roster = load(name);
    }

    private Roster load(String name) {
        if (store.enabled() && Files.isRegularFile(path)) {
            try {
                return CharacterStore.MAPPER.readValue(path.toFile(), Roster.class);
            } catch (IOException e) {
                throw new UncheckedIOException("account file " + path + " unreadable", e);
            }
        }
        Roster r = new Roster();
        r.name = name;
        List<Long> ids = store.characterIds();
        for (int i = 0; i < ids.size(); i++) {
            Entry e = new Entry();
            e.charId = ids.get(i);
            e.slot = i;
            r.characters.add(e);
        }
        LOG.info("ACCOUNT " + name + ": new roster from the existing saves " + ids);
        return r;
    }

    private void write() {
        if (!store.enabled()) {
            return;
        }
        try {
            Files.createDirectories(store.dir());
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            CharacterStore.MAPPER.writeValue(tmp.toFile(), roster);
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("account file " + path + " not written", e);
        }
    }

    /** roster entries by slot. */
    public synchronized List<Entry> characters() {
        List<Entry> out = new ArrayList<>(roster.characters);
        out.sort(Comparator.comparingInt(e -> e.slot));
        return out;
    }

    public synchronized Entry find(long charId) {
        return roster.characters.stream().filter(e -> e.charId == charId).findFirst().orElse(null);
    }

    /** the character loaded at start-up is always on the roster. */
    public synchronized void ensure(long charId) {
        if (find(charId) == null) {
            Entry e = new Entry();
            e.charId = charId;
            e.slot = freeSlot();
            roster.characters.add(e);
            write();
        }
    }

    private int freeSlot() {
        Set<Integer> used = new HashSet<>();
        roster.characters.forEach(e -> used.add(e.slot));
        int s = 0;
        while (used.contains(s)) {
            s++;
        }
        return s;
    }

    /** names are unique per server (world), not per account: every character file counts. */
    public boolean nameTaken(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (long id : store.characterIds()) {
            CharacterSave s = store.read(id);
            if (s != null && s.name != null && s.name.toLowerCase(Locale.ROOT).equals(n)) {
                return true;
            }
        }
        return false;
    }

    private long nextId() {
        long max = 0;
        for (Entry e : roster.characters) {
            max = Math.max(max, e.charId);
        }
        for (long id : store.characterIds()) {
            max = Math.max(max, id);
        }
        for (long id : store.deletedIds()) {
            max = Math.max(max, id);
        }
        return max + 1;
    }

    public synchronized CreateResult create(CharacterFactory.CreateRequest req) {
        String name = req.name().strip();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            return new CreateResult(CharacterListSerializer.CREATE_SAME_NAME, null, "name length " + name.length());
        }
        if (nameTaken(name)) {
            return new CreateResult(CharacterListSerializer.CREATE_SAME_NAME, null, "name '" + name + "' in use");
        }
        long active = roster.characters.stream().filter(e -> e.delete == null).count();
        if (active >= MAX_CHARACTERS) {
            return new CreateResult(1, null, "roster full (" + MAX_CHARACTERS + ", localhost limit)");
        }
        long id = nextId();
        CharacterSave save = factory.create(id, req.withName(name), bagSize);
        store.save(save, "character created");
        Entry e = new Entry();
        e.charId = id;
        e.slot = freeSlot();
        roster.characters.add(e);
        write();
        return new CreateResult(0, save, "created");
    }

    public synchronized boolean markDelete(long charId) {
        Entry e = find(charId);
        if (e == null) {
            return false;
        }
        e.delete = new Pending();
        e.delete.t = System.currentTimeMillis() / 1000.0;
        write();
        return true;
    }

    public synchronized boolean restore(long charId) {
        Entry e = find(charId);
        if (e == null || e.delete == null) {
            return false;
        }
        e.delete = null;
        write();
        return true;
    }

    /** removes a pending-deletion character; its file moves to saves/deleted/. */
    public synchronized boolean finalizeDelete(long charId) {
        Entry e = find(charId);
        if (e == null || e.delete == null) {
            return false;
        }
        roster.characters.remove(e);
        write();
        store.archiveDeleted(charId, LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        return true;
    }
}
