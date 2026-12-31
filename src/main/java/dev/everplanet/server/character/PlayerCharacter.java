package dev.everplanet.server.character;

import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * The selected character while the server runs - the server owns this state (Python reference: the character fields of
 * ep_server.Shared). PrChaSelect / PrChaList are serialized from it, and it is written to the save file on every change
 * point (map change, death, quest, ...) and by the autosave.
 *
 * <p>Threading: the game session thread changes it; saving and the admin channel read it. Fields are plain and the
 * public operations that touch several of them are {@code synchronized}, so a save never sees half an update. Changes
 * spanning several calls or sub-objects are atomic through the server-wide game lock (ActiveCharacter, REVIEW 26.1).
 */
public final class PlayerCharacter {

    private static final Logger LOG = Logger.getLogger(PlayerCharacter.class.getName());
    public static final int REBIRTH_USES_MAX = 5;          // GameConstDb baseMaxRebirthCount
    public static final int REBIRTH_REFILL = 2;            // refilledRebirthCount (K closeRebirthMsg_d '하루에 %d번' shows it)
    public static final int WARP_USES_MAX = 5;             // baseMaxWarpCount
    public static final int WARP_REFILL = 1;               // refilledWarpCount

    // identity / look
    private long charId;
    private String name;
    private int job;
    private int gender;
    private List<Integer> listLook;
    private Map<String, Integer> look;
    private String created;

    // progression
    private int level;
    private long exp;
    private int usedSkillPoints;
    private long vitality;
    private final Map<Long, Integer> skills = new TreeMap<>();

    // vitals: max = the client's own LevelInfo report when it is for the current level, else the formula
    private int hp;
    private int mp;
    private Integer maxHp;
    private Integer maxMp;
    private Integer maxLevel;
    private Integer pdef;
    private final Map<String, Double> combatStats = new TreeMap<>();
    private int loginHp;
    private int loginMp;
    private int fp;
    private CharacterSave.Death death;

    // items / quests
    private Inventory inventory;
    private final QuestLog quests = new QuestLog();
    private final Professions professions = new Professions();
    private final Mailbox mailbox = new Mailbox();
    private final CardBook cardBook = new CardBook();
    private final Buddymons buddymons = new Buddymons();
    private final CashWallet wallet = new CashWallet();
    private final Consignments consignments = new Consignments();
    private final Set<Long> achievementsRewarded = new TreeSet<>();
    private final Map<String, Long> achievementCounters = new TreeMap<>();
    private final Set<Long> titlesOwned = new TreeSet<>();
    private final Map<Long, Integer> titleExpire = new TreeMap<>();
    private String keyActionMap;
    private String chaOption;
    private Integer chaFlags;
    private final int[] openMapFlags = new int[8];
    private boolean openMapsKnown;
    private boolean introPending;
    private final List<long[]> quickSlots = new ArrayList<>();
    private final Set<Long> vehicles = new TreeSet<>();
    /** vehicle -> packed expiry date (PdVehicleAcquired entry [u32 id][u32 date]); absent = no end. */
    private final Map<Long, Integer> vehicleExpire = new TreeMap<>();
    private Long riding;
    private double rideStart;
    private final Map<Long, ActiveBuff> buffs = new LinkedHashMap<>();
    private long buffSerial;

    // places
    private Integer savedMap;
    private double[] savedPos;
    private String safePin;
    private int safePinFails;
    private Map<String, String> brokenRecords = Map.of();
    private List<Long> towerRewards = List.of();
    private Integer hubOrigin;
    private Integer waypoint;
    private int waypointUses;
    private int rebirthUses;
    private String rebirthDay;
    private String vitalityDay;
    private final java.util.Set<Long> dungeonClears = new java.util.TreeSet<>();
    private final Map<Long, Integer> dungeonEntries = new java.util.TreeMap<>();
    private String dungeonDay;

