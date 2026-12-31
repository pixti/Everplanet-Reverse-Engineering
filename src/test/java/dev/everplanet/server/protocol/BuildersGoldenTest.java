package dev.everplanet.server.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.dungeon.DungeonData;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.npc.NpcDialog;
import dev.everplanet.server.planet.PlanetData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every game message builder against the Python reference with the same inputs (golden/python-builders.json from
 * EverPlanet tools/java_golden_export.py). Pure byte comparison - no game data needed.
 */
class BuildersGoldenTest {

    private static JsonNode golden;

    @BeforeAll
    static void load() throws IOException {
        try (InputStream in = BuildersGoldenTest.class.getResourceAsStream("/golden/python-builders.json")) {
            golden = new ObjectMapper().readTree(in).path("builders");
        }
    }

    private static byte[] h(String hex) {
        return HexFormat.of().parseHex(hex);
    }

    /**
     * a Dd-style archive: mask bit 81 (target) only, then bytes past the archive end (StatArchiveParser) that ddHit copies
     * unchanged. Mask byte 0 was 0x02 (HP already set) before ddHit followed the K reader: ddHit now replaces an HP that is
     * there; the client never sends one (1,564 / 1,564 captured), and the Python golden output is the same for both.
     */
    private static final byte[] ARC = h("000000000000000000000200000000" + "00" + "b9a40170" + "0a000000" + "00000000" + "01" + "5f" + "aabbcc");
    private static final List<byte[]> ENTS = List.of(InventoryEntry.money(-200), InventoryEntry.set(406, 203010001, 5),
            InventoryEntry.set(200, 201526001, 1), InventoryEntry.remove(406, 1), InventoryEntry.bank(50),
            InventoryEntry.move(200, 16, -1, 201526001, 0), InventoryEntry.update(16, h("05f10a030c04001e00")));

    @Test
    void entriesMatchPython() {
        JsonNode want = golden.path("entries");
        for (int i = 0; i < ENTS.size(); i++) {
            assertEquals(want.get(i).asText(), HexFormat.of().formatHex(ENTS.get(i)), "entry " + i);
        }
    }

