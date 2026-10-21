package dev.everplanet.server.combat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.data.XmlFile;
import dev.everplanet.server.skill.SkillData;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Monster combat data from the Korean GameDb (Python reference world_state combat helpers):
 * CombatStatPresetDb DefaultPreset rows (one per level) x preset multipliers (MonsterTable b7) x GameConstDb rank rates.
 */
public final class CombatData {

    /**
     * rank byte -> GameConstDb rate suffix. 2 'veteran' 강인한, 3 'chief' 우두머리 CONFIRMED (client 0x51e896),
     * 4 MiniBoss (T1 HP 1161 = 129 x 9), 5 Boss (T3 3 appears of MonsterTable b5 = 5 monsters; HP rate not measured, LIKELY).
     */
    private static final Map<Integer, String> RANKS = Map.of(2, "veteran", 3, "chief", 4, "miniboss", 5, "boss");

    /** one monster attack skill; ranges in packet units (0 = no limit known). */
    public record AttackSkill(long skill, long skill64, long cooldownMs, long hitMs, Double mult, double minRange, double maxRange,
                              double knockback) {
    }

    /** attack profile of a monster at a level. */
    public record AttackProfile(double attack, String preset, List<AttackSkill> skills, Integer dps, int melee) {

        /**
         * the skills of the plain attack rotation: cooldown -1 skills are cast only by the HP events / Lua scripts (45
         * monsters without a script carry one, e.g. 3030158) - all skills when there is nothing else.
         */
        public List<AttackSkill> rotation() {
            List<AttackSkill> r = skills.stream().filter(k -> k.cooldownMs() >= 0).toList();
            return r.isEmpty() ? skills : r;
        }

        /** the skill of an id (low 32 bits), or null. */
        public AttackSkill skill(long skill) {
            return skills.stream().filter(k -> k.skill() == (skill & 0xffffffffL)).findFirst().orElse(null);
        }
    }

    private record Presets(List<Map<String, String>> rows, Map<String, Double> hp, Map<String, Double> damage) {
    }

    private final Lazy<Presets> presets;
    private final Lazy<Map<String, Double>> rankMods;
    private final Lazy<DttbTable> monsters;
    private final SkillData skills;
    private final Map<Long, List<MonsterRecords.Record>> recordCache = new java.util.concurrent.ConcurrentHashMap<>();

    public CombatData(DataRoot root, SkillData skills) {
        this.skills = skills;
        this.presets = Lazy.of(() -> loadPresets(root));
        this.rankMods = Lazy.of(() -> loadRankMods(root));
        this.monsters = Lazy.of(() -> root.kTable("MonsterTable"));
    }

    private static Presets loadPresets(DataRoot root) {
        XmlFile db = root.kGameDb("CombatStatPresetDb");
        List<Map<String, String>> rows = new ArrayList<>();
        Element def = db.first("DefaultPreset");
        if (def != null) {
            for (Element c : XmlFile.all(def, "CombatStat")) {
                rows.add(XmlFile.attributes(c));
            }
        }
        Map<String, Double> hp = new HashMap<>();
        Map<String, Double> dmg = new HashMap<>();
        for (Element p : db.all("Preset")) {
            String n = p.getAttribute("name");
            if (p.hasAttribute("hpMultiplier")) {
                hp.put(n, XmlFile.number(p.getAttribute("hpMultiplier")));
            }
            if (p.hasAttribute("damageMultiplier")) {
                dmg.put(n, XmlFile.number(p.getAttribute("damageMultiplier")));
            }
        }
        return new Presets(rows, hp, dmg);
    }

    private static Map<String, Double> loadRankMods(DataRoot root) {
        Map<String, Double> out = new HashMap<>();
        XmlFile.attributes(root.kGameDb("GameConstDb").root()).forEach((k, v) -> {
            int i = k.indexOf("ModRate_");
            if (i > 0) {
                out.put(k.substring(0, i).toLowerCase() + ":" + k.substring(i + 8).toLowerCase(), XmlFile.number(v));
            }
        });
        return out;
    }

    /**
     * the fixed rank of a monster kind: MonsterTable b5 4 = MiniBoss / 5 = Boss (field bosses such as 미호 3070007).
     * Every captured appear of a b5 monster carries b5 as its rank byte (T1 2/2, T3 10/10); other monsters roll their rank
     * from the spawn point. Null = not fixed.
     */
    public Integer fixedRank(long monster) {
        JsonNode r = monsters.get().row(monster);
        JsonNode b5 = r == null ? null : r.get("b5");
        return b5 != null && (b5.asInt() == 4 || b5.asInt() == 5) ? b5.asInt() : null;
    }

    /** GameConstDb {@code <kind>ModRate_<Rank>} (kind hp / damage / xp / money); 1.0 for normal ranks. */
    public double rankMod(String kind, int rank) {
        String r = RANKS.get(rank);
        return r == null ? 1.0 : rankMods.get().getOrDefault(kind + ":" + r, 1.0);
    }

