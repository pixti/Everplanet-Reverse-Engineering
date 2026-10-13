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
        for (long id : List.of(899L, 900L, 901L)) {
            assertEquals(golden.path("prChaSelect_bag48").path(Long.toString(id)).asText(), hex(data48.chaSelect().serialize(readSave(id))),
                    "PrChaSelect of character " + id);
        }
    }

    @Test
    void templateCharacterWithTwentyFourSlotBags() {
        ChaSelectSerializer s = data24.chaSelect();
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
        }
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
            assertEquals(w.path("bag").asInt(), inv.bagFor(item), "bag " + item);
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
            assertEquals(w.path("end").isNull() ? null : w.path("end").asInt(), r.end(), "end " + e.getKey());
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
}
