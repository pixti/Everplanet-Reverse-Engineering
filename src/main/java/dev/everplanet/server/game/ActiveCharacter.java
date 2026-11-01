package dev.everplanet.server.game;

import dev.everplanet.server.character.Account;
import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.CharacterStore;
import dev.everplanet.server.character.ChaSelectSerializer;
import dev.everplanet.server.character.PlayerCharacter;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The account's roster and the one selected character of this local server (Python reference: the character part of
 * ep_server.Shared). PqChaSelect of another roster character saves the current one and loads the other.
 *
 * <p>The current character is read by every connection; it is replaced only through {@link #switchTo}, so the field is
 * {@code volatile} (a reader always sees a fully built character).
 */
public final class ActiveCharacter {

    private static final Logger LOG = Logger.getLogger(ActiveCharacter.class.getName());

    private final GameData data;
    private final CharacterStore store;
    private final Account account;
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
    public synchronized void switchTo(long charId) {
        save("character switch");
        current = load(charId);
        LOG.info(String.format("ACCOUNT active character -> %d %s (L%d job %d)", current.charId(), current.name(), current.level(), current.job()));
    }

    /**
     * PqChaRename: renames a roster character (the live one in memory, any other in its file). 0 = done, NAME_TAKEN for
     * a blank / used name, 1 when the character is not on the roster.
     */
    public synchronized long rename(long charId, String name) {
        if (account().find(charId) == null) {
            return 1;
        }
        if (name == null || name.isBlank() || account().nameTaken(name)) {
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
    }

    /** writes the current character (only when changed); a failure is logged and never ends the session. */
    public boolean save(String why) {
        try {
            return store.save(current.toSave(), why);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "SAVE FAILED (" + why + ")", e);
            return false;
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
