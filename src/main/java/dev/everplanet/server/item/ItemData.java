package dev.everplanet.server.item;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataException;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Item game data used by the server (Python reference: inventory.py data functions).
 *
 * <ul>
 *   <li>max stack / shop price unit: Item Catalog (analysis/catalog/item-catalog.json)</li>
 *   <li>item class b45, cash flag b23, equip rules b19 / b38-b41, max durability b52, item level b44, grade b46:
 *       T1 ItemTable (struct offsets checked against the client)</li>
 *   <li>use data (skill b28, cast ms b30, script b32): Korean ItemTable first, T1 for items K lacks</li>
 *   <li>vehicles: T1 VehicleTable b5; ride buffs: skill catalog SrBuff ids</li>
 * </ul>
 */
public final class ItemData {

    /** ItemTable b40 job list etc. of one item (T1 struct offsets: tools/item_struct_offsets.py). */
    public record EquipInfo(Integer itemClass, boolean overlay, int minLevel, int maxLevel, byte[] jobs, int gender) {
    }

    /** consumable use data: skill id (b28), cast ms (b30), script actions (b32). */
    public record UseData(Long skill, Long castMs, List<JsonNode> actions) {
    }

    private record CatalogInfo(int maxStack, int priceUnit) {
    }

    private final DataRoot root;
    private final Lazy<Map<Long, CatalogInfo>> catalog;
    private final Lazy<DttbTable> t1Items;
    private final Lazy<DttbTable> kItems;
    private final Lazy<DttbTable> kVehicles;
    private final Lazy<Map<Long, UseData>> use;
    private final Lazy<Map<Long, Long>> vehicles;
    private final Lazy<Map<Long, List<Long>>> skillBuffs;
    private final Lazy<DttbTable> presets;
    private final Lazy<ValueCalc> calc;
    private final Lazy<Map<String, Double>> durabilityConst;

    public ItemData(DataRoot root) {
        this.root = root;
        this.catalog = Lazy.of(this::loadCatalog);
        this.t1Items = Lazy.of(() -> root.t1Table("ItemTable"));
        this.kItems = Lazy.of(() -> root.kTable("ItemTable"));
        this.kVehicles = Lazy.of(() -> root.kTable("VehicleTable"));
        this.use = Lazy.of(this::loadUse);
        this.vehicles = Lazy.of(this::loadVehicles);
        this.skillBuffs = Lazy.of(this::loadSkillBuffs);
        this.presets = Lazy.of(() -> root.t1Table("ItemStatPresetTable"));
        this.calc = Lazy.of(this::loadCalc);
        this.durabilityConst = Lazy.of(this::loadDurabilityConst);
    }

    // ---- catalog ------------------------------------------------------------------------------------------------

    /**
     * The catalog is 55 MB; it is streamed item by item (Jackson streaming API) and only two numbers per item are
     * kept, instead of building the whole tree in memory.
     */
    private Map<Long, CatalogInfo> loadCatalog() {
        Path f = root.resolve(DataRoot.CATALOG + "item-catalog.json");
        Map<Long, CatalogInfo> out = new HashMap<>();
        if (!Files.isRegularFile(f)) {
            return out;
        }
        try (InputStream in = Files.newInputStream(f); JsonParser p = Json.MAPPER.getFactory().createParser(in)) {
            while (p.nextToken() != null) {
                if (p.currentToken() == JsonToken.FIELD_NAME && "items".equals(p.currentName())) {
                    p.nextToken();                                    // START_ARRAY
                    while (p.nextToken() == JsonToken.START_OBJECT) {
                        JsonNode r = Json.MAPPER.readTree(p);
                        JsonNode props = r.path("properties");
                        long st = props.path("max_stack").path("raw_value").asLong(0);
                        long pr = props.path("shop_price_unit").path("raw_value").asLong(0);
                        out.put(r.path("item_id").asLong(), new CatalogInfo((int) Math.max(1, st == 0 ? 1 : st), (int) pr));
                    }
                    break;
                }
            }
        } catch (IOException e) {
            throw new DataException("cannot read " + f + ": " + e.getMessage(), e);
        }
        return out;
    }

    /** b18 isReusable (field name CONFIRMED by the client XML loader): using it does not consume it (T1 231005600). */
    public boolean reusable(long item) {
        Long v = itemField(item, "b18");
        return v != null && v != 0;
    }

    /** an item of the catalog (made from the T1 table) or of the K table. */
    public boolean known(long item) {
        return catalog.get().containsKey(item) || kItems.get().row(item) != null;
    }