    // my planet
    private Map<String, Object> planet;
    private Map<String, Object> planetOrigin;
    private long bankMoney;
    private final List<Map<String, Object>> planetBoard = new ArrayList<>();
    private String planetWellDay;

    private final Map<String, Object> extra = new HashMap<>();
    private Long title;

    private PlayerCharacter() {
    }

    /**
     * runtime state from a save. {@code fromFile} = loaded from a file (not the captured template): old saves without
     * the HP model start with full formula HP / MP (they carried the template's L1 values whatever the level).
     */
    public static PlayerCharacter fromSave(CharacterSave s, boolean fromFile, int templateJob, ItemData items, int bagSize,
                                           Progression progression) {
        PlayerCharacter c = new PlayerCharacter();
        c.charId = s.charId;
        c.name = s.name;
        c.level = s.level;
        c.exp = s.exp;
        c.usedSkillPoints = s.usedSp;
        c.vitality = s.vitality;
        c.hp = s.hp;
        c.mp = s.mp;
        c.maxHp = s.maxHp;
        c.maxMp = s.maxMp;
        c.maxLevel = s.maxLevel;
        c.pdef = s.pdef;
        if (s.cstats != null) {
            c.combatStats.putAll(s.cstats);
        }
        c.death = s.death;
        c.planet = s.planet;
        c.planetOrigin = s.planetOrigin;
        c.bankMoney = s.bankMoney;
        if (s.planetBoard != null) {
            c.planetBoard.addAll(s.planetBoard);
        }
        c.planetWellDay = s.planetWellDay;
        s.skills.forEach((k, v) -> c.skills.put(Long.parseLong(k), v));
        if (s.vehicleExpire != null) {
            s.vehicleExpire.forEach((k, v) -> c.vehicleExpire.put(Long.parseLong(k), v));
        }
        if (s.vehicles != null) {
            c.vehicles.addAll(s.vehicles);
        }
        double now = System.currentTimeMillis() / 1000.0;
        long maxSerial = 0x3000;
        if (s.buffs != null) {
            for (CharacterSave.SavedBuff b : s.buffs) {
                if (b.dur > 0 && b.t + b.dur / 1000.0 > now + 1) {
                    ActiveBuff a = new ActiveBuff(b.group, b.serial, b.buff, b.t, b.dur, null, false);
                    a.stacks = b.stacks == null ? 1 : Math.max(1, b.stacks);
                    c.buffs.put(b.group, a);
                    maxSerial = Math.max(maxSerial, b.serial);
                }
            }
        }
        c.buffSerial = maxSerial;
        c.job = s.job != null ? s.job : templateJob;
        // job change quests reported before PrChangeJobClass existed are applied now
        for (int q : new TreeSet<>(s.completedQuests)) {
            Integer nj = progression.questJobChange(q);
            if (nj != null && Objects.equals(Progression.jobClass(nj), Progression.jobClass(c.job))
                    && Progression.jobRank(nj) > Progression.jobRank(c.job)) {
                LOG.info("STATE job " + c.job + " -> " + nj + " from completed job change quest " + q);
                c.job = nj;
            }
        }
        c.gender = s.gender != null ? s.gender : 2;
        c.listLook = s.listLook;
        c.look = s.look;
        c.created = s.created;
        c.inventory = Inventory.fromSave(items, bagSize, s.records, s.money, c.job);
        if (s.bagSlots != null) {
            Map<Integer, Integer> extra = new java.util.TreeMap<>();
            s.bagSlots.forEach((k, v) -> extra.put(Integer.parseInt(k), v));
            c.inventory.setExtraSlots(extra);
        }
        Progression.MaxHpMp f = progression.playerMaxHpMp(c.job, c.level);
        if (fromFile && s.hpModel == null && f.hp() != null) {
            LOG.info(String.format("STATE hp/mp %d/%d of an old save -> full %d/%d (%s)", c.hp, c.mp, f.hp(), f.mp(), f.how()));
            c.hp = f.hp();
            c.mp = f.mp();
        }
        Progression.MaxHpMp m = c.statMax(progression);
        if (m.hp() != null) {
            c.hp = Math.min(c.hp, m.hp());
        }
        if (m.mp() != null) {
            c.mp = Math.min(c.mp, m.mp());
        }
        c.loginHp = c.hp;
        c.loginMp = c.mp;
        c.quests.load(s.activeQuests, s.completedQuests);
        c.quests.loadRepeats(s.repeatQuests);
        for (List<Long> q : s.quickslots) {
            c.quickSlots.add(new long[] {q.get(0), q.get(1)});
        }
        c.savedMap = s.map;
        c.savedPos = s.pos == null ? null : s.pos.stream().mapToDouble(Double::doubleValue).toArray();
        c.hubOrigin = s.hubOrigin;
        c.waypoint = s.waypoint;
        c.waypointUses = s.waypointUses;
        c.rebirthUses = s.rebirthUses != null ? s.rebirthUses : REBIRTH_USES_MAX;
        c.rebirthDay = s.rebirthDay;
        c.vitalityDay = s.vitalityDay;
        if (s.dungeonClears != null) {
            c.dungeonClears.addAll(s.dungeonClears);
        }
        if (s.dungeonEntries != null) {
            s.dungeonEntries.forEach((k, v) -> c.dungeonEntries.put(Long.parseLong(k), v));
        }
        c.dungeonDay = s.dungeonDay;
        c.professions.load(s.professions, s.recipes, s.professionPractice);
        c.mailbox.load(s.posts, s.attendance);
        c.cardBook.load(s.cardBook, s.cardSlots);
        c.cardBook.setOpened(Boolean.TRUE.equals(s.cardBookOpened) || !c.cardBook.all().isEmpty());
        c.safePin = s.safePin;
        c.brokenRecords = new LinkedHashMap<>(s.brokenRecords);
        c.safePinFails = s.safePinFails == null ? 0 : s.safePinFails;
        c.towerRewards = s.towerRewards == null ? List.of() : List.copyOf(s.towerRewards);
        c.buddymons.load(s.buddymons);
        c.wallet.load(s);
        c.consignments.load(s);
        if (s.achievements != null) {
            c.achievementsRewarded.addAll(s.achievements);
        }
        if (s.titles != null) {
            c.titlesOwned.addAll(s.titles);
        }
        if (s.titleExpire != null) {
            s.titleExpire.forEach((k, v) -> c.titleExpire.put(Long.parseLong(k), v));
        }
        if (s.achievementCounters != null) {
            c.achievementCounters.putAll(s.achievementCounters);
        }
        c.keyActionMap = s.keyActionMap;
        c.chaOption = s.chaOption;
        c.chaFlags = s.chaFlags;
        if (s.openMapFlags != null && s.openMapFlags.length() == 64) {
            byte[] b = java.util.HexFormat.of().parseHex(s.openMapFlags);
            for (int i = 0; i < 8; i++) {
                c.openMapFlags[i] = java.nio.ByteBuffer.wrap(b, 4 * i, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt();
            }
            c.openMapsKnown = true;
        }
        c.introPending = s.introSeen != null && !s.introSeen;
        c.extra.putAll(s.extra());
        return c;
    }

    /** the save of the current state (same keys as the Python reference). */
    public synchronized CharacterSave toSave() {
        CharacterSave s = new CharacterSave();
        s.charId = charId;
        s.name = name;
        s.job = job;
        s.level = level;
        s.exp = exp;
        s.hp = hp;
        s.mp = mp;
        s.usedSp = usedSkillPoints;
        s.vitality = vitality;
        skills.forEach((k, v) -> s.skills.put(Long.toString(k), v));
        s.money = inventory.money();
        s.records = inventory.saveRecords();
        Map<Integer, Integer> bagExtra = inventory.extraSlots();
        if (bagExtra.isEmpty()) {
            s.bagSlots = null;
        } else {
            s.bagSlots = new java.util.TreeMap<>();
            for (Map.Entry<Integer, Integer> e : bagExtra.entrySet()) {
                s.bagSlots.put(Integer.toString(e.getKey()), e.getValue());
            }
        }
        quests.store(s);
        s.quickslots = new ArrayList<>();
        for (long[] q : quickSlots) {
            s.quickslots.add(List.of(q[0], q[1]));
        }
        s.vehicles = new ArrayList<>(vehicles);
        s.vehicleExpire = new TreeMap<>();
        vehicleExpire.forEach((k, v) -> s.vehicleExpire.put(Long.toString(k), v));
        s.map = savedMap;
        s.pos = savedPos == null ? null : Arrays.stream(savedPos).boxed().toList();
        s.hubOrigin = hubOrigin;
        s.maxHp = maxHp;
        s.maxMp = maxMp;
        s.maxLevel = maxLevel;
        s.pdef = pdef;
        s.cstats = new TreeMap<>(combatStats);
        s.death = death;
        s.hpModel = 1;
        s.planet = planet;
        s.planetOrigin = planetOrigin;
        s.bankMoney = bankMoney;
        s.planetBoard = new ArrayList<>(planetBoard);
        s.planetWellDay = planetWellDay;
        s.waypoint = waypoint;
        s.waypointUses = waypointUses;
        s.gender = gender;
        s.rebirthUses = rebirthUses;
        s.rebirthDay = rebirthDay;
        s.vitalityDay = vitalityDay;
        s.dungeonClears = dungeonClears.isEmpty() ? null : new ArrayList<>(dungeonClears);
        if (dungeonEntries.isEmpty()) {
            s.dungeonEntries = null;
        } else {
            s.dungeonEntries = new TreeMap<>();
            for (Map.Entry<Long, Integer> e : dungeonEntries.entrySet()) {
                s.dungeonEntries.put(Long.toString(e.getKey()), e.getValue());
            }
        }
        s.dungeonDay = dungeonDay;
        s.listLook = listLook;
        s.look = look;
        s.created = created;
        s.buffs = new ArrayList<>();
        buffs.values().stream().sorted(Comparator.comparingLong(b -> b.group)).forEach(b -> {
            if (b.durationMs > 0 && b.region == null) {
                CharacterSave.SavedBuff x = new CharacterSave.SavedBuff();
                x.group = b.group;
                x.serial = b.serial;
                x.buff = b.buff;
                x.t = b.startTime;
                x.dur = b.durationMs;
                x.stacks = b.stacks > 1 ? b.stacks : null;
                s.buffs.add(x);
            }
        });
        s.professions = professions.savedGrades();
        s.recipes = professions.savedRecipes();
        s.professionPractice = professions.savedPractice();
        s.posts = mailbox.savedPosts();
        s.cardBook = cardBook.saved();
        s.cardSlots = cardBook.capacity() > CardBook.BASE_SLOTS ? cardBook.capacity() : null;
        s.cardBookOpened = cardBook.opened() ? Boolean.TRUE : null;
        s.safePin = safePin;
        s.brokenRecords = new LinkedHashMap<>(brokenRecords);
        s.safePinFails = safePinFails > 0 ? safePinFails : null;
        s.towerRewards = new ArrayList<>(towerRewards);
        s.buddymons = buddymons.saved();
        s.attendance = mailbox.savedDays();
        wallet.save(s);
        consignments.save(s);
        s.achievements = new ArrayList<>(achievementsRewarded);
        s.achievementCounters = new TreeMap<>(achievementCounters);
        s.titles = new ArrayList<>(titlesOwned);
        s.titleExpire = new TreeMap<>();
        titleExpire.forEach((k, v) -> s.titleExpire.put(Long.toString(k), v));
        s.keyActionMap = keyActionMap;
        s.chaOption = chaOption;
        s.chaFlags = chaFlags;
        s.openMapFlags = openMapsKnown ? java.util.HexFormat.of().formatHex(openMapFlagBytes()) : null;
        s.introSeen = introPending ? Boolean.FALSE : null;
        extra.forEach(s::putExtra);
        return s;
    }

    /** max HP / MP: the client's LevelInfo report at the current level (exact), else the server formula. */
    public synchronized Progression.MaxHpMp statMax(Progression progression) {
        if (maxHp != null && maxMp != null && maxHp > 0 && maxMp > 0 && maxLevel != null && maxLevel == level) {
            return new Progression.MaxHpMp(maxHp, maxMp, "client LevelInfo L" + level);
        }
        return progression.playerMaxHpMp(job, level);
    }

    /**
     * defender inputs of the client hit formula: the client's LevelInfo report, else rough defaults (pdef 210 = T1
     * L9-13; pdod 6 x level + 40 - LIKELY scale only).
     */
    public synchronized Map<String, Double> combatInputs() {
        Map<String, Double> m = new HashMap<>();
        m.put("pdef", (double) (pdef != null ? pdef : 210));
        m.put("pdod", combatStats.getOrDefault("pdod", 6.0 * level + 40));
        m.put("pbc", combatStats.getOrDefault("pbc", 0.0));
        m.put("pdcb", combatStats.getOrDefault("pdcb", 0.0));
        return m;
    }

    // ---- accessors ----------------------------------------------------------------------------------------------------

    public long charId() {
        return charId;
    }

    public synchronized String name() {
        return name;
    }

    /** PqChaRename (WORK.md 4.103): the new name of this character (the caller checked it is free). */
    public synchronized void rename(String newName) {
        this.name = newName;
    }

    public synchronized int job() {
        return job;
    }

    public synchronized void setJob(int job) {
        this.job = job;
        inventory.setJob(job);
    }

    public int gender() {
        return gender;
    }

    public synchronized int level() {
        return level;
    }

    public synchronized long exp() {
        return exp;
    }

    /** sets level and EXP together (EXP gain, replayed progress). */
    public synchronized void setProgress(int level, long exp) {
        this.level = level;
        this.exp = exp;
    }

    public synchronized int usedSkillPoints() {
        return usedSkillPoints;
    }

    public synchronized void addUsedSkillPoints(int n) {
        usedSkillPoints += n;
    }

    public synchronized void setUsedSkillPoints(int n) {
        usedSkillPoints = n;
    }

    public synchronized long vitality() {
        return vitality;
    }

    /** vitality used by one EXP gain (never below 0); the new value. */
    public synchronized long useVitality(long cost) {
        vitality = Math.max(0, vitality - cost);
        return vitality;
    }

    /**
     * once per local day: + GameConstDb refilledVitality (2,000,000) up to baseMaxVitality (4,000,000). The refill time of
     * the original server is UNKNOWN (localhost: the first character select of a day); the first day of a save only starts
     * counting. true when vitality was added.
     */
    public synchronized boolean refreshVitality(String today) {
        if (today.equals(vitalityDay)) {
            return false;
        }
        boolean first = vitalityDay == null;
        vitalityDay = today;
        if (first || vitality >= Progression.MAX_VITALITY) {
            return false;
        }
        vitality = Progression.refilledVitality(vitality);
        return true;
    }

    public synchronized int skillLevel(long skill) {
        return skills.getOrDefault(skill, 0);
    }

    public synchronized void setSkillLevel(long skill, int lvl) {
        skills.put(skill, lvl);
    }

    public synchronized Map<Long, Integer> skills() {
        return Map.copyOf(skills);
    }

    public synchronized int hp() {
        return hp;
    }

    public synchronized int mp() {
        return mp;
    }

    public synchronized void setHpMp(int hp, int mp) {
        this.hp = hp;
        this.mp = mp;
    }

    public synchronized void setHp(int hp) {
        this.hp = hp;
    }

    public synchronized void setMp(int mp) {
        this.mp = mp;
    }

    public synchronized Integer reportedMaxHp() {
        return maxHp;
    }

    public synchronized Integer reportedMaxMp() {
        return maxMp;
    }

    /** the client's own maxima (PuLeaveLog_LevelInfo mhp / mmp at level l). */
    public synchronized void setReportedMax(int mhp, int mmp, int atLevel) {
        maxHp = mhp;
        maxMp = mmp;
        maxLevel = atLevel;
    }

    public synchronized void setPdef(int pdef) {
        this.pdef = pdef;
    }

    public synchronized Integer pdef() {
        return pdef;
    }

    public synchronized void setCombatStat(String key, double value) {
        combatStats.put(key, value);
    }

    public synchronized Double combatStat(String key) {
        return combatStats.get(key);
    }

    public synchronized int loginHp() {
        return loginHp;
    }

    public synchronized int loginMp() {
        return loginMp;
    }

    public synchronized int fp() {
        return fp;
    }

    public synchronized void setFp(int fp) {
        this.fp = fp;
    }

    public synchronized CharacterSave.Death death() {
        return death;
    }

    public synchronized boolean isDead() {
        return death != null;
    }

    public synchronized void setDeath(CharacterSave.Death d) {
        death = d;
    }

    public Inventory inventory() {
        return inventory;
    }

    public QuestLog quests() {
        return quests;
    }

    public Professions professions() {
        return professions;
    }

    public CardBook cardBook() {
        return cardBook;
    }

    public Buddymons buddymons() {
        return buddymons;
    }

    public Mailbox mailbox() {
        return mailbox;
    }

    public CashWallet wallet() {
        return wallet;
    }

    public Consignments consignments() {
        return consignments;
    }

    /** marks an achievement's reward as taken; false when it already was. */
    public synchronized boolean takeAchievementReward(long achv) {
        return achievementsRewarded.add(achv);
    }

    /** client settings for the next PrChaSelect (hex key map blob / hex option struct / flags byte; null = untouched). */
    public synchronized void setKeyActionMap(String hex) {
        keyActionMap = hex;
    }

    public synchronized void setChaOption(String hex) {
        chaOption = hex;
    }

    public synchronized void setChaFlags(int flags) {
        chaFlags = flags;
    }

    /** sets open-map flag idx (MapDb openMapFlagIdx, the bit K 0x6d3910 sets before PuMapOpen); false if already set / out of range. */
    public synchronized boolean openMap(int idx) {
        if (idx < 0 || idx >= 256 || (openMapFlags[idx >> 5] & (1 << (idx & 31))) != 0) {
            return false;
        }
        openMapFlags[idx >> 5] |= 1 << (idx & 31);
        openMapsKnown = true;
        return true;
    }

    /** the 32 B open-map bit set (little-endian u32 words, K test 0x6d3880), or null when nothing was ever recorded. */
    public synchronized byte[] openMapFlagBytes() {
        if (!openMapsKnown) {
            return null;
        }
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(32).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int w : openMapFlags) {
            b.putInt(w);
        }
        return b.array();
    }

