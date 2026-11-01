package dev.everplanet.server.item;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * 버디몬 (pets) data (WORK.md 4.99): K GameDb PetTable (60 pets) + PetDb (rules) + the egg items of the K ItemTable.
 * <pre>
 *   Pet id / name / monsterId / type (none = 기본형, reinforce 강화형, produce 생산형) / produceableIntimacy
 *       BuffList PetBuff grade -> passiveBuff / battleBuff (강화형), ProduceList PetProduceItem grade / consumeIntimacy -> items
 *   egg items   ItemClass 121 petEgg: b63 = the hatching minutes (GUESS: 120 / 60), b68 = [n, (3, Pet id, weight / 2^20) x n]
 *   egg food    ItemClass 123 petEggFood (PetDb PetEgg petFoodItemId 206130001 알 영양제): b8 = the nutrition it gives (GUESS)
 *   PetDb       maxLevel 82, reviveItemId 203056001 봄의 물약, feedXpGainRatioByItemValue 0.8, maxMyPetsSize 12,
 *               Life PetTimer1 / 2 / 3, Ability Normal / Cash PetAbilityPb, HunterGrow xpGainRatio 0.9, PlayWith RewardItems
 * </pre>
 */
public final class PetData {

    /** 특기 type numbers (K name table 0xe62b98: none, buffSupport, itemPickUp - LIKELY the enum order). */
    public static final int ABILITY_BUFF = 1;
    public static final int ABILITY_PICKUP = 2;

    /**
     * one PetTable entry; {@code buffs} grade -> {passive, battle}, {@code produce} the PetProduceItem lines in table order
     * (PqPetProduce names one by its index: K 0x6ccde9 indexes the pet's list, 0x4c B per line, +0x38 consumeIntimacy).
     */
    public record Pet(int id, String name, long monster, String type, int produceIntimacy, Map<Integer, long[]> buffs,
                      List<Produce> produce) {
    }

    public static int abilityType(String type) {
        return switch (type) {
            case "buffSupport" -> ABILITY_BUFF;
            case "itemPickUp" -> ABILITY_PICKUP;
            default -> 0;
        };
    }

    /** PetProduceItem: the intimacy it costs, the items (id, count) it gives and the materials (id, count) it takes. */
    public record Produce(int grade, int intimacy, List<long[]> items, List<long[]> materials) {
    }

    /** a PetAbilityPb line: type itemPickUp / buffSupport, its buff param (0 for itemPickUp) and its weight. */
    public record Ability(String type, long param, double pb) {
    }

    /** PetTimerN: interval ms and params 1..5 (0 when absent). */
    public record Timer(long intervalMs, double[] param) {
    }

    /** PlayWithReward: needed intimacy -> item. */
    public record PlayReward(int intimacy, long item, int count) {
    }

    public record Rules(int maxLevel, long reviveItem, double sleepPb, double feedXpRatio, int maxBag, Timer life, Timer egg,
                        Timer intimacy, double hunterXpRatio, int hunterLimit, List<Ability> normalAbilities,
                        List<Ability> cashAbilities, List<PlayReward> playRewards, long eggFood) {
    }

    /**
     * PetDb Compose (합성): PriceTable ReqStarDust / ReqMarble For Grade (key = grade) and For Level (keys 1, 5, 10 .. 85: the
     * client takes the first key >= the level, not the band the XML comments describe), XpGainTable (bigSuccessPb, bigSuccessRatio, xpGainBase, defaultXpGain, XpGain materialGrade -> ratio),
     * GradePbTable (defaultChancePb / defaultBonusPb, GradePb grade -> chancePb / bonusPb; a grade without chancePb cannot go up).
     */
    public record Compose(Map<Integer, Long> dustGrade, java.util.NavigableMap<Integer, Long> dustLevel, Map<Integer, Long> marbleGrade,
                          java.util.NavigableMap<Integer, Long> marbleLevel, double bigPb, double bigRatio, double xpBase, double defaultXp,
                          Map<Integer, Double> xpRatio, double defaultChance, double defaultBonus, Map<Integer, Double> chance,
                          Map<Integer, Double> bonus, int maxGrade) {

        /** the first key >= the level, else the last (K 0x6e9b70 lower_bound; K test 2026-11-01: L12 -> the 20 line, 900 / 13,000 at grade 3). */
        private static long band(java.util.NavigableMap<Integer, Long> m, int level) {
            Map.Entry<Integer, Long> e = m.ceilingEntry(level);
            if (e == null) {
                e = m.lastEntry();
            }
            return e == null ? 0 : e.getValue();
        }

        /** 별가루 for a pet of this grade and level (the two tables added). */
        public long starDust(int grade, int level) {
            return dustGrade.getOrDefault(grade, 0L) + band(dustLevel, level);
        }

        public long marble(int grade, int level) {
            return marbleGrade.getOrDefault(grade, 0L) + band(marbleLevel, level);
        }

        public double xpRatio(int materialGrade) {
            return xpRatio.getOrDefault(materialGrade, defaultXp);
        }

        /** the chance the base pet's grade goes up: its grade's chancePb (none = cannot) + the material grade's bonusPb. */
        public double gradeUpPb(int grade, int materialGrade) {
            if (grade >= maxGrade || (!chance.containsKey(grade) && bonus.containsKey(grade))) {
                return 0;
            }
            return chance.getOrDefault(grade, defaultChance) + bonus.getOrDefault(materialGrade, defaultBonus);
        }
    }