    public int maxStack(long item) {
        CatalogInfo c = catalog.get().get(item);
        return c == null ? 1 : c.maxStack();
    }

    public int priceUnit(long item) {
        CatalogInfo c = catalog.get().get(item);
        return c == null ? 0 : c.priceUnit();
    }

    // ---- T1 ItemTable fields (K for the K-only items) ----------------------------------------------------------------------------------------

    /**
     * the T1 row of an item, else its K row: 335 K items (146 of them equipment) are not in the T1 table. The columns are the
     * same - the 22,943 items of both tables agree in every field read here except b23 of 3 items (WORK.md 4.118).
     */
    private JsonNode itemRow(long item) {
        JsonNode r = t1Items.get().row(item);
        return r != null ? r : kItems.get().row(item);
    }

    private Long itemField(long item, String field) {
        JsonNode r = itemRow(item);
        JsonNode v = r == null ? null : r.get(field);
        return v != null && Json.isInt(v) ? Json.asLong(v) : null;
    }

    /**
     * a quest-tab item the server takes back when its quest ends: b15 isShownAsQuestItem = 1 and b16
     * isWithdrawableQuestItem not 0 (4 items carry 0) - field names CONFIRMED by the client XML loader, rule T3 #302.
     */
    public boolean questWithdrawable(long item) {
        Long shown = itemField(item, "b15");
        Long wd = itemField(item, "b16");
        return shown != null && shown == 1 && (wd == null || wd != 0);
    }

    /**
     * days of an item lock device (아이템 잠금 장치 253200001..4: K ItemTable b45 ItemClass 113, b63 = 100 / 30 / 7 / 3), or
     * null when the item is not one. K table: the devices are not in the T1 table.
     */
    public Integer lockDays(long item) {
        JsonNode r = kItems.get().row(item);
        if (r == null || !Json.isInt(r.get("b45")) || Json.asLong(r.get("b45")) != LOCK_DEVICE_CLASS || !Json.isInt(r.get("b63"))) {
            return null;
        }
        return (int) Json.asLong(r.get("b63"));
    }

    public static final int LOCK_DEVICE_CLASS = 113;

    /** bindType (K ItemTable b9; XML name CONFIRMED): 2 = bound when acquired, 3 = bound when used / worn; 0 = none. */
    public int bindType(long item) {
        JsonNode r = kItems.get().row(item);
        return r == null || !Json.isInt(r.get("b9")) ? 0 : (int) Json.asLong(r.get("b9"));
    }

    /**
     * K 0x4a7850 'sellable to a shop' (the unbind rule 544): not a cash item (b23), not 231000000..231999999, not
     * isInalienable (b17) and defaultPrice (b53, row +0x100) above 0 - K table fields.
     */
    public boolean sellable(long item) {
        JsonNode r = kItems.get().row(item);
        if (r == null || Json.truthy(r.get("b23")) || Json.truthy(r.get("b17")) || item >= 231000000L && item <= 231999999L) {
            return false;
        }
        return Json.isInt(r.get("b53")) && Json.asLong(r.get("b53")) > 0;
    }

    public static final int BIND_ON_ACQUIRE = 2;
    public static final int BIND_ON_USE = 3;

    /** b45 ItemClass of the K table only, or null (no K table / no row). */
    public Integer kItemClass(long item) {
        JsonNode r = kItems.get().row(item);
        return r != null && Json.isInt(r.get("b45")) ? (int) Json.asLong(r.get("b45")) : null;
    }

    /** b45 ItemClass (T1 table, else the K table - the K-only items like the 버디몬 eggs), or null. */
    public Integer itemClass(long item) {
        Long v = itemField(item, "b45");
        return v == null ? kItemClass(item) : Integer.valueOf(v.intValue());
    }

    /** isCashItem from the K table (b23; the T1 table lacks the K-only cash items), else the T1 table. */
    public boolean cash(long item) {
        JsonNode r = kItems.get().row(item);
        if (r != null) {
            return Json.truthy(r.get("b23"));
        }
        return isCash(item);
    }

    /** b23 isCashItem. */
    public boolean isCash(long item) {
        Long v = itemField(item, "b23");
        return v != null && v != 0;
    }

    /** b52 max durability (0 = none). Captured: 201526001 = 30, 201047003 = 40. */
    public int maxDurability(long item) {
        Long v = itemField(item, "b52");
        return v == null ? 0 : v.intValue();
    }

