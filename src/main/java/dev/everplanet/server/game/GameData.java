package dev.everplanet.server.game;

import dev.everplanet.server.achievement.AchievementData;
import dev.everplanet.server.cashshop.CashShopData;
import dev.everplanet.server.room.RoomData;
import dev.everplanet.server.character.ChaSelectSerializer;
import dev.everplanet.server.character.CharacterFactory;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.fixture.ZoneSnapshots;
import dev.everplanet.server.item.CraftData;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.RepairCost;
import dev.everplanet.server.mail.AttendanceData;
import dev.everplanet.server.monster.MonsterCatalog;
import dev.everplanet.server.profession.ProfessionData;
import dev.everplanet.server.skill.BuffData;
import dev.everplanet.server.skill.SkillData;
import dev.everplanet.server.world.WorldData;

/**
 * Entry point to every game data source. Each domain object loads its tables lazily, so building a GameData is cheap
 * and a feature pays only for the tables it uses.
 *
 * <p>Composition instead of a god class: the domain objects ({@link ItemData}, {@link Progression}, ...) own their
 * tables and rules; this class only wires them together and is passed to the game logic.
 */
public final class GameData {

    private final DataRoot root;
    private final int bagSize;
    private final ItemData items;
    private final Progression progression;
    private final RepairCost repairCost;
    private final Lazy<ChaSelectSerializer> chaSelect;
    private final Lazy<CharacterFactory> factory;
    private final SkillData skills;
    private final BuffData buffs;
    private final CombatData combat;
    private final WorldData worldData;
    private final Lazy<dev.everplanet.server.protocol.LoginContent.Lists> contentKr;
    private final dev.everplanet.server.data.StringBag stringBag;
    private final MonsterCatalog monsters;
    private final Lazy<ZoneSnapshots> snapshots;
    private final ProfessionData professions;
    private final CraftData craft;
    private final AttendanceData attendance;
    private final AchievementData achievements;
    private final CashShopData cashShop;
    private final RoomData rooms;
    private final dev.everplanet.server.character.JobSkills jobSkills;
    private final dev.everplanet.server.planet.CropData crops;
    private final dev.everplanet.server.item.WorldDropData worldDrops;
    private final dev.everplanet.server.item.StarDropData starDrops;
    private final dev.everplanet.server.item.MonsterCardData monsterCards;
    private final dev.everplanet.server.item.PetData pets;
    private final dev.everplanet.server.item.MagicStoneData magicStones;

    public GameData(DataRoot root, int bagSize) {
        this(root, bagSize, true);
    }

    /** @param spawnRanks world-rolled monsters roll veteran / chief ranks (--monster-ranks) */
    public GameData(DataRoot root, int bagSize, boolean spawnRanks) {
        this.root = root;
        this.bagSize = bagSize;
        this.items = new ItemData(root);
        this.progression = new Progression(root);
        this.repairCost = new RepairCost(items);
        // the Korean hidden achievements (PrLogin) stay out of the template achievement list (K 2026-10-21, WORK.md 4.78)
        this.chaSelect = Lazy.of(() -> {
            ChaSelectSerializer c = new ChaSelectSerializer(root, bagSize).hidingAchievements(new java.util.HashSet<>(contentKr().achievements()));
            // learned professions / recipes at login (WORK.md 4.107)
            c.useProfessionData(id -> {
                var p = professions().profession(id);
                return p == null || p.primary();
            }, professions()::recipeProfession);
            return c;
        });
        this.factory = Lazy.of(() -> new CharacterFactory(root, items, progression));
        this.skills = new SkillData(root);
        this.buffs = new BuffData(root);
        this.combat = new CombatData(root, skills);
        this.worldData = new WorldData(root, combat, spawnRanks);
        this.monsters = new MonsterCatalog(root);
        this.snapshots = Lazy.of(() -> ZoneSnapshots.load(root));
        this.professions = new ProfessionData(root);
        this.craft = new CraftData(root);
        this.attendance = new AttendanceData(root);
        this.achievements = new AchievementData(root);
        this.cashShop = new CashShopData(root);
        this.rooms = new RoomData(root);
        this.jobSkills = new dev.everplanet.server.character.JobSkills(root);
        this.crops = new dev.everplanet.server.planet.CropData(root);
        this.worldDrops = new dev.everplanet.server.item.WorldDropData(root);
        this.starDrops = new dev.everplanet.server.item.StarDropData(root);
        this.monsterCards = new dev.everplanet.server.item.MonsterCardData(root);
        this.pets = new dev.everplanet.server.item.PetData(root, items);
        this.magicStones = new dev.everplanet.server.item.MagicStoneData(root);
        this.contentKr = Lazy.of(() -> dev.everplanet.server.protocol.LoginContent.korean(root));
        this.stringBag = new dev.everplanet.server.data.StringBag(root);
    }

    public AchievementData achievements() {
        return achievements;
    }

    public CashShopData cashShop() {
        return cashShop;
    }

    public RoomData rooms() {
        return rooms;
    }

    public dev.everplanet.server.character.JobSkills jobSkills() {
        return jobSkills;
    }

    public dev.everplanet.server.planet.CropData crops() {
        return crops;
    }

    public dev.everplanet.server.item.StarDropData starDrops() {
        return starDrops;
    }

    public dev.everplanet.server.item.MonsterCardData monsterCards() {
        return monsterCards;
    }

    public dev.everplanet.server.item.PetData pets() {
        return pets;
    }

    public dev.everplanet.server.item.MagicStoneData magicStones() {
        return magicStones;
    }

    public dev.everplanet.server.item.WorldDropData worldDrops() {
        return worldDrops;
    }

    public AttendanceData attendance() {
        return attendance;
    }

    public CraftData craft() {
        return craft;
    }

    public ProfessionData professions() {
        return professions;
    }

    /** the Korean StringBag: #sb(Group.Key) in script lines -> the sentence. */
    public dev.everplanet.server.data.StringBag stringBag() {
        return stringBag;
    }

    /** the Korean ContentDb lists for PrLogin (LoginContent). */
    public dev.everplanet.server.protocol.LoginContent.Lists contentKr() {
        return contentKr.get();
    }

    public DataRoot root() {
        return root;
    }

    public int bagSize() {
        return bagSize;
    }

    public ItemData items() {
        return items;
    }

    public Progression progression() {
        return progression;
    }

    public RepairCost repairCost() {
        return repairCost;
    }

    public ChaSelectSerializer chaSelect() {
        return chaSelect.get();
    }

    public CharacterFactory characterFactory() {
        return factory.get();
    }

    public SkillData skills() {
        return skills;
    }

    public BuffData buffs() {
        return buffs;
    }

    public CombatData combat() {
        return combat;
    }

    public WorldData worldData() {
        return worldData;
    }

    public MonsterCatalog monsters() {
        return monsters;
    }

    public ZoneSnapshots snapshots() {
        return snapshots.get();
    }
}
