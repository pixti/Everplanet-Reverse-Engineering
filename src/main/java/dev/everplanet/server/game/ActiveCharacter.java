package dev.everplanet.server.game;

import dev.everplanet.server.character.Account;
import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.CharacterStore;
import dev.everplanet.server.character.ChaSelectSerializer;
import dev.everplanet.server.character.PlayerCharacter;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The account's roster and the one selected character of this local server (Python reference: the character part of
 * ep_server.Shared). PqChaSelect of another roster character saves the current one and loads the other.
 *
 * <p>The current character is read by every connection; it is replaced only through {@link #switchTo}, so the field is
 * {@code volatile} (a reader always sees a fully built character).
 *
 * <p>Threading - the game lock ({@link #lock()}, REVIEW 26.1): every task of every connection scheduler (requests,
 * timers, admin operations, the session close) runs holding it (taken by the scheduler, ClientConnection), and so do
 * the autosave snapshot and the stop save. Game logic therefore runs one task at a time server-wide - the WORLD and
 * the GAME connection never interleave, and a save never sees half of a two-step change (cash spent, item not yet
 * given). Lock order: game lock, then the {@code PlayerCharacter} monitor, the sub-object monitors, {@code fileOrder},
 * the store's write lock. The game lock is first taken only at a task boundary or at the top of the autosave / stop
 * thread, never inside a monitor. Never wait for another connection's task while holding it (AdminServer waits for
 * its delegated task WITHOUT the lock - holding it there would deadlock until the 10 s timeout).
 */
public final class ActiveCharacter {

    private static final Logger LOG = Logger.getLogger(ActiveCharacter.class.getName());

    private final GameData data;
    private final CharacterStore store;
    private final Account account;
    private final ReentrantLock lock = new ReentrantLock(true);
    /** save files are written in snapshot order (taken under {@link #lock}, released after the write). */
    private final ReentrantLock fileOrder = new ReentrantLock();
    private volatile PlayerCharacter current;

    public ActiveCharacter(GameData data, CharacterStore store, String accountName) {
        this.data = data;
        this.store = store;
        this.account = new Account(store, data.characterFactory(), accountName, data.bagSize());
        // like the reference: the server starts with the capture character's id (899); PqChaSelect switches later
        this.current = load(data.chaSelect().templateCharId());
        account.ensure(current.charId());
    }

    private PlayerCharacter load(long charId) {
        CharacterSave s = store.read(charId);
        boolean fromFile = s != null;
        if (s == null) {
            store.keepUnreadable(charId, LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")));
            s = data.chaSelect().defaultSave();
            LOG.info("SAVE none for " + charId + " -> template character (captured T1-1 PrChaSelect values)"
                    + (store.enabled() ? "" : " [saving disabled]"));
        } else {
            LOG.info(String.format("SAVE load character-%d: %s L%d exp %d money %d", charId, s.name, s.level, s.exp, s.money));
        }
        return PlayerCharacter.fromSave(s, fromFile, data.chaSelect().templateJob(), data.items(), data.bagSize(), data.progression());
    }

    public PlayerCharacter get() {
        return current;
    }

    public Account account() {
        return account;
    }

    public CharacterStore store() {
        return store;
    }

    /** the save of another character of this account by name (gift / post receivers), or null. */
    public CharacterSave otherByName(long exceptId, String name) {
        if (account == null || name == null || name.isEmpty()) {
            return null;
        }
        for (Account.Entry e : account.characters()) {
            if (e.charId == exceptId) {
                continue;
            }
            CharacterSave cs = store.read(e.charId);
            if (cs != null && name.equals(cs.name)) {
                return cs;
            }
        }
        return null;
    }

    /** saves the current character, then loads another roster character. */
    public void switchTo(long charId) {
        lock.lock();
        try {
            save("character switch");
            current = load(charId);
            LOG.info(String.format("ACCOUNT active character -> %d %s (L%d job %d)", current.charId(), current.name(), current.level(), current.job()));
        } finally {
            lock.unlock();
        }
    }

    /**
     * PqChaRename: renames a roster character (the live one in memory, any other in its file). 0 = done, NAME_TAKEN for
     * a blank / used name, 1 when the character is not on the roster. The new name follows the character creation rules
     * ({@link Account#create}: stripped, 1 .. {@link Account#MAX_NAME_LENGTH} characters, unique) - a rename must not make a
     * name that PqChaCreate refuses.
     */
    public long rename(long charId, String name) {
        lock.lock();
        try {
            if (account().find(charId) == null) {
                return 1;
            }
            name = name == null ? "" : name.strip();
            if (name.isEmpty() || name.length() > Account.MAX_NAME_LENGTH || account().nameTaken(name)) {
                return dev.everplanet.server.character.CharacterListSerializer.NAME_TAKEN;
            }
            if (charId == current.charId()) {
                current.rename(name);
                save("rename");
                return 0;
            }
            dev.everplanet.server.character.CharacterSave other = store.read(charId);
            if (other == null) {
                return 1;
            }
            other.name = name;
            return store.save(other, "rename") ? 0 : 1;
        } finally {
            lock.unlock();
        }
    }

    /**
     * the server-wide game lock (see the class comment). Fair, so the endless timers of a game connection cannot starve
     * the autosave or the server stop. A {@link ReentrantLock} rather than a monitor: a virtual thread waiting for it
     * never pins its carrier.
     */
    public ReentrantLock lock() {
        return lock;
    }

    /**
     * writes the current character (only when changed); a failure is logged and never ends the session. Called from a
     * game task (the lock is already held) the file is written before this returns, as before; see {@link #saveHeld}.
     */
    public boolean save(String why) {
        lock.lock();
        return saveHeld(why);
    }

    /** the periodic autosave (autosave thread): waits for the running game task, if any, then saves. */
    public boolean autosave() throws InterruptedException {
        lock.lockInterruptibly();
        return saveHeld("autosave");
    }

    /**
     * the last save at server stop: waits at most {@code wait} for a running game task. When it does not end in time
     * (blocked in a socket write, ...) the save is skipped with a warning - the last consistent save (autosave, at most
     * a few seconds old) stays, instead of a file written from half a change.
     */
    public boolean saveFinal(String why, Duration wait) {
        boolean locked;
        try {
            locked = lock.tryLock(wait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            locked = false;
        }
        if (!locked) {
            LOG.warning(String.format("SAVE SKIPPED (%s): a game task still runs after %d ms - the last save is kept", why, wait.toMillis()));
            return false;
        }
        return saveHeld(why);
    }

    /**
     * Entered holding {@link #lock} (one hold, released here before returning). The snapshot and its JSON text are made
     * under the lock, so the file never holds half of a game task's change (the text is a detached copy - the save
     * still points to live maps). The file write then runs after the hold is released: for the outermost hold
     * (autosave, server stop) the game goes on during the disk I/O; inside a game task the task's own hold remains and
     * the write stays synchronous. {@link #fileOrder}, taken before the hold is released, keeps the files in snapshot
     * order (an older snapshot never overwrites a newer one).
     */
    private boolean saveHeld(String why) {
        CharacterSave snap;
        String json;
        try {
            snap = current.toSave();
            json = store.enabled() ? store.json(snap) : null;
            fileOrder.lock();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "SAVE FAILED (" + why + ")", e);
            return false;
        } finally {
            lock.unlock();
        }
        try {
            return store.write(snap, json, why);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "SAVE FAILED (" + why + ")", e);
            return false;
        } finally {
            fileOrder.unlock();
        }
    }

    /** the save of a roster character: the live state for the current one, its file otherwise. */
    public CharacterSave saveOf(long charId) {
        return charId == current.charId() ? current.toSave() : store.read(charId);
    }

    public byte[] chaSelect() {
        ChaSelectSerializer s = data.chaSelect();
        return s.serialize(current.toSave());
    }
}