    /** b44 item level, b46 grade (1 = common default). */
    public int itemLevel(long item) {
        Long v = itemField(item, "b44");
        return v == null ? 0 : v.intValue();
    }

    public int grade(long item) {
        Long v = itemField(item, "b46");
        return v == null || v == 0 ? 1 : v.intValue();
    }

    public EquipInfo equipInfo(long item) {
        JsonNode r = itemRow(item);
        if (r == null) {
            return null;
        }
        byte[] jl = jobList(r.get("b40"));
        Integer cls = Json.isInt(r.get("b45")) ? (int) Json.asLong(r.get("b45")) : null;
        return new EquipInfo(cls, Json.truthy(r.get("b19")), (int) Json.intOr(r.get("b38"), 0),
                (int) Json.intOr(r.get("b39"), 0), jl, (int) Json.intOr(r.get("b41"), 0));
    }

    /**
     * b40 [n, job bytes]: the table JSON keeps 1 / 2 / 4 / 8 byte lists as a little-endian integer (T1 810 items), longer
     * ones as hex. LE CONFIRMED by the class job table: 5642 = 0a 16 (fighter 10, 22), 437849613 = 0d 0e 19 1a (archer).
     * Before 2026-10-14 the integer form was read as "no job list" (as in the Python reference).
     */
    static byte[] jobList(JsonNode jobs) {
        if (jobs == null || !jobs.isArray() || jobs.size() < 2) {
            return null;
        }
        JsonNode v = jobs.get(1);
        if (v.isTextual()) {
            return HexFormat.of().parseHex(v.asText());
        }
        if (!v.isIntegralNumber()) {
            return null;
        }
        int n = jobs.get(0).asInt();
        byte[] be = v.bigIntegerValue().toByteArray();          // big-endian, maybe with a leading sign byte
        byte[] out = new byte[n];
        for (int k = 0; k < n && k < be.length; k++) {
            out[k] = be[be.length - 1 - k];
        }
        return out;
    }

    // ---- use scripts --------------------------------------------------------------------------------------------------

    private Map<Long, UseData> loadUse() {
        Map<Long, UseData> out = new HashMap<>();
        // K first (the target client), T1 only for items K lacks / without use data
        for (DttbTable t : List.of(root.kTable("ItemTable"), t1Items.get())) {
            for (JsonNode r : t.rows()) {
                long id = Json.asLong(r.get("id"));
                if (out.containsKey(id)) {
                    continue;
                }
                List<JsonNode> acts = new ArrayList<>();
                for (JsonNode x : Json.list(r.get("b32"))) {
                    if (x.isObject()) {
                        acts.add(x);
                    }
                }
                if (!acts.isEmpty() || Json.truthy(r.get("b28"))) {
                    Long skill = Json.isInt(r.get("b28")) ? Json.asLong(r.get("b28")) : null;
                    Long cast = Json.isInt(r.get("b30")) ? Json.asLong(r.get("b30")) : null;
                    out.put(id, new UseData(skill, cast, List.copyOf(acts)));
                }
            }
        }
        return out;
    }

    public UseData use(long item) {
        return use.get().get(item);
    }

    // ---- vehicles ---------------------------------------------------------------------------------------------------

    private Map<Long, Long> loadVehicles() {
        Map<Long, Long> out = new LinkedHashMap<>();       // table order: the first owned match rides
        for (JsonNode r : root.t1Table("VehicleTable").rows()) {
            JsonNode b5 = r.get("b5");
            if (Json.size(b5) > 0 && Json.isInt(b5.get(0))) {
                out.put(Json.asLong(r.get("id")), Json.asLong(b5.get(0)));
            }
        }
        return out;
    }

    /** vehicle id -> ride skill (u64: level << 32 | SkillTable id). */
    public Map<Long, Long> vehicles() {
        return vehicles.get();
    }

    /**
     * the days a vehicle capsule gives (K ItemTable b63 iParam of ItemClass 93: 30 x57, 60 x7, 15 x3, 90 / 7 / 5 x1;
     * -1 x41 = no end), null = no end. 40 capsules carry none (their text still says '유효 기간 연장 가능': UNKNOWN period,
     * kept without an end here).
     */
    public Integer vehicleDays(long capsule) {
        JsonNode r = kItems.get().row(capsule);
        if (r == null || !Json.isInt(r.get("b63"))) {
            return null;
        }
        long d = Json.asLong(r.get("b63"));
        return d > 0 ? (int) d : null;
    }