    /** true once for a new character's first game-server entry (the airship intro), then false. */
    public synchronized boolean takeIntro() {
        boolean p = introPending;
        introPending = false;
        return p;
    }

    public synchronized boolean ownsTitle(long title) {
        return titlesOwned.contains(title);
    }

    /** the packed end date of a title, null = permanent (or not owned). */
    public synchronized Integer titleExpire(long title) {
        return titleExpire.get(title);
    }

    /** records a title with an end date (null = permanent); a permanent title keeps no date. */
    public synchronized void acquireTitle(long title, Integer expire) {
        titlesOwned.add(title);
        if (expire == null) {
            titleExpire.remove(title);
        } else {
            titleExpire.put(title, expire);
        }
    }

    /** removes the titles whose end date is before {@code now}; returns them. */
    public synchronized List<Long> expireTitles(java.time.LocalDateTime now) {
        List<Long> out = new ArrayList<>();
        titleExpire.forEach((t, d) -> {
            if (dev.everplanet.server.item.ItemRecord.unpackDate(d).isBefore(now)) {
                out.add(t);
            }
        });
        out.forEach(t -> {
            titleExpire.remove(t);
            titlesOwned.remove(t);
        });
        return out;
    }

    /** records a title; false when it was owned already. */
    public synchronized boolean acquireTitle(long title) {
        return titlesOwned.add(title);
    }