    public static boolean isSpecialRank(int rank) {
        return RANKS.containsKey(rank);
    }

    /** constant of GameConstDb by its full attribute name (e.g. moneyModRate_Breakable), or the default. */
    public double gameConst(String kind, String suffix, double dflt) {
        return rankMods.get().getOrDefault(kind.toLowerCase() + ":" + suffix.toLowerCase(), dflt);
    }

    /** the DefaultPreset row of a level, clamped to 1..rows. */
    public Map<String, String> presetRow(int level) {
        List<Map<String, String>> rows = presets.get().rows();
        return rows.get(Math.max(1, Math.min(level <= 0 ? 1 : level, rows.size())) - 1);
    }

    private static final Set<String> HIT_FIELDS = Set.of("maxHp", "maxMp", "physMeleeDamage", "physRangeDamage",
            "mainWeaponDps", "mainWeaponVar", "mainWeaponSlowness", "subWeaponDps", "physHit", "physCrit", "physDodge", "physBlockChance",
            "physDefense", "physHitChanceBonus", "physCritChanceBonus", "physDodgeChanceBonus", "physResileChanceBonus",
            "physMeleeAbsorbBonus", "physRangeAbsorbBonus", "physCritDamageBonus", "physBlockAbsorbBonus");

    /**
     * a monster as the attacker of the client hit function (Python world_state.monster_hit_client): the DefaultPreset
     * row of its level with physMelee / physRangeDamage x {@code damageMultiplier} (preset x rank, rounded half even).
     */
    public ClientHitFunction.Stats attackerStats(int level, double damageMultiplier) {
        Map<String, Double> v = new HashMap<>();
        presetRow(level).forEach((k, s) -> {
            if (HIT_FIELDS.contains(k)) {
                try {
                    v.put(k, Double.parseDouble(s));
                } catch (NumberFormatException e) {
                    // not a number in the row: left out like the reference's missing keys
                }
            }
        });
        for (String k : List.of("physMeleeDamage", "physRangeDamage")) {
            v.put(k, (double) Numbers.pyRound(Math.floor(v.getOrDefault(k, 0.0)) * damageMultiplier));
        }
        return ClientHitFunction.Stats.of(v);
    }

    public int presetRows() {
        return presets.get().rows().size();
    }