    private record Db(Map<Integer, Pet> pets, Rules rules, Compose compose) {
    }

    private static final Rules NONE = new Rules(82, 203056001L, 0.3, 0.8, 12, new Timer(257_000, new double[] {10, 20, 1, 3, 0}),
            new Timer(40_000, new double[] {10, 30, 1, 2, 10}), new Timer(72_000, new double[] {2, -1, 0, 0, 0}), 0.9, 82, List.of(),
            List.of(), List.of(), 206130001L);

    private final Lazy<Db> db;
    private final ItemData items;

    public PetData(DataRoot root, ItemData items) {
        this.items = items;
        this.db = Lazy.of(() -> load(root));
    }

    private static Timer timer(Element e, Timer fallback) {
        if (e == null) {
            return fallback;
        }
        double[] p = new double[5];
        for (int i = 0; i < p.length; i++) {
            String v = e.getAttribute("param" + (i + 1));
            p[i] = v.isEmpty() ? 0 : XmlFile.number(v);
        }
        String iv = e.getAttribute("interval");
        return new Timer(iv.isEmpty() ? fallback.intervalMs() : Long.parseLong(iv.trim()), p);
    }

    private static List<Ability> abilities(Element scope) {
        List<Ability> out = new ArrayList<>();
        if (scope == null) {
            return out;
        }
        Element none = XmlFile.first(scope, "none");
        for (Element a : XmlFile.all(none == null ? scope : none, "PetAbilityPb")) {
            String p = a.getAttribute("param");
            out.add(new Ability(a.getAttribute("type"), p.isEmpty() ? 0 : Long.parseLong(p.trim()), XmlFile.number(a.getAttribute("pb"))));
        }
        return out;
    }

    private static List<long[]> idCounts(Element scope, String tag, String idAttr) {
        List<long[]> out = new ArrayList<>();
        if (scope == null) {
            return out;
        }
        for (Element i : XmlFile.all(scope, tag)) {
            String c = i.getAttribute("count");
            out.add(new long[] {Long.parseLong(i.getAttribute(idAttr).trim()), c.isEmpty() ? 1 : Long.parseLong(c.trim())});
        }
        return out;
    }