    public synchronized boolean achievementRewarded(long achv) {
        return achievementsRewarded.contains(achv);
    }

    /** a server-counted achievement stat ("kind:param"), 0 when never counted. */
    public synchronized long achievementCounter(String key) {
        return achievementCounters.getOrDefault(key, 0L);
    }

    /** adds to a counter (delta) or sets it (absolute) and returns the new value. */
    public synchronized long updateAchievementCounter(String key, long value, boolean absolute) {
        return achievementCounters.merge(key, value, (a, b) -> absolute ? b : a + b);
    }

    public synchronized Map<String, Long> achievementCounters() {
        return new TreeMap<>(achievementCounters);
    }

    public synchronized List<long[]> quickSlots() {
        return quickSlots;
    }

    public synchronized void setQuickSlot(int slot, long type, long id) {
        if (slot >= 0 && slot < quickSlots.size()) {
            quickSlots.set(slot, new long[] {type, id});
        }
    }

    public synchronized Set<Long> vehicles() {
        return Set.copyOf(vehicles);
    }

    public synchronized void addVehicle(long v) {
        vehicles.add(v);
    }

    /** the packed expiry date of a vehicle, or null (no end). */
    public synchronized Integer vehicleExpire(long v) {
        return vehicleExpire.get(v);
    }

