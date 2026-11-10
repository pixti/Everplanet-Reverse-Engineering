package dev.everplanet.server.character;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The 버디몬 (pets) of a character (Java-only save key {@code buddymons}; WORK.md 4.99): the pet bag (slot -> pet, 4 slots,
 * PetDb maxMyPetsSize 12 with 252020002 버디몬 가방 확장권), the hatcheries (부화기: an egg, its nutrition and the hatching
 * time left), the representative and the summoned pet. The client names pets by their bag slot (pet record +8 = 'slotIdx',
 * K 0x6bf040) and hatcheries by a u64 id (hatchery record +8 = 'phId', K 0x4d0020) = the serial of a 버디몬 부화기 item
 * (ItemClass 122, K 0xacd195) - one hatchery per hatchery item in the bags. Only touched under the game lock (ActiveCharacter);
 * the methods are also {@code synchronized}.
 */
public final class Buddymons {

    public static final int BASE_BAG = 4;
    public static final int BASE_HATCHERIES = 0;
    /** the nutrition a new egg starts with and the most it holds (GUESS: the 'pnNutrity' bar out of 100). */
    public static final int EGG_NUTRITION = 100;

    /**
     * pet state (record +0x14): 0 normal, 2 summoned (the K pet window shows the pet in state 2, 0x6bccf5 - K 실기 2026-10-23),
     * 3 기절 (life 0 - the K pet window offers 깨우기 for 3, K 0x6bf132).
     */
    public static final int STATE_NORMAL = 0;
    public static final int STATE_SUMMONED = 2;
    public static final int STATE_FAINT = 3;

    /** hatchery state (record +0x1c - K 0x6c6a81: 1 = 부화 중, 2 = incubationFailed / eggDead, 3 = 부화 완료). */
    public static final int EGG_HATCHING = 1;
    public static final int EGG_DEAD = 2;
    public static final int EGG_HATCHED = 3;

    public static final class Pet {
        public int petId;
        public String name = "";
        public int level = 1;
        public long xp;
        public int hp;
        public int life = 100;
        public int satiety = 100;
        public int intimacy;
        public int grade = 1;
        public int state;
        public boolean cash;
        /** 특기: {type, param} (K name table 0xe62b98: 1 buffSupport (param = the buff), 2 itemPickUp). */
        public List<long[]> abilities = new ArrayList<>();
        /** the day (yyyy-mm-dd) of the last 선물 받기. */
        public String presentDay;
        /** registered feed items (먹이 등록) and 자동 먹기. */
        public List<Long> feedItems = new ArrayList<>();
        public boolean autoFeed;

        public Pet copy() {
            Pet p = new Pet();
            p.petId = petId;
            p.name = name;
            p.level = level;
            p.xp = xp;
            p.hp = hp;
            p.life = life;
            p.satiety = satiety;
            p.intimacy = intimacy;
            p.grade = grade;
            p.state = state;
            p.cash = cash;
            p.abilities = new ArrayList<>(abilities.stream().map(long[]::clone).toList());
            p.presentDay = presentDay;
            p.feedItems = new ArrayList<>(feedItems);
            p.autoFeed = autoFeed;
            return p;
        }
    }

    public static final class Hatchery {
        public long id;
        public long egg;
        public boolean cashEgg;
        public int nutrition;
        public int state;
        /** hatching seconds still to go (counted only while the egg has nutrition). */
        public long remainS;
        /** wall clock seconds of the last progress update. */
        public long updatedS;

        public boolean empty() {
            return egg == 0;
        }

        public void clear() {
            egg = 0;
            cashEgg = false;
            nutrition = 0;
            state = 0;
            remainS = 0;
            updatedS = 0;
        }
    }

    private final Map<Integer, Pet> bag = new TreeMap<>();
    private final List<Hatchery> hatcheries = new ArrayList<>();
    private int bagSize = BASE_BAG;
    private Integer representative;
    private Integer summoned;

    public Buddymons() {
        defaultHatcheries();
    }