    private static Db load(DataRoot root) {
        Map<Integer, Pet> pets = new HashMap<>();
        if (root.exists(DataRoot.GAMEDB_K + "PetTable.bml.xml")) {
            for (Element p : root.kGameDb("PetTable").all("Pet")) {
                Map<Integer, long[]> buffs = new HashMap<>();
                for (Element b : XmlFile.all(p, "PetBuff")) {
                    String pa = b.getAttribute("passiveBuff");
                    String ba = b.getAttribute("battleBuff");
                    buffs.put(Integer.parseInt(b.getAttribute("grade").trim()),
                            new long[] {pa.isEmpty() ? 0 : Long.parseLong(pa.trim()), ba.isEmpty() ? 0 : Long.parseLong(ba.trim())});
                }
                List<Produce> produce = new ArrayList<>();
                for (Element pi : XmlFile.all(p, "PetProduceItem")) {
                    int g = Integer.parseInt(pi.getAttribute("grade").trim());
                    String ci = pi.getAttribute("consumeIntimacy");
                    produce.add(new Produce(g, ci.isEmpty() ? 0 : Integer.parseInt(ci.trim()), idCounts(pi, "Item", "itemId"),
                            idCounts(XmlFile.first(pi, "Material"), "SimpleIdPresetCount", "id")));
                }
                String pin = p.getAttribute("produceableIntimacy");
                int id = Integer.parseInt(p.getAttribute("id").trim());
                pets.put(id, new Pet(id, p.getAttribute("name"), Long.parseLong(p.getAttribute("monsterId").trim()),
                        p.getAttribute("type").isEmpty() ? "none" : p.getAttribute("type"), pin.isEmpty() ? 0 : Integer.parseInt(pin.trim()),
                        Map.copyOf(buffs), List.copyOf(produce)));
            }
        }
        Rules rules = NONE;
        if (root.exists(DataRoot.GAMEDB_K + "PetDb.bml.xml")) {
            XmlFile x = root.kGameDb("PetDb");
            Element r = x.root();
            Element ab = x.first("Ability");
            Element hg = x.first("HunterGrow");
            Element egg = x.first("PetEgg");
            List<PlayReward> play = new ArrayList<>();
            for (Element w : x.all("PlayWithReward")) {
                Element d = XmlFile.first(w, "ItemDelta");
                if (d != null) {
                    String c = d.getAttribute("count");
                    play.add(new PlayReward(Integer.parseInt(w.getAttribute("requiredIntimacy").trim()), Long.parseLong(d.getAttribute("itemId").trim()),
                            c.isEmpty() ? 1 : Integer.parseInt(c.trim())));
                }
            }
            rules = new Rules(intAttr(r, "maxLevel", NONE.maxLevel()), longAttr(r, "reviveItemId", NONE.reviveItem()),
                    numAttr(r, "sleepPb", NONE.sleepPb()), numAttr(r, "feedXpGainRatioByItemValue", NONE.feedXpRatio()),
                    intAttr(r, "maxMyPetsSize", NONE.maxBag()), timer(x.first("PetTimer1"), NONE.life()), timer(x.first("PetTimer2"), NONE.egg()),
                    timer(x.first("PetTimer3"), NONE.intimacy()), hg == null ? NONE.hunterXpRatio() : numAttr(hg, "xpGainRatio", NONE.hunterXpRatio()),
                    hg == null ? NONE.hunterLimit() : intAttr(hg, "limitLevel", NONE.hunterLimit()),
                    List.copyOf(abilities(ab == null ? null : XmlFile.first(ab, "Normal"))), List.copyOf(abilities(ab == null ? null : XmlFile.first(ab, "Cash"))),
                    List.copyOf(play), egg == null ? NONE.eggFood() : longAttr(egg, "petFoodItemId", NONE.eggFood()));
        }
        return new Db(Map.copyOf(pets), rules, compose(root.exists(DataRoot.GAMEDB_K + "PetDb.bml.xml") ? root.kGameDb("PetDb") : null));
    }

    private static Compose compose(XmlFile x) {
        Map<Integer, Long> dg = new HashMap<>();
        java.util.TreeMap<Integer, Long> dl = new java.util.TreeMap<>();
        Map<Integer, Long> mg = new HashMap<>();
        java.util.TreeMap<Integer, Long> ml = new java.util.TreeMap<>();
        Map<Integer, Double> xr = new HashMap<>();
        Map<Integer, Double> ch = new HashMap<>();
        Map<Integer, Double> bo = new HashMap<>();
        double bigPb = 0.3, bigRatio = 2, base = 10000, defXp = 0.5, defCh = 0.1, defBo = 0;
        if (x != null) {
            values(x.first("ReqStarDustForGrade"), dg);
            values(x.first("ReqStarDustForLevel"), dl);
            values(x.first("ReqMarbleForGrade"), mg);
            values(x.first("ReqMarbleForLevel"), ml);
            Element t = x.first("XpGainTable");
            if (t != null) {
                bigPb = numAttr(t, "bigSuccessPb", bigPb);
                bigRatio = numAttr(t, "bigSuccessRatio", bigRatio);
                base = numAttr(t, "xpGainBase", base);
                defXp = numAttr(t, "defaultXpGain", defXp);
                for (Element g : XmlFile.all(t, "XpGain")) {
                    xr.put(intAttr(g, "materialGrade", 0), numAttr(g, "ratio", defXp));
                }
            }
            Element gp = x.first("GradePbTable");
            if (gp != null) {
                defCh = numAttr(gp, "defaultChancePb", defCh);
                defBo = numAttr(gp, "defaultBonusPb", defBo);
                for (Element g : XmlFile.all(gp, "GradePb")) {
                    int k = intAttr(g, "grade", 0);
                    if (!g.getAttribute("chancePb").isEmpty()) {
                        ch.put(k, numAttr(g, "chancePb", defCh));
                    }
                    bo.put(k, numAttr(g, "bonusPb", defBo));
                }
            }
        }
        int maxGrade = dg.keySet().stream().mapToInt(Integer::intValue).max().orElse(9);
        return new Compose(Map.copyOf(dg), java.util.Collections.unmodifiableNavigableMap(dl), Map.copyOf(mg),
                java.util.Collections.unmodifiableNavigableMap(ml), bigPb, bigRatio, base, defXp, Map.copyOf(xr), defCh, defBo, Map.copyOf(ch),
                Map.copyOf(bo), maxGrade);
    }