    /** sets / clears (null) the expiry date of a vehicle. */
    public synchronized void setVehicleExpire(long v, Integer packed) {
        if (packed == null) {
            vehicleExpire.remove(v);
        } else {
            vehicleExpire.put(v, packed);
        }
    }

    /**
     * removes the vehicles whose date is at or before {@code now} from the owned set; their ids. The past date stays, so a
     * vehicle feed can still bring an expired vehicle back ('만료된 후에도 사용 가능', feed item text).
     */
    public synchronized List<Long> removeExpiredVehicles(java.time.LocalDateTime now) {
        List<Long> gone = new ArrayList<>();
        vehicleExpire.forEach((v, d) -> {
            if (vehicles.contains(v) && !dev.everplanet.server.item.ItemRecord.unpackDate(d).isAfter(now)) {
                gone.add(v);
            }
        });
        gone.forEach(vehicles::remove);
        return gone;
    }

    public synchronized boolean ownsVehicle(long v) {
        return vehicles.contains(v);
    }

    public synchronized Long riding() {
        return riding;
    }

    public synchronized double rideStart() {
        return rideStart;
    }

    public synchronized void setRiding(Long vehicle, double since) {
        riding = vehicle;
        rideStart = since;
    }

    /** the live buff map (group -> buff); callers synchronize on this character while iterating. */
    public Map<Long, ActiveBuff> buffs() {
        return buffs;
    }

