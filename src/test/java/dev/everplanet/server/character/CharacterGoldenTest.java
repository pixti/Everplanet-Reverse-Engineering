package dev.everplanet.server.character;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.game.GameData;
import dev.everplanet.server.item.Equipment;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.item.RepairCost;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Character / item / progression rules compared with the Python reference for the same inputs
 * (golden/python-character.json, made by EverPlanet tools/java_golden_export.py from the reference's own functions).
 */
class CharacterGoldenTest {

    private static JsonNode golden;
    private static GameData data48;
    private static GameData data24;
    private static Path saves;

    @BeforeAll
    static void load() {
        golden = ReferenceData.goldenFile("python-character.json");
        saves = ReferenceData.require("tools/local_server/saves/character-899.json").getParent();
        DataRoot root = new DataRoot(ReferenceData.root());
        data48 = new GameData(root, 48);
        data24 = new GameData(root, 24);
    }

    private static CharacterSave readSave(long id) throws Exception {
        return CharacterStore.MAPPER.readValue(saves.resolve("character-" + id + ".json").toFile(), CharacterSave.class);
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    @Test
    void prChaSelectFromTheSavesMatchesPython() throws Exception {
        // the Python bytes = the template tail as captured (without the Korean hidden-achievement clean-up, WORK.md 4.78)
        ChaSelectSerializer plain = new ChaSelectSerializer(new DataRoot(ReferenceData.root()), 48);
        for (long id : List.of(899L, 900L, 901L)) {
            assertEquals(golden.path("prChaSelect_bag48").path(Long.toString(id)).asText(), hex(plain.serialize(readSave(id))),
                    "PrChaSelect of character " + id);
        }
    }

    /** K 2026-10-21: no achievement Korea hides and no other server's first achievers in the template tail. */
    @Test
    void prChaSelectLeavesOutKoreanHiddenAchievements() throws Exception {
        byte[] b = data48.chaSelect().serialize(readSave(899));
        java.util.Set<Long> hidden = new java.util.HashSet<>(data48.contentKr().achievements());
        int found = 0;
        for (int i = 0; i + 4 <= b.length; i++) {
            long v = (b[i] & 0xffL) | (b[i + 1] & 0xffL) << 8 | (b[i + 2] & 0xffL) << 16 | (b[i + 3] & 0xffL) << 24;
            if (hidden.contains(v)) {
                found++;
            }
        }
        assertEquals(0, found, "hidden achievement ids in PrChaSelect");
        assertEquals(golden.path("prChaSelect_bag48").path("899").asText().length() / 2 - 2 * 24 - 402, b.length,
                "2 hidden entries of the first list and the 12 first-achiever entries (402 B) gone");
    }

    @Test
    void templateCharacterWithTwentyFourSlotBags() {
        ChaSelectSerializer s = new ChaSelectSerializer(new DataRoot(ReferenceData.root()), 24);     // Python bytes: tail as captured
        assertEquals(golden.path("prChaSelect_template_bag24").asText(), hex(s.serialize(s.defaultSave())));
    }

    @Test
    void characterListMatchesPython() throws Exception {
        List<byte[]> entries = new ArrayList<>();
        int i = 0;
        for (long id : List.of(899L, 900L, 901L)) {
            entries.add(CharacterListSerializer.entry(readSave(id), i++, id == 901, data48.chaSelect().templateJob()));
        }
        assertEquals(golden.path("prChaList").asText(), hex(CharacterListSerializer.prChaList(entries)));
    }

    @Test
    void encodedIds() {
        golden.path("encodedIds").properties().forEach(e -> {
            long v = Long.parseLong(e.getKey());
            assertEquals(e.getValue().asText(), hex(CharacterIdCodec.encode(v)));
            assertEquals(v, CharacterIdCodec.decode(CharacterIdCodec.encode(v), 0));
        });
    }

    /** repeatable quests: out of the bitmap, in the raw_e list as count << 16 | quest (T3 0x00010DEB = 3563); periods end. */
    @Test
    void repeatableQuests() {
        long mon = java.time.LocalDate.of(2026, 10, 19).toEpochDay();       // a Monday
        QuestLog q = new QuestLog();
        q.accept(3563);
        q.completeRepeat(3563, QuestLog.DAILY, mon);
        q.completeRepeat(98, QuestLog.WEEKLY, mon);
        assertEquals(false, q.isCompleted(3563));
        assertEquals(java.util.List.of(98L | 1L << 16, 0x00010DEBL), q.repeatList(mon));
        q.completeRepeat(3563, QuestLog.DAILY, mon);
        assertEquals(java.util.List.of(98L | 1L << 16, 3563L | 2L << 16), q.repeatList(mon));
        assertEquals(java.util.List.of(98L | 1L << 16), q.repeatList(mon + 1));        // Tuesday: the daily one is over
        assertEquals(java.util.List.of(98L | 1L << 16), q.repeatList(mon + 2));        // Wednesday
        assertEquals(java.util.List.of(), q.repeatList(mon + 3));                      // Thursday: weekly reset
        CharacterSave save = new CharacterSave();
        save.repeatQuests.put("3563", java.util.List.of(1, (int) java.time.LocalDate.now().toEpochDay(), QuestLog.DAILY));
        byte[] rawE = new byte[18];
        rawE[8] = (byte) 0xff;
        assertEquals("01000000eb0d0100" + "00000000ff000000000000", hex(ChaSelectSerializer.repeatList(rawE, save)).substring(0, 16) + hex(ChaSelectSerializer.repeatList(rawE, save)).substring(16, 38));
    }

    /** PrChaSelect raw_tail client settings: key map blob at 45, flags byte, 8 B option struct (WORK.md 4.58). */
    @Test
    void clientSettingsInTheTail() {
        byte[] tail = new byte[70];
        tail[47] = (byte) 0xf1;
        CharacterSave none = new CharacterSave();
        assertEquals(hex(tail), hex(ChaSelectSerializer.clientSettings(tail, none)));
        CharacterSave set = new CharacterSave();
        set.keyActionMap = "0110004706";
        set.chaFlags = 1;
        set.chaOption = "e90100000000803f";
        byte[] out = ChaSelectSerializer.clientSettings(tail, set);
        assertEquals(hex(java.util.Arrays.copyOf(tail, 45)) + "01" + "05000000" + "0110004706" + "01" + "e90100000000803f" + hex(java.util.Arrays.copyOfRange(tail, 55, 70)),
                hex(out));
    }

    @Test
    void newCharactersOfEveryClassMatchPython() {
        JsonNode look = golden.path("createLook");
        for (Map.Entry<String, JsonNode> e : golden.path("created").properties()) {
            int cls = Integer.parseInt(e.getKey());
            CharacterFactory.CreateRequest req = new CharacterFactory.CreateRequest("g" + cls, cls, 2, look.path("face").asLong(),
                    look.path("skin").asLong(), look.path("skin_colour").asInt(), look.path("hair").asLong(), look.path("hair_colour").asInt());
            CharacterSave s = data48.characterFactory().create(1000 + cls, req, 48);
            JsonNode want = e.getValue().path("save");
            assertEquals(want.path("job").asInt(), s.job, "job of class " + cls);
            assertEquals(want.path("level").asInt(), s.level);
            assertEquals(want.path("hp").asInt(), s.hp, "hp of class " + cls);
            assertEquals(want.path("mp").asInt(), s.mp);
            assertEquals(want.path("records").toString(), CharacterStore.MAPPER.valueToTree(s.records).toString(), "records of class " + cls);
            assertEquals(want.path("skills").toString(), CharacterStore.MAPPER.valueToTree(s.skills).toString(), "skills of class " + cls);
            assertEquals(want.path("quickslots").toString(), CharacterStore.MAPPER.valueToTree(s.quickslots).toString(), "quick slots of class " + cls);
            byte[] entry = CharacterListSerializer.entry(s, cls, false, 0);
            assertEquals(e.getValue().path("prChaCreate").asText(), hex(CharacterListSerializer.prChaCreate(0, entry)));
            // hero classes (8 Aron, 9 Tani): level 30 at Riverrun n3:1 stop1 (quests 1702 / 1706); the rest map 257
            assertEquals(cls >= 8 ? CharacterFactory.HERO_START_MAP : CharacterFactory.START_MAP, s.map, "start map of class " + cls);
            assertEquals(cls >= 8 ? 30 : 1, s.level, "start level of class " + cls);
        }
    }

    /** T3 #29: a quest hat (bag 800) over a worn normal hat (bag 200) - the normal hat goes to its own tab. */
    @Test
    void equipSwapAcrossTabs() {
        ItemData items = data48.items();
        Inventory inv = new Inventory(items, 48);
        int capSlot = Equipment.equipSlots(items, 231027000L).get(0);
        long cap = java.util.stream.LongStream.range(201040001L, 201049999L)
                .filter(i -> items.known(i) && Equipment.equipSlots(items, i).equals(List.of(capSlot)) && items.equipInfo(i).minLevel() <= 1)
                .findFirst().orElseThrow();
        inv.put(capSlot, cap, 1, null);
        inv.put(800, 231027000L, 1, null);
        Inventory.MoveResult r = inv.move(capSlot, 800, -1, 50);
        assertNull(r.refusal(), r.refusal());
        assertEquals(231027000L, inv.itemAt(capSlot));
        assertEquals(cap, inv.itemAt(200), "the normal hat in the first free slot of the equipment tab");
        assertNull(inv.itemAt(800));
        assertNotNull(r.extra());
    }

    @Test
    void itemRulesMatchPython() {
        ItemData items = data48.items();
        RepairCost pricing = data48.repairCost();
        Inventory inv = new Inventory(items, 48);
        golden.path("items").properties().forEach(e -> {
            long item = Long.parseLong(e.getKey());
            JsonNode w = e.getValue();
            assertEquals(w.path("maxStack").asInt(), items.maxStack(item), "max stack " + item);
            assertEquals(w.path("price").asInt(), items.priceUnit(item), "price " + item);
            // WORK.md 4.96: cash items go to the cash tab (T3 7/7) - Java departs from the Python class rule there
            assertEquals(items.isCash(item) ? 1200 : w.path("bag").asInt(), inv.bagFor(item), "bag " + item);
            assertEquals(w.path("maxDurability").asInt(), items.maxDurability(item), "durability " + item);
            List<Integer> slots = new ArrayList<>();
            w.path("slots").forEach(x -> slots.add(x.asInt()));
            assertEquals(slots, Equipment.equipSlots(items, item), "slots " + item);
            if (!w.path("value").isNull()) {
                assertEquals(w.path("value").asLong(), pricing.itemValue(item).value(), "value " + item);
            }
            if (w.path("vehicle").isNull()) {
                assertNull(items.vehicleForCapsule(item));
            } else {
                assertEquals(w.path("vehicle").asLong(), items.vehicleForCapsule(item));
            }
        });
    }

    @Test
    void recordParsingAndRepairCostMatchPython() {
        golden.path("records").properties().forEach(e -> {
            ItemRecord r = ItemRecord.parse(HexFormat.of().parseHex(e.getKey()));
            JsonNode w = e.getValue();
            assertEquals(w.path("item").isNull() ? null : w.path("item").asLong(), r.item(), e.getKey());
            assertEquals(w.path("count").asInt(), r.count());
            assertEquals(w.path("dur").isNull() ? null : w.path("dur").asInt(), r.durability());
            // WORK.md 4.113: Java walks sub 0x100..0x400 (K 0x4520e0 / 0x452490 / 0x452250) where Python gives up (end null);
            // these golden keys are whole records, so the Java end must then be the record length
            Integer end = w.path("end").isNull() ? null : w.path("end").asInt();
            if (end == null && r.sub() != null && (r.sub() & 0x700) != 0) {
                end = e.getKey().length() / 2;
            }
            assertEquals(end, r.end(), "end " + e.getKey());
        });
        for (JsonNode c : golden.path("repair")) {
            RepairCost.Result r = data48.repairCost().cost(HexFormat.of().parseHex(c.path("record").asText()));
            assertEquals(c.path("refused").asBoolean(), r.refusal() != null, c.toString());
            if (!c.path("refused").asBoolean()) {
                assertEquals(c.path("cost").asLong(), r.value(), c.toString());
            }
        }
    }

    @Test
    void progressionFormulasMatchPython() {
        Progression p = data48.progression();
        golden.path("needXp").properties().forEach(e ->
                assertEquals(e.getValue().isNull() ? null : e.getValue().asLong(), p.needXp(Integer.parseInt(e.getKey())), "need " + e.getKey()));
        golden.path("mobs").properties().forEach(e -> {
            String[] ab = e.getKey().split(",");
            assertEquals(e.getValue().asLong(), Progression.mobs(Integer.parseInt(ab[0]), Integer.parseInt(ab[1])), "mobs " + e.getKey());
        });
        golden.path("moneyAmount").properties().forEach(e ->
                assertEquals(e.getValue().asLong(), p.moneyAmount(Integer.parseInt(e.getKey())), "money " + e.getKey()));
        golden.path("maxHpMp").properties().forEach(e -> {
            String[] jl = e.getKey().split(",");
            Progression.MaxHpMp m = p.playerMaxHpMp(Integer.parseInt(jl[0]), Integer.parseInt(jl[1]));
            JsonNode w = e.getValue();
            assertEquals(w.get(0).isNull() ? null : w.get(0).asInt(), m.hp(), "hp " + e.getKey());
            assertEquals(w.get(1).isNull() ? null : w.get(1).asInt(), m.mp(), "mp " + e.getKey());
        });
        golden.path("skillRules").properties().forEach(e -> {
            Progression.SkillRule r = p.skillRule(Long.parseLong(e.getKey()));
            assertEquals(e.getValue().path("max_level").asInt(), r.maxLevel(), e.getKey());
            assertEquals(e.getValue().path("cost").asInt(), r.cost(), e.getKey());
            List<Integer> req = new ArrayList<>();
            e.getValue().path("req_levels").forEach(x -> req.add(x.isNull() ? null : x.asInt()));
            assertEquals(req, r.requiredLevels(), e.getKey());
        });
        golden.path("questJobChange").properties().forEach(e ->
                assertEquals(e.getValue().isNull() ? null : e.getValue().asInt(), p.questJobChange(Long.parseLong(e.getKey())), "quest " + e.getKey()));
    }

    /**
     * T3 2nd capture, tab 0 sort at wall 8828 (job 13 사냥꾼, bag of 30): the bag before the sort = the relog
     * PrChaSelect (wall 10257, no bag 200 change in between) run back through the captured pairs. The 24 pairs must come
     * out exactly, empty slots included.
     */
    @Test
    void inventorySortMatchesT3() {
        ItemData items = data48.items();
        assertEquals("0d0e191a", HexFormat.of().formatHex(items.equipInfo(201333608).jobs()));
        Inventory inv = new Inventory(items, 30);
        inv.setJob(13);
        long[][] before = {{200, 201026002}, {201, 201041010}, {202, 201032003}, {203, 201033001}, {205, 201074004},
                {207, 201537003}, {208, 201024003}, {210, 201074004}, {211, 201022002}, {215, 201414003}, {216, 201381004},
                {217, 201016003}, {218, 201031003}, {220, 201044003}, {221, 201321001}, {222, 201515007}, {223, 201333608},
                {224, 201470001}};
        for (long[] e : before) {
            inv.put((int) e[0], e[1], 1, null);
        }
        int[] t3 = {223, 200, 224, 201, 203, 202, 221, 203, 216, 204, 215, 205, 222, 206, 217, 208, 208, 209, 211, 210, 200, 211,
                218, 212, 202, 213, 201, 214, 220, 215, 205, 216, 210, 217, 204, 218, 206, 219, 209, 220, 212, 221, 213, 222, 214,
                223, 219, 224};
        List<Integer> got = new ArrayList<>();
        inv.sortMoves(200).forEach(m -> {
            got.add(m.from());
            got.add(m.to());
        });
        assertEquals(java.util.Arrays.stream(t3).boxed().toList(), got);
        assertEquals(List.of(), inv.sortMoves(200), "a sorted bag answers no pairs (T3 8861)");
    }
}
