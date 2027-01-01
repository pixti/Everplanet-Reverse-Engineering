package dev.everplanet.server.character;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import dev.everplanet.server.item.ItemRecord;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The character save file {@code saves/character-<id>.json} - the same JSON the Python reference writes
 * (ep_server.Shared.to_save), so characters made with either server load in the other.
 *
 * <p>A plain data-transfer object with public fields: Jackson maps snake_case keys to these fields, and
 * {@link #extra} keeps any key this version does not know, so saving never drops data written by the other server.
 * Game logic does not work on this class directly - {@link PlayerCharacter} is the runtime model.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CharacterSave {

    /** the save layout this server writes; a higher number in a file is only reported ({@link CharacterStore#read}). */
    static final int VERSION = 1;

    public int version = VERSION;
    public long charId;
    public String name;
    public Integer job;
    public int level;
    public long exp;
    public int hp;
    public int mp;
    public int usedSp;
    public long vitality;
    public Map<String, Integer> skills = new TreeMap<>();
    public long money;
    public Map<String, String> records = new LinkedHashMap<>();
    /** Java only: item records that could not be read, kept as they were: slot (or slot#n) -> the text ({@link #isolateBroken}). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, String> brokenRecords = new LinkedHashMap<>();

    /**
     * moves every item record that cannot be read out of {@link #records}, so one damaged item neither stops the character
     * from loading nor reaches the client; earlier ones that can be read now go back when their slot is free. Returns a line
     * for the log per change.
     */
    public List<String> isolateBroken() {
        List<String> log = new ArrayList<>();
        for (String key : List.copyOf(brokenRecords.keySet())) {
            String slot = key.replaceFirst("#.*", "");
            if (!records.containsKey(slot) && slot.matches("\\d{1,6}") && ItemRecord.problem(brokenRecords.get(key)) == null) {
                records.put(slot, brokenRecords.remove(key));
                log.add("slot " + slot + ": item record readable again, restored");
            }
        }
        for (String slot : List.copyOf(records.keySet())) {
            String hex = records.get(slot);
            String why = hex == null ? "no record" : slot.matches("\\d{1,6}") ? ItemRecord.problem(hex) : "not a slot number";
            if (why == null) {
                continue;
            }
            records.remove(slot);
            if (hex != null) {
                String key = slot;
                for (int n = 2; brokenRecords.containsKey(key); n++) {
                    key = slot + "#" + n;
                }
                brokenRecords.put(key, hex);
            }
            log.add("slot " + slot + ": item record not readable (" + why + "), set aside in broken_records: " + hex);
        }
        return log;
    }
    /** bag tab (200 .. 1200) -> slots added by expansion tickets (absent = none). */
    public Map<String, Integer> bagSlots;
    public List<Integer> completedQuests = new ArrayList<>();
    public Map<String, List<Integer>> activeQuests = new TreeMap<>();
    public List<List<Long>> quickslots = new ArrayList<>();
    public List<Long> vehicles = new ArrayList<>();
    /** Java only: vehicle id -> packed expiry date (ItemRecord.packDate), for the vehicles that have one. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, Integer> vehicleExpire = new TreeMap<>();
    public Integer map;
    public List<Double> pos;
    public Integer hubOrigin;
    public Integer maxHp;
    public Integer maxMp;
    public Integer maxLevel;
    public Integer pdef;
    public Map<String, Double> cstats = new TreeMap<>();
    public Death death;
    public Integer hpModel;
    public Map<String, Object> planet;
    public Map<String, Object> planetOrigin;
    public long bankMoney;
    public List<Map<String, Object>> planetBoard = new ArrayList<>();
    public String planetWellDay;
    public Integer waypoint;
    public int waypointUses = 5;
    public Integer gender;
    public Integer rebirthUses;
    public String rebirthDay;
    public String vitalityDay;
    /** dungeons cleared at least once (requiredDungeonId), entries of the day (enterableCountPerDay) and that day. */
    public List<Long> dungeonClears;
    public Map<String, Integer> dungeonEntries;
    public String dungeonDay;
    public List<Integer> listLook;
    public Map<String, Integer> look;
    public String created;
    public List<SavedBuff> buffs = new ArrayList<>();
    /** Java only (T3 professions): profession id -> grade, learned recipes. Left out while empty (Python save form). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, Integer> professions = new TreeMap<>();
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<Long> recipes = new ArrayList<>();
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, List<Integer>> professionPractice = new TreeMap<>();
    /** Java only (T3 mail / attendance). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<SavedPost> posts = new ArrayList<>();
    /** Java only: the monster card book (CardBook) and its slot count. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<SavedCard> cardBook = new ArrayList<>();
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Integer cardSlots;
    /** Java only: the monster card book was opened at its NPC once. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Boolean cardBookOpened;
    /** 금고 비밀번호: hex of the 32-byte value the client sends (PqSafePinRegister), null = none (WORK.md 4.105). */
    public String safePin;
    /**
     * wrong safe PIN tries in a row (WORK.md 4.105: the K check window 0x7f0940 shows 'SafePinMismatchLocked' at n = 5), so
     * the lock survives a relog; null = none.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Integer safePinFails;
    /** Java only: tower reward items the full bags could not take, given at the next reward request (Towers). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<Long> towerRewards = new ArrayList<>();
    /** Java only: the 버디몬 (Buddymons). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public SavedBuddymons buddymons;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<String> attendance = new ArrayList<>();
    /** Java only: achievements whose reward was taken. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<Long> achievements = new ArrayList<>();
    /** Java only: titles acquired (PdTitleAcquired). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<Long> titles = new ArrayList<>();
    /** Java only: title -> packed client date of its end (title scrolls with b64 days, WORK.md 4.107). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public java.util.Map<String, Integer> titleExpire = new java.util.TreeMap<>();
    /** Java only: consignment listings (EsaleHandlers). */
    public long saleNext;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<SavedSale> sales = new ArrayList<>();
    /** Java only: cash shop wallet (CashWallet). */
    public Long cash;
    public Long ep;
    public long cashSerial;
    public long cashBoxNext;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<SavedCashBox> cashBoxes = new ArrayList<>();
    /** Java only: server-counted achievement stats, "kind:param" -> total (AchvTable b9 kinds, WORK.md 4.29). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, Long> achievementCounters = new TreeMap<>();
    /**
     * Java only: client settings handed back in PrChaSelect (WORK.md 4.58) - the key map blob of PuSaveKeyActionMap
     * (hex), the 8 B character option struct of PuChangeChaOption (hex) and the flags byte of PuChangeAutoSortInBag.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String keyActionMap;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String chaOption;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Integer chaFlags;
    /** Java only: open-map flags (MapDb openMapFlagIdx bits set by PuMapOpen), PrChaSelect raw_tail +0 32 B - K player +0xdf8 (hex). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String openMapFlags;
    /** Java only: repeatable quests done in the current period, quest -> [count, epoch day, b9 type] (WORK.md 4.66). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, List<Integer>> repeatQuests = new TreeMap<>();
    /** Java only: false for a new character until its first game-server entry (airship intro, WORK.md 4.59); null = seen. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Boolean introSeen;

    private final Map<String, Object> extra = new TreeMap<>();

    /** death state: the map / position of a field death until the revive (PuCharRebirth). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Death {
        public Integer map;
        public List<Double> pos;
        public String cause;
        public double t;
    }

    /** a timed buff kept over a relog (start wall time t in seconds, duration ms). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SavedSale {
        public long id;
        public String record;
        public long price;
        public long unit;
        public long time;
    }

    public static class SavedCashBox {
        public long id;
        public long product;
        public long paid;
        public List<Long> items;
    }

    public static class SavedPost {
        public int id;
        public String sender;
        public String title;
        public String body;
        public long sent;
        public long expire;
        public boolean read;
        public long item;
        public int count;
        /** packed expiry date of the attachment (ItemRecord.packDate), left out when none. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public Integer itemExpire;
        /** exact record (hex) of an attachment with options, left out when none. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public String record;
    }

    public static class SavedBuddymons {
        public Map<String, Buddymons.Pet> pets = new TreeMap<>();
        public List<Buddymons.Hatchery> hatcheries = new ArrayList<>();
        public int bagSize;
        public Integer representative;
    }

    public static class SavedCard {
        public int slot;
        public int card;
        public boolean gold;
        public long xp;
    }

    public static class SavedBuff {
        public long group;
        public long serial;
        public long buff;
        public double t;
        public long dur;
        /** stack count when above 1 (BuffTable b11), else left out. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public Integer stacks;
    }

    @JsonAnySetter
    public void putExtra(String key, Object value) {
        extra.put(key, value);
    }

    @JsonAnyGetter
    public Map<String, Object> extra() {
        return extra;
    }
}