    public synchronized long nextBuffSerial() {
        return ++buffSerial;
    }

    public synchronized Integer savedMap() {
        return savedMap;
    }

    public synchronized void setSavedMap(Integer m) {
        savedMap = m;
    }

    /** the 금고 비밀번호 value (hex of the client's 32 bytes), null = none. */
    public synchronized String safePin() {
        return safePin;
    }

    public synchronized void setSafePin(String hex) {
        safePin = hex;
        safePinFails = 0;
    }

    /** counts a wrong safe PIN; returns the count (reset by a right one). */
    public synchronized int safePinFailed(boolean wrong) {
        safePinFails = wrong ? safePinFails + 1 : 0;
        return safePinFails;
    }

    /** tower reward items still owed (the bags were full); saved, so they survive a relog and a new run. */
    public synchronized List<Long> towerRewards() {
        return towerRewards;
    }

    public synchronized void setTowerRewards(List<Long> items) {
        towerRewards = List.copyOf(items);
    }

    /** the wrong safe PIN tries in a row (0 after a right one or a new PIN). */
    public synchronized int safePinFails() {
        return safePinFails;
    }

    public synchronized double[] savedPos() {
        return savedPos == null ? null : savedPos.clone();
    }

    public synchronized void setSavedPos(double[] p) {
        savedPos = p == null ? null : p.clone();
    }