    /**
     * VehicleTable isExtendable (K b4, XML name list: name, desc, .., isExtendable; 0 on 초보 노란 토토 인력거 - the K
     * window says '이 탈 것은 기간 연장을 할 수 없습니다', K check 2026-10-22): absent = extendable.
     */
    public boolean vehicleExtendable(long vehicle) {
        JsonNode r = kVehicles.get().row(vehicle);
        return r == null || !Json.isInt(r.get("b4")) || Json.asLong(r.get("b4")) != 0;
    }

    /** the days an overlay extender (ItemClass 116 기간 연장권: b63 7 / 30 / 60 / 90) adds, or null. */
    public Integer overlayExtenderDays(long item) {
        JsonNode r = kItems.get().row(item);
        if (r == null || !Json.isInt(r.get("b45")) || Json.asLong(r.get("b45")) != 116 || !Json.isInt(r.get("b63"))) {
            return null;
        }
        return (int) Json.asLong(r.get("b63"));
    }

    /**
     * K 0x4a8a60: an item an extender may extend - isOverlayEquip (b19) or ItemClass 46 / 49 / 53, and not
     * isNotExtenderble (b25). (The date checks are the caller's.)
     */
    public boolean overlayExtendable(long item) {
        JsonNode r = kItems.get().row(item);
        if (r == null || Json.truthy(r.get("b25"))) {
            return false;
        }
        long c = Json.isInt(r.get("b45")) ? Json.asLong(r.get("b45")) : 0;
        return Json.truthy(r.get("b19")) || c == 46 || c == 49 || c == 53;
    }

    /** ItemTable b24: an overlay (or accessory) item with a magic stone socket (1,169 K rows, 1,065 of them b19 overlay). */
    public boolean takesMagicStone(long item) {
        JsonNode r = kItems.get().row(item);
        return r != null && Json.truthy(r.get("b24"));
    }

    /** the K ItemTable row of an item (DTTB json fields b0..), or null. */
    public JsonNode kRow(long item) {
        return kItems.get().row(item);
    }

    /** ItemTable b63 iParam (K table), or null. */
    public Integer iParam(long item) {
        JsonNode r = kItems.get().row(item);
        return r == null || !Json.isInt(r.get("b63")) ? null : (int) Json.asLong(r.get("b63"));
    }

    /** the MonsterCardTable id of a card item (ItemClass 115, b63), or null. */
    public Integer monsterCardId(long item) {
        JsonNode r = kItems.get().row(item);
        if (r == null || !Json.isInt(r.get("b45")) || Json.asLong(r.get("b45")) != 115 || !Json.isInt(r.get("b63"))) {
            return null;
        }
        return (int) Json.asLong(r.get("b63"));
    }

    /** the days a vehicle feed (ItemClass 94 탈 것 먹이: b63 10 / 30 / 90) adds, or null for other items. */
    public Integer feedDays(long item) {
        JsonNode r = kItems.get().row(item);
        if (r == null || !Json.isInt(r.get("b45")) || Json.asLong(r.get("b45")) != 94 || !Json.isInt(r.get("b63"))) {
            return null;
        }
        return (int) Json.asLong(r.get("b63"));
    }

    /**
     * capsule item (ItemClass 93) -> vehicle id = item % 10000 + (24010000 cash / 24000000), client 0xa454e0
     * (CONFIRMED: 203080710 -> 24000710 = T1-4 PdVehicleAcquired).
     */
    public Long vehicleForCapsule(long item) {
        Integer cls = itemClass(item);
        if (cls == null || cls != 93) {
            return null;
        }
        return item % 10000 + (isCash(item) ? 24010000L : 24000000L);
    }

    private Map<Long, List<Long>> loadSkillBuffs() {
        Map<Long, List<Long>> out = new HashMap<>();
        Path f = root.resolve(DataRoot.CATALOG + "skill-catalog.json");
        if (!Files.isRegularFile(f)) {
            return out;
        }
        for (JsonNode r : Json.read(f).path("skills")) {
            List<Long> ids = new ArrayList<>();
            for (JsonNode x : Json.list(r.path("B_buffs").get("srbuff_ids"))) {
                ids.add(x.asLong());
            }
            if (!ids.isEmpty()) {
                out.put(r.path("skill_id").asLong(), List.copyOf(ids));
            }
        }
        return out;
    }

    /** SrBuff ids of a skill (ride skill -> ride buff). */
    public List<Long> skillBuffs(long skill) {
        return skillBuffs.get().getOrDefault(skill, List.of());
    }

