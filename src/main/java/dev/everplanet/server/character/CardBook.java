package dev.everplanet.server.character;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The monster card book of a character (Java-only save keys {@code cardBook}, {@code cardSlots}): card slots -> cards.
 * A card = MonsterCardTable id, gold flag, accumulated xp (the level follows from the xp, MonsterCardData.level).
 * 25 slots (MonsterCardSetup '25 + 50' up to maxInvenCount 75). Only touched under the game lock (ActiveCharacter); the
 * methods are also {@code synchronized}.
 */
public final class CardBook {

    public record Card(int cardId, boolean gold, long xp) {
    }

    public static final int BASE_SLOTS = 25;

    private final Map<Integer, Card> slots = new TreeMap<>();
    private int capacity = BASE_SLOTS;
    /** the book was given (PrMonsterCardBookOpen at the NPC): without it the K client refuses card items ('몬스터 도감을 얻은 후에'). */
    private boolean opened;

    public synchronized boolean opened() {
        return opened;
    }

    public synchronized void setOpened(boolean v) {
        opened = v;
    }

    public synchronized int capacity() {
        return capacity;
    }

    public synchronized void setCapacity(int n) {
        capacity = Math.max(BASE_SLOTS, n);
    }

    public synchronized Card at(int slot) {
        return slots.get(slot);
    }

    public synchronized Map<Integer, Card> all() {
        return Map.copyOf(slots);
    }

    /** puts a card into the first free slot; its slot, or -1 when the book is full. */
    public synchronized int add(Card c) {
        for (int i = 0; i < capacity; i++) {
            if (!slots.containsKey(i)) {
                slots.put(i, c);
                return i;
            }
        }
        return -1;
    }

    public synchronized void put(int slot, Card c) {
        slots.put(slot, c);
    }

    public synchronized Card remove(int slot) {
        return slots.remove(slot);
    }

    synchronized void load(List<CharacterSave.SavedCard> saved, Integer cap) {
        slots.clear();
        if (saved != null) {
            for (CharacterSave.SavedCard s : saved) {
                slots.put(s.slot, new Card(s.card, s.gold, s.xp));
            }
        }
        capacity = cap == null ? BASE_SLOTS : Math.max(BASE_SLOTS, cap);
    }

    synchronized List<CharacterSave.SavedCard> saved() {
        List<CharacterSave.SavedCard> out = new ArrayList<>();
        slots.forEach((k, c) -> {
            CharacterSave.SavedCard s = new CharacterSave.SavedCard();
            s.slot = k;
            s.card = c.cardId();
            s.gold = c.gold();
            s.xp = c.xp();
            out.add(s);
        });
        return out;
    }
}