    public synchronized Integer hubOrigin() {
        return hubOrigin;
    }

    public synchronized void setHubOrigin(Integer m) {
        hubOrigin = m;
    }

    public synchronized Integer waypoint() {
        return waypoint;
    }

    public synchronized void setWaypoint(Integer m) {
        waypoint = m;
    }

    public synchronized int waypointUses() {
        return waypointUses;
    }

    public synchronized void setWaypointUses(int n) {
        waypointUses = n;
    }

    public synchronized boolean dungeonCleared(long dungeon) {
        return dungeonClears.contains(dungeon);
    }

    public synchronized void markDungeonCleared(long dungeon) {
        dungeonClears.add(dungeon);
    }

    /** today's entries of a dungeon (the counts start again on a new local day). */
    public synchronized int dungeonEntries(long dungeon, String today) {
        if (!today.equals(dungeonDay)) {
            dungeonDay = today;
            dungeonEntries.clear();
        }
        return dungeonEntries.getOrDefault(dungeon, 0);
    }

    public synchronized void countDungeonEntry(long dungeon, String today) {
        dungeonEntries(dungeon, today);
        dungeonEntries.merge(dungeon, 1, Integer::sum);
    }

    public synchronized int rebirthUses() {
        return rebirthUses;
    }

    /**
     * once per local day: 'revive nearby' uses + refilledRebirthCount 2 up to baseMaxRebirthCount 5 (K 0x9e9b67 shows the
     * refill as '하루에 2번만 가까운 곳에서 부활'), travel-receiver uses + refilledWarpCount 1 up to baseMaxWarpCount 5. The day
     * boundary of the original server is UNKNOWN (localhost: the local date); the first day of a save only starts counting.
     * true when the travel-receiver uses changed (the client has them from PrChaSelect's template part otherwise).
     */
    public synchronized boolean refreshRebirthUses(String today) {
        if (today.equals(rebirthDay)) {
            return false;
        }
        boolean first = rebirthDay == null;
        rebirthDay = today;
        if (first) {
            return false;
        }
        rebirthUses = Math.max(rebirthUses, Math.min(REBIRTH_USES_MAX, rebirthUses + REBIRTH_REFILL));
        int before = waypointUses;
        waypointUses = Math.max(waypointUses, Math.min(WARP_USES_MAX, waypointUses + WARP_REFILL));
        return waypointUses != before;
    }

    public synchronized void useRebirth() {
        rebirthUses = Math.max(0, rebirthUses - 1);
    }

    public synchronized Map<String, Object> planet() {
        return planet;
    }

    public synchronized void setPlanet(Map<String, Object> p) {
        planet = p;
    }

    public synchronized Map<String, Object> planetOrigin() {
        return planetOrigin;
    }

    public synchronized void setPlanetOrigin(Map<String, Object> o) {
        planetOrigin = o;
    }

    public synchronized long bankMoney() {
        return bankMoney;
    }

    public synchronized void addBankMoney(long delta) {
        bankMoney += delta;
    }

    public synchronized List<Map<String, Object>> planetBoard() {
        return planetBoard;
    }

    public synchronized String planetWellDay() {
        return planetWellDay;
    }

    public synchronized void setPlanetWellDay(String d) {
        planetWellDay = d;
    }

    public synchronized Long title() {
        return title;
    }

    public synchronized void setTitle(long t) {
        title = t;
    }
}