    private static double num(Map<String, String> row, String key, double dflt) {
        String v = row.get(key);
        try {
            return v == null || v.isEmpty() ? dflt : Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    /** the monster's MonsterTable preset name (b7, or its first element). */
    public String presetOf(long monster) {
        JsonNode r = monsters.get().row(monster);
        JsonNode b7 = r == null ? null : r.get("b7");
        if (b7 == null || b7.isNull()) {
            return null;
        }
        return b7.isArray() ? (b7.size() > 0 ? b7.get(0).asText() : null) : b7.asText();
    }

    public JsonNode monsterRow(long monster) {
        return monsters.get().row(monster);
    }

    /** MonsterTable b14 isPonderous (field name CONFIRMED): a heavy monster nothing pushes or pulls (T3 #267). */
    public boolean ponderous(long monster) {
        JsonNode r = monsterRow(monster);
        return r != null && dev.everplanet.server.data.Json.truthy(r.get("b14"));
    }

    /** MonsterTable b19 isNoStunImmobilize (field name CONFIRMED): stun / immobilize debuffs do not hold it (T3 #261). */
    public boolean noStunImmobilize(long monster) {
        JsonNode r = monsterRow(monster);
        return r != null && dev.everplanet.server.data.Json.truthy(r.get("b19"));
    }

    /** max HP = DefaultPreset[level].maxHp x preset hpMultiplier x hpModRate_rank (CONFIRMED 664/667 captured appears). */
    public Integer monsterMaxHp(long monster, int level, int rank) {
        List<Map<String, String>> rows = presets.get().rows();
        if (level < 1 || level > rows.size()) {
            return null;
        }
        double hp = num(rows.get(level - 1), "maxHp", 0);
        double mult = presets.get().hp().getOrDefault(presetOf(monster), 1.0);
        return (int) Numbers.pyRound(hp * mult * rankMod("hp", rank));
    }

    /** level range of a spawn candidate: its minLevel..maxLevel attributes, else MonsterTable b27 (or 1). */
    public int[] levelRange(long monster, Map<String, String> candidateAttrs) {
        JsonNode r = monsters.get().row(monster);
        long base = r == null ? 1 : Json.intOr(r.get("b27"), 1);
        if (base == 0) {
            base = 1;
        }
        int lo = candidateAttrs.containsKey("minLevel") ? Integer.parseInt(candidateAttrs.get("minLevel")) : (int) base;
        String hiText = candidateAttrs.getOrDefault("maxLevel", candidateAttrs.get("minLevel"));
        int hi = hiText != null ? Integer.parseInt(hiText) : (int) base;
        return new int[] {lo, hi};
    }

    /** the b31 records of a monster (MonsterRecords), empty without them. */
    public List<MonsterRecords.Record> records(long monster) {
        return recordCache.computeIfAbsent(monster, id -> {
            JsonNode r = monsters.get().row(id);
            return MonsterRecords.parse(r == null ? null : r.get("b31"));
        });
    }

    /** the default record (field monsters, no dungeon difficulty). */
    public MonsterRecords.Record record(long monster) {
        return MonsterRecords.pick(records(monster), 0);
    }

    /** the record of a dungeon difficulty (1..4; 0 = outside dungeons): the difficulty's own record, else the default. */
    public MonsterRecords.Record record(long monster, int difficulty) {
        return MonsterRecords.pick(records(monster), difficulty);
    }

    /**
     * GameConstDb {@code <kind>ModRate_DungeonDifficultyN} (hp 1 / 2 / 5 / 10, damage 1 / 1.3 / 1.5 / 3.5, xp 2 / 3 / 6 / 10,
     * money 1 / 1.125 / 2 / 3.5) - xp and money of raid dungeons {@code RaidDungeonDifficultyN} (xp 7.5 .., money 2 ..).
     * 1.0 outside dungeons (difficulty 0). T1 i1 / i2 kills: the kill XP base is 2 x the field formula (difficulty 1, 20+ kills).
     */
    public double dungeonMod(String kind, int difficulty, boolean raid) {
        if (difficulty <= 0) {
            return 1.0;
        }
        if (raid && (kind.equals("xp") || kind.equals("money"))) {
            return gameConst(kind, "RaidDungeonDifficulty" + difficulty, gameConst(kind, "DungeonDifficulty" + difficulty, 1.0));
        }
        return gameConst(kind, "DungeonDifficulty" + difficulty, 1.0);
    }

    /**
     * attack profile: attack = DefaultPreset[level].physMeleeDamage x preset damageMultiplier x damageModRate_rank;
     * skills = the b31 record's skills (MonsterRecords, u64 level << 32 | skill, cooldown ms). Null without skills.
     */
    public AttackProfile attackProfile(long monster, int level, int rank) {
        return attackProfile(monster, level, rank, 0);
    }

    /** ... in a dungeon of a difficulty: its b31 record, attack x damageModRate_DungeonDifficultyN. */
    public AttackProfile attackProfile(long monster, int level, int rank, int difficulty) {
        List<Map<String, String>> rows = presets.get().rows();
        if (level < 1 || level > rows.size()) {
            return null;
        }
        String preset = presetOf(monster);
        int melee = (int) num(rows.get(level - 1), "physMeleeDamage", 0);
        double atk = melee * presets.get().damage().getOrDefault(preset, 1.0) * rankMod("damage", rank) * dungeonMod("damage", difficulty, false);
        MonsterRecords.Record rec = record(monster, difficulty);
        List<AttackSkill> out = new ArrayList<>();
        for (MonsterRecords.Skill k : rec == null ? List.<MonsterRecords.Skill>of() : rec.skills()) {
            SkillData.MonsterSkill info = skills.monsterSkill(k.skill());
            if (info != null) {
                out.add(new AttackSkill(info.skill(), k.skill64(), k.cooldownMs(), info.hitMs(), info.mult(), 4 * info.minRange(), 4 * info.maxRange(),
                        info.knockback()));
            }
        }
        if (out.isEmpty()) {
            return null;
        }
        Map<String, String> row = rows.get(level - 1);
        Integer dps = row.containsKey("mainWeaponDps") ? (int) num(row, "mainWeaponDps", 0) : null;
        return new AttackProfile(atk, preset, out, dps, melee);
    }

    /**
     * the buffs a monster carries = the b31 record's buff list (3000001: 1051586, 1051561 = the two elements of T3
     * PcMinionAppear).
     */
    public List<Long> innateBuffs(long monster) {
        MonsterRecords.Record rec = record(monster);
        List<Long> out = new ArrayList<>();
        if (rec != null) {
            rec.buffs().forEach(b -> out.add(b.buff()));
        }
        return out;
    }

    /** run speed in packet units / s: MonsterTable b22 x 4 (3000001: 18.48 = T3 pet approach speed), or the default. */
    public double runSpeed(long monster, double dflt) {
        JsonNode r = monsters.get().row(monster);
        JsonNode b22 = r == null ? null : r.get("b22");
        double v = Json.isInt(b22) ? 4 * Numbers.f32Bits(Json.asLong(b22)) : 0;
        return v > 0 ? v : dflt;
    }

    /** {physDefense, physMeleeAbsorbBonus} of DefaultPreset[level] (L22: 0, 0.25). */
    public double[] monsterDefense(int level) {
        Map<String, String> r = presetRow(level);
        return new double[] {num(r, "physDefense", 0), num(r, "physMeleeAbsorbBonus", 0)};
    }

    /** CombatStatPresetDb hpRecoverRate / mpRecoverRate of the level-1 row (0.035 / 0.025). */
    public double recoverRate(String stat) {
        return num(presetRow(1), stat + "RecoverRate", stat.equals("hp") ? 0.035 : 0.025);
    }
}