    /** ItemStatPresetTable b3 = the grade used for preset records, or null. */
    public Integer presetGrade(long preset) {
        JsonNode v = presets.get().field(preset, "b3");
        return Json.isInt(v) ? (int) Json.asLong(v) : null;
    }

    // ---- value / repair constants -----------------------------------------------------------------------------------

    /** inputs of the client item value 0x9928b0 / repair cost 0x9933a0 (T1 ItemStatCalcDb + LevelDb ev). */
    record ValueCalc(double init, double evMul, Map<Integer, Integer> ev, int maxLevel, Map<Integer, Double> slot,
                     Map<Integer, Double> weapon, Map<Integer, Double> acc, Map<Integer, Double> repair) {
    }

    private ValueCalc loadCalc() {
        XmlFile db = root.t1GameDb("ItemStatCalcDb");
        Element a = db.first("ItemStatCalcDb");
        Element v = db.first("ItemValueModRate");
        Map<Integer, Integer> ev = new HashMap<>();
        for (Element x : root.t1GameDb("LevelDb").all("xp")) {
            String e = XmlFile.attr(x, "ev");
            if (e != null) {
                ev.put(Integer.parseInt(x.getAttribute("level")), Integer.parseInt(e));
            }
        }
        Map<Integer, Double> slot = new HashMap<>();
        String[][] slots = {{"7", "Cap"}, {"8", "Glove"}, {"9", "Upper"}, {"10", "Lower"}, {"11", "Back"}, {"12", "Foot"},
                {"17", "SubHand"}};
        for (String[] s : slots) {
            slot.put(Integer.parseInt(s[0]), XmlFile.number(v.getAttribute("itemValueModRateEquipSlot_" + s[1])));
        }
        Map<Integer, Double> weapon = new HashMap<>();
        String[] wn = {"Onehand", "Twohand", "Subhand", "Throw", "Longbow"};
        for (int i = 0; i < wn.length; i++) {
            weapon.put(i + 1, XmlFile.number(v.getAttribute("itemValueModRate_" + wn[i])));
        }
        Map<Integer, Double> acc = new HashMap<>();
        String[] an = {"Ring", "Necklace", "Ear"};
        for (int i = 0; i < an.length; i++) {
            acc.put(i + 1, XmlFile.number(v.getAttribute("itemValueModRate_" + an[i])));
        }
        Map<Integer, Double> repair = new HashMap<>();
        String[] gn = {"Common", "Uncommon", "Rare", "Epic", "Artifact", "Relic"};
        for (int i = 0; i < gn.length; i++) {
            repair.put(i + 1, XmlFile.number(a.getAttribute("repairCostModRate_" + gn[i])));
        }
        int max = ev.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        return new ValueCalc(XmlFile.number(a.getAttribute("shopPriceInit")), XmlFile.number(a.getAttribute("shopPriceEvMultiply")),
                ev, max, slot, weapon, acc, repair);
    }

    ValueCalc calc() {
        return calc.get();
    }

    private Map<String, Double> loadDurabilityConst() {
        Map<String, Double> out = new HashMap<>();
        XmlFile.attributes(root.t1GameDb("GameConstDb").root()).forEach((k, v) -> {
            if (k.startsWith("durabilityLoss")) {
                out.put(k, XmlFile.number(v));
            }
        });
        return out;
    }

    /** GameConstDb durabilityLoss* (ChanceAtk 0.005, ChanceDef 0.01, DeathPenalty 20, ...); 0 when absent. */
    public double durabilityConst(String key) {
        return durabilityConst.get().getOrDefault(key, 0.0);
    }

    /** stat codes of {@link #baseStat} (K stat name table 0xe62518, index + 1). */
    public static final int STAT_MAIN_WEAPON_DPS = 8;
    public static final int STAT_SUB_WEAPON_DPS = 11;

    /** one base stat of an item: ItemTable b49 [n][(stat code, 0, f32) ...], null when the item does not have it. */
    public Double baseStat(long item, int code) {
        JsonNode r = kRow(item);
        JsonNode b = r == null ? null : r.get("b49");
        if (b == null || Json.size(b) < 1) {
            return null;
        }
        for (int i = 1; i + 2 < Json.size(b); i += 3) {
            if (Json.intOr(b.get(i), 0) == code) {
                return (double) Float.intBitsToFloat((int) Json.asLong(b.get(i + 2)));
            }
        }
        return null;
    }
}