    private void defaultHatcheries() {
        while (hatcheries.size() < BASE_HATCHERIES) {
            Hatchery h = new Hatchery();
            h.id = hatcheries.size() + 1;
            hatcheries.add(h);
        }
    }

    public synchronized int bagSize() {
        return bagSize;
    }

    public synchronized void setBagSize(int n) {
        bagSize = Math.max(BASE_BAG, n);
    }

    public synchronized Map<Integer, Pet> bag() {
        return new TreeMap<>(bag);
    }

    public synchronized Pet at(int slot) {
        return bag.get(slot);
    }

    public synchronized int freeSlot() {
        for (int i = 0; i < bagSize; i++) {
            if (!bag.containsKey(i)) {
                return i;
            }
        }
        return -1;
    }

    /** puts a new pet into the first free slot: the slot, or -1 when the bag is full. */
    public synchronized int add(Pet p) {
        int s = freeSlot();
        if (s >= 0) {
            bag.put(s, p);
        }
        return s;
    }

    public synchronized Pet remove(int slot) {
        Pet p = bag.remove(slot);
        if (p != null && representative != null && representative == slot) {
            representative = null;
        }
        if (p != null && summoned != null && summoned == slot) {
            summoned = null;
        }
        return p;
    }

    public synchronized Integer representative() {
        return representative;
    }

    public synchronized void setRepresentative(Integer slot) {
        representative = slot;
    }

    public synchronized Integer summoned() {
        return summoned;
    }

    /** the summoned pet (state 2 on its record; the one before back to normal unless fainted). */
    public synchronized void setSummoned(Integer slot) {
        if (summoned != null && bag.get(summoned) != null && bag.get(summoned).state == STATE_SUMMONED) {
            bag.get(summoned).state = STATE_NORMAL;
        }
        summoned = slot;
        if (slot != null && bag.get(slot) != null) {
            bag.get(slot).state = STATE_SUMMONED;
        }
    }

    public synchronized List<Hatchery> hatcheries() {
        return List.copyOf(hatcheries);
    }

    /** one hatchery per hatchery item serial: new ones added, those whose item is gone dropped; true when the list changed. */
    public synchronized boolean syncHatcheries(java.util.Collection<Long> serials) {
        boolean changed = hatcheries.removeIf(h -> !serials.contains(h.id));
        for (long id : serials) {
            if (hatcheries.stream().noneMatch(h -> h.id == id)) {
                Hatchery h = new Hatchery();
                h.id = id;
                hatcheries.add(h);
                changed = true;
            }
        }
        return changed;
    }

    public synchronized Hatchery hatchery(long id) {
        return hatcheries.stream().filter(h -> h.id == id).findFirst().orElse(null);
    }

    synchronized void load(CharacterSave.SavedBuddymons s) {
        bag.clear();
        hatcheries.clear();
        bagSize = BASE_BAG;
        representative = null;
        summoned = null;                    // a relog starts unsummoned (GUESS)
        if (s != null) {
            if (s.pets != null) {
                s.pets.forEach((k, p) -> bag.put(Integer.parseInt(k), p));
                bag.values().stream().filter(p -> p.state == STATE_SUMMONED).forEach(p -> p.state = STATE_NORMAL);
            }
            if (s.hatcheries != null) {
                hatcheries.addAll(s.hatcheries);
            }
            bagSize = Math.max(BASE_BAG, s.bagSize);
            representative = s.representative;
        }
        defaultHatcheries();
    }

    synchronized CharacterSave.SavedBuddymons saved() {
        if (bag.isEmpty() && hatcheries.stream().allMatch(Hatchery::empty) && hatcheries.size() == BASE_HATCHERIES && bagSize == BASE_BAG) {
            return null;
        }
        CharacterSave.SavedBuddymons s = new CharacterSave.SavedBuddymons();
        bag.forEach((k, p) -> s.pets.put(String.valueOf(k), p.copy()));
        s.hatcheries = new ArrayList<>(hatcheries);
        s.bagSize = bagSize;
        s.representative = representative;
        return s;
    }
}