    @Test
    void everyBuilderMatchesPython() {
        long s1 = 2160003L | 1L << 32;
        Map<String, Supplier<byte[]>> b = new LinkedHashMap<>();
        b.put("chaSay", () -> GameMessages.chaSay(899, "HINAnyan", "안녕 hello"));
        b.put("npcInteractAction", () -> GameMessages.npcInteractAction(0x70101000L, 899, new byte[] {2, 0, 0, 0}));
        b.put("intelChangeState", () -> GameMessages.intelChangeState(0x70101003L, 5, 899));
        b.put("intelDead", () -> GameMessages.intelDead(0x70101003L));
        b.put("zoRemove", () -> GameMessages.zoRemove(0x70101003L));
        b.put("idlePathMove", () -> GameMessages.idlePathMove(0x70101003L, 300, 1200, 330, 1180, 9.6));
        b.put("moveApproach", () -> GameMessages.moveApproach(0x70101003L, 300, 1200, 899, 320, 1190, 12.4, 3.0));
        b.put("moveTo", () -> GameMessages.moveTo(0x70101003L, 300, 1200, 330, 1180, 9.6));
        b.put("combatCondition", () -> GameMessages.combatCondition(899, true));
        b.put("skillCast", () -> GameMessages.skillCast(899, s1, 7, null));
        b.put("skillCastPos", () -> GameMessages.skillCast(899, 2111103L | 1L << 32, 0xff, new double[] {65.1, 285.9, -3.3}));
        b.put("areaEventCreate", () -> GameMessages.areaEventCreate(0x7fff0001L, 899, s1, 300, 1200));
        b.put("areaEventMove", () -> GameMessages.areaEventMove(0x7fff0001L, 3, 300, 1200));
        b.put("itemSpawn", () -> GameMessages.itemSpawn(0x60100001L, 203010001, 0, 899, 300, 1200, 293));
        b.put("itemSpawnMoney", () -> GameMessages.itemSpawn(0x60100002L, 0, 7, 899, 300, 1200, 0));
        b.put("prItemGet", () -> GameMessages.prItemGet(899, 203010001, 0));
        b.put("prItemGetMoney", () -> GameMessages.prItemGet(899, 0, 7));
        b.put("pdItemGet", () -> GameMessages.pdItemGet(231002100));
        b.put("ownership", () -> GameMessages.itemOwnershipChange(0x60100001L));
        b.put("questUpdateMission", () -> GameMessages.questUpdateMission(18, 0, 2, 3));
        b.put("shopBuy", () -> GameMessages.shopBuy(203010001, 5, ENTS.subList(0, 2)));
        b.put("shopSell", () -> GameMessages.shopSell(List.of(ENTS.get(3), ENTS.get(0)), 203010001, 1, 15));
        b.put("shopRebuy", () -> GameMessages.shopRebuy(203010001, 1, ENTS.subList(0, 2)));
        b.put("invenUse", () -> GameMessages.invenUse(406, ENTS.subList(3, 4)));
        b.put("invenMove", () -> GameMessages.invenMove(ENTS.subList(5, 6)));
        b.put("repair", () -> GameMessages.repair(List.of(ENTS.get(6), InventoryEntry.money(-9))));
        b.put("schoolSkillLearn", () -> GameMessages.schoolSkillLearn(2160003, 3, 3));
        b.put("vehicleAcquired", () -> GameMessages.vehicleAcquired(24000710));
        b.put("questAccept", () -> GameMessages.questAccept(20, ENTS.subList(1, 2)));
        b.put("questAcceptEmpty", () -> GameMessages.questAccept(19, List.of()));
        b.put("questReport", () -> StatArchive.questReport(0x70102001L, 18, 1200, 4000000, 440, 220, ENTS.subList(0, 2), null, null));
        b.put("questReportLevel", () -> StatArchive.questReport(0x70102001L, 18, 50, 4000000, 440, 220, ENTS.subList(0, 1), 3, 2));
        b.put("changeLevel", () -> StatArchive.changeLevel(765, 4000000, 160, 80, null, null));
        b.put("changeLevelUp", () -> StatArchive.changeLevel(12, 4000000, 214, 107, 4, 1));
        b.put("openRebirth", () -> GameMessages.openRebirthDialog(0));
        b.put("reactorOk", () -> GameMessages.reactorTriggerOk(0x7010101FL, 15010002, 2));
        b.put("reactorFail", () -> GameMessages.reactorTriggerFail(0x701FE006L, 15000007, 437));
        b.put("reactorT2", () -> GameMessages.reactorTriggerT2(899, 0x7010101FL));
        b.put("reactorState", () -> GameMessages.reactorChangeState(0x7010101FL, 1, 12345));
        b.put("reactorRemoved", () -> GameMessages.reactorRemoved(0x7010101FL));
        b.put("zoneEffect", () -> GameMessages.zoneEffect(899, "", "@smoke"));
        b.put("zoneEffectText", () -> GameMessages.zoneEffect(0, "불꽃이 타오른다", ""));
        b.put("zoSay", () -> GameMessages.zoSay(0x500B0001L, "누구냐!"));
        b.put("hpMp", () -> StatArchive.hpMp(899, 527, 200, null));
        b.put("hpOnly", () -> StatArchive.hpMp(899, 0, null, null));
        b.put("mpOnly", () -> StatArchive.hpMp(899, null, 12, null));
        b.put("fp", () -> StatArchive.hpMp(899, null, null, 300));
        b.put("hpMpInv", () -> StatArchive.hpMpInventory(899, ENTS.subList(3, 4), 600, null));
        b.put("durability", () -> StatArchive.durabilityEvent(899, 3, -20));
        b.put("hitTaken", () -> StatArchive.hitTaken(899, 500, 420, -31, 0x22, 0x70101003L, 2061022, null, 31, 1, -1));
        b.put("hitDodge", () -> StatArchive.hitTaken(899, 500, 420, 0, 0x21, 0x70101003L, 2061022, 4, null, 1, -1));
        b.put("areaHit", () -> StatArchive.areaHit(0x70101003L, 12, 17, 899, 2160003, 1));
        b.put("dotTick", () -> StatArchive.dotTick(899, 470, 30));
        b.put("ddHit", () -> StatArchive.ddHit(ARC, 64));
        b.put("healRecord", () -> StatArchive.healRecord(899, 126, true, 40, 899, 4, 2111103L | 1L << 32));
        b.put("castRecord", () -> StatArchive.castRecord(1509, 6, 2119009L | 1L << 32));
        b.put("buffOn", () -> StatArchive.buff(899, 0x0D1F2A, 1013001, true, 777));
        b.put("buffOff", () -> StatArchive.buff(899, 0x3001, 1111000, false, 0));
        b.put("buffs", () -> StatArchive.buffs(899, List.of(new StatArchive.BuffElement(0x3001, 1118006, false, 0),
                new StatArchive.BuffElement(0x3001, 1118006, true, 555))));
        b.put("ride", () -> StatArchive.ride(899, 24000710, 1011103, true));
        b.put("inventory", () -> StatArchive.inventory(899, ENTS));
        b.put("inventoryBlock", () -> StatArchive.inventoryBlock(ENTS));
        b.put("changeQuickSlot", () -> GameMessages.changeQuickSlot(h("00000000" + "0100000002" + "01d1af190c")));
        b.put("npcResponse", () -> NpcDialog.response(0x70104000L, "안녕", List.of("예", "아니오"), "start", "$PlanetCreate"));
        b.put("dungeonStatus", () -> DungeonData.queryStatus(1));
        b.put("missionEnter", () -> DungeonData.missionEnter(List.of(new int[] {0, 11}, new int[] {0, 1})));
        b.put("missionUpdate", () -> DungeonData.missionUpdate(0, 1, 1));
        b.put("dungeonClear", () -> DungeonData.clear(1, 1, 1, 0));
        b.put("dunResult", DungeonData::result);
        b.put("dunRank", DungeonData::rankUpdate);
        b.put("exitPortal", () -> DungeonData.exitPortal(DungeonData.EXIT_INST, 123.83, 57.21));
        b.put("planetEnter", () -> PlanetData.enterMoveZone(899, "HINAnyan", "HINAnyan플래닛", 899, 4321));
        Map<String, Object> post = new LinkedHashMap<>();
        post.put("kind", 0);
        post.put("body", "반가워");
        post.put("author", 900);
        post.put("author_name", "친구");
        post.put("time", 1760000000L);
        post.put("secret", 1);
        b.put("boardRecord", () -> PlanetData.boardRecord(post));
        assertEquals(golden.size() - 1, b.size(), "every exported builder is compared");
        b.forEach((k, f) -> assertEquals(golden.path(k).asText(), HexFormat.of().formatHex(f.get()), k));
    }
}