    private static void values(Element scope, Map<Integer, Long> out) {
        if (scope != null) {
            for (Element v : XmlFile.all(scope, "Value")) {
                out.put(Integer.parseInt(v.getAttribute("k").trim()), (long) XmlFile.number(v.getAttribute("v")));
            }
        }
    }

    private static int intAttr(Element e, String a, int fallback) {
        String v = e.getAttribute(a);
        return v.isEmpty() ? fallback : Integer.parseInt(v.trim());
    }

    private static long longAttr(Element e, String a, long fallback) {
        String v = e.getAttribute(a);
        return v.isEmpty() ? fallback : Long.parseLong(v.trim());
    }

    private static double numAttr(Element e, String a, double fallback) {
        String v = e.getAttribute(a);
        return v.isEmpty() ? fallback : XmlFile.number(v);
    }

    public Pet pet(int id) {
        return db.get().pets().get(id);
    }

    public Rules rules() {
        return db.get().rules();
    }

    public Compose compose() {
        return db.get().compose();
    }

    /** the pets an egg item hatches into: {Pet id, weight} (ItemTable b68), empty for other items. */
    public List<long[]> eggPets(long item) {
        JsonNode r = items.kRow(item);
        List<long[]> out = new ArrayList<>();
        if (r == null || !Json.isInt(r.get("b45")) || Json.asLong(r.get("b45")) != 121 || r.get("b68") == null || !r.get("b68").isArray()) {
            return out;
        }
        JsonNode a = r.get("b68");
        int n = (int) Json.asLong(a.get(0));
        for (int i = 0; i < n && 3 + 3 * i < a.size(); i++) {
            out.add(new long[] {Json.asLong(a.get(2 + 3 * i)), Json.asLong(a.get(3 + 3 * i))});
        }
        return out;
    }

    public boolean isEgg(long item) {
        Integer c = items.itemClass(item);
        return c != null && c == 121;
    }

    /** hatching minutes of an egg (b63; 60 when absent - GUESS). */
    public int eggMinutes(long item) {
        Integer m = items.iParam(item);
        return m == null || m <= 0 ? 60 : m;
    }

    /** the nutrition an egg food gives (ItemClass 123, b8; 20 when absent), or null for other items. */
    public Integer eggFoodNutrition(long item) {
        Integer c = items.itemClass(item);
        if (c == null || c != 123) {
            return null;
        }
        JsonNode r = items.kRow(item);
        return r != null && Json.isInt(r.get("b8")) ? (int) Json.asLong(r.get("b8")) : 20;
    }

    /** a weighted pick of {@link #eggPets}; null when the egg names none that PetTable knows. */
    public Pet hatch(long egg, RandomGenerator rng) {
        List<long[]> c = eggPets(egg).stream().filter(e -> pet((int) e[0]) != null).toList();
        long total = c.stream().mapToLong(e -> e[1]).sum();
        if (c.isEmpty()) {
            return null;
        }
        long roll = total <= 0 ? 0 : (long) (rng.nextDouble() * total);
        for (long[] e : c) {
            roll -= e[1];
            if (roll < 0) {
                return pet((int) e[0]);
            }
        }
        return pet((int) c.get(c.size() - 1)[0]);
    }

    /** a random 특기 of the ability list (cash pets use the Cash list), or null (no ability: the weights leave a rest). */
    public Ability rollAbility(boolean cash, RandomGenerator rng) {
        List<Ability> list = cash ? rules().cashAbilities() : rules().normalAbilities();
        double total = list.stream().mapToDouble(Ability::pb).sum();
        double roll = rng.nextDouble() * Math.max(1.0, total);
        for (Ability a : list) {
            roll -= a.pb();
            if (roll < 0) {
                return a;
            }
        }
        return null;
    }
}
