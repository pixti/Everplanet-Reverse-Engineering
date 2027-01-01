package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.CraftData;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.item.MagicStoneData;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static dev.everplanet.server.game.GameScenario.EMPTY_INVENTORY;
import static dev.everplanet.server.game.GameScenario.all;
import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.code;
import static dev.everplanet.server.game.GameScenario.has;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static dev.everplanet.server.game.GameScenario.u32;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** full bags: a request is refused before anything is taken, a grant nobody can refuse goes to the post box (WORK.md 4.119). */
class FullBagGrantsTest {

    @TempDir
    Path saves;

    private static final String NONE = "00".repeat(16);
    /** 원천 회복 물약 교환권 -> 3 x 203025003. */
    private static final long TICKET = 203051001;
    private static final long POTION = 203025003;
    /** a potion the shop pays for. */
    private static final long HP_POTION = 203010001;

    private GameScenario sc;
    private PlayerCharacter pc;
    private Inventory inv;
    private GameSession s;

    @BeforeEach
    void enter() throws IOException {
        sc = GameScenario.entered(TestServers.config(saves));
        pc = sc.server.context().character().get();
        inv = pc.inventory();
        s = (GameSession) sc.server.context().gameConnection();
    }

    @AfterEach
    void leave() throws IOException {
        sc.close();
    }

    /** fills every free slot of every bag; the money and the slots as they are now. */
    private String fill() {
        for (int bag = 200; bag <= 1200; bag += 200) {
            for (int i = bag; i < bag + inv.bagSize(bag); i++) {
                if (inv.itemAt(i) == null) {
                    inv.put(i, 1, 1, null);
                }
            }
        }
        return state();
    }

    private String state() {
        Map<Integer, String> m = new TreeMap<>();
        inv.snapshot().forEach((k, v) -> m.put(k, v[0] + "x" + v[1]));
        return inv.money() + " " + m;
    }

    private void free(int bag, int n) {
        int left = n;
        for (int i = bag; i < bag + inv.bagSize(bag) && left > 0; i++) {
            if (Long.valueOf(1).equals(inv.itemAt(i))) {
                inv.remove(i, 1);
                left--;
            }
        }
        assertEquals(0, left);
    }

    @Test
    @DisplayName("a trial copy changes nothing; several items are checked together")
    void trial() {
        inv.put(400, POTION, 1, null);
        fill();
        free(400, 1);
        String before = state();
        int cap = s.data().items().maxStack(POTION);
        assertNull(inv.noRoomFor(List.of(new long[] {POTION, 2L * cap - 1})));
        assertEquals(POTION, inv.noRoomFor(List.of(new long[] {POTION, 2L * cap})));
        assertEquals(TICKET, inv.noRoomFor(List.of(new long[] {POTION, cap}, new long[] {TICKET, 1})), "together");
        assertEquals(before, state());
    }

    @Test
    @DisplayName("gem synthesis: 152 and nothing taken, works with a free slot")
    void gemSynth() throws IOException {
        CraftData craft = s.data().craft();
        long gem = craft.gemsOf(1, 1).get(0);
        inv.put(600, gem, 2, null);
        inv.put(601, gem, 2, null);
        inv.put(602, CraftData.STAR_DUST, s.data().items().maxStack(CraftData.STAR_DUST), null);
        inv.moneyDelta(1_000_000_000);
        PacketWriter req = PacketWriter.message("PuGemSynth").u32(600).u32(601);
        String before = fill();
        boolean refused = false;
        for (int i = 0; i < 40 && !refused; i++) {             // a failed roll takes material B: put back
            byte[] a = answer(sc.send(req), "PdGemSynth");
            refused = code(a) != 0;
            if (refused) {
                assertEquals(hash("PdGemSynth") + u32(152) + u32(0) + NONE, hex(a));
                assertEquals(before, state());
            } else {
                inv.put(601, gem, 2, null);
                before = state();
            }
        }
        assertTrue(refused, "no successful roll in 40 tries");
    }

    @Test
    @DisplayName("an exchange ticket: refused, the ticket stays; with room the potions come")
    void useItem() throws IOException {
        inv.put(400, TICKET, 2, null);
        String before = fill();
        PacketWriter req = PacketWriter.message("PqInvenUse").u32(400);
        List<byte[]> got = sc.send(req);
        assertEquals(hash("PrInvenUse") + "00" + u32(400) + "01" + NONE, hex(answer(got, "PrInvenUse")));
        assertTrue(has(got, "PdZoneEffect"), "a text tells why");
        assertEquals(before, state());
        free(400, 1);
        assertTrue(hex(answer(sc.send(PacketWriter.message("PqInvenUse").u32(400)), "PrInvenUse")).startsWith(hash("PrInvenUse") + "01"));
        assertEquals(1, inv.countAt(400));
        assertEquals(3, inv.countOf(POTION));
    }

    @Test
    @DisplayName("shop rebuy: refused with the tab code, the entry stays in the list")
    void rebuy() throws IOException {
        inv.put(400, POTION, 1, null);
        sc.send(PacketWriter.message("PqShopSell").u32(400).u32(1));
        String before = fill();
        assertEquals(hash("PrShopRebuy") + u32(151) + "00" + NONE + "00".repeat(5),
                hex(answer(sc.send(PacketWriter.message("PqShopRebuy").u32(0)), "PrShopRebuy")));
        assertEquals(before, state());
        free(400, 1);
        assertEquals(0, code(answer(sc.send(PacketWriter.message("PqShopRebuy").u32(0)), "PrShopRebuy")));
        assertEquals(1, inv.countOf(POTION));
    }

    @Test
    @DisplayName("[K 0x7aafb0] shop rebuy without the money: 18, nothing bought, the entry stays; the exact price is enough")
    void rebuyWithoutMoney() throws IOException {
        inv.put(400, HP_POTION, 2, null);
        sc.send(PacketWriter.message("PqShopSell").u32(400).u32(2));
        long price = 2L * (s.data().items().priceUnit(HP_POTION) / 4);
        assertTrue(price > 1, "price " + price);
        inv.moneyDelta(-inv.money());
        inv.moneyDelta(price - 1);
        String before = state();
        assertEquals(hash("PrShopRebuy") + u32(18) + "00" + NONE + "00".repeat(5),
                hex(answer(sc.send(PacketWriter.message("PqShopRebuy").u32(0)), "PrShopRebuy")));
        assertEquals(before, state());
        inv.moneyDelta(1);
        assertEquals(0, code(answer(sc.send(PacketWriter.message("PqShopRebuy").u32(0)), "PrShopRebuy")));
        assertEquals(2, inv.countOf(HP_POTION));
        assertEquals(0, inv.money());
    }

    @Test
    @DisplayName("magic stone decompose 152 / overlay decompose 494: nothing lost; the refusals have the reader's length")
    void decompose() throws IOException {
        long stone = MagicStoneData.stone(1, 1, 1);
        inv.put(600, stone, 2, null);
        long overlay = 201010004;                      // 병아리 한 벌
        int slot = sc.give(overlay);
        String before = fill();
        assertEquals(hash("PrDecomposeMagicStone") + u32(152) + "00" + EMPTY_INVENTORY,
                hex(answer(sc.send(PacketWriter.message("PqDecomposeMagicStone").u32(600)), "PrDecomposeMagicStone")));
        assertEquals(hash("PrDecomposeOverlayItem") + u32(494) + EMPTY_INVENTORY,
                hex(answer(sc.send(PacketWriter.message("PqDecomposeOverlayItem").u32(slot)), "PrDecomposeOverlayItem")));
        assertEquals(before, state());
        free(600, 4);
        assertEquals(0, code(answer(sc.send(PacketWriter.message("PqDecomposeMagicStone").u32(600)), "PrDecomposeMagicStone")));
        assertEquals(495, code(answer(sc.send(PacketWriter.message("PqDecomposeOverlayItem").u32(slot)), "PrDecomposeOverlayItem")));
        assertEquals(0, inv.countOf(overlay));
    }

    @Test
    @DisplayName("upgrading one stone of a stack changes one stone only")
    void upgradeStack() throws IOException {
        long stone = MagicStoneData.stone(1, 1, 1);
        MagicStoneData.Upgrade u = s.data().magicStones().upgrade(1);
        assertEquals(hash("PrMagicStoneUpgrade") + u32(MagicStoneHandlers.UPGRADE_INVALID) + u32(0) + u32(645) + EMPTY_INVENTORY,
                hex(answer(sc.send(PacketWriter.message("PqMagicStoneUpgrade").u32(645)), "PrMagicStoneUpgrade")), "refusal length");
        boolean changed = false;
        for (int i = 0; i < 40 && !changed; i++) {
            inv.put(600, stone, 3, null);
            inv.add(u.requireItem(), u.requireCount());
            answer(sc.send(PacketWriter.message("PqMagicStoneUpgrade").u32(600)), "PrMagicStoneUpgrade");
            changed = inv.countOf(MagicStoneData.withGrade(stone, 2)) > 0;
        }
        assertTrue(changed, "no upgrade in 40 tries");
        assertEquals(stone, inv.itemAt(600));
        assertEquals(2, inv.countAt(600));
        assertEquals(1, inv.countOf(MagicStoneData.withGrade(stone, 2)));
    }

    @Test
    @DisplayName("[K 0x6d2350 / 0x6d2ac0] quest accept 246 and report 267 name the item, the quest state stays")
    void quests() throws IOException {
        long accept = 108;
        long acceptItem = s.services().quests().rule(accept).acceptItems().get(0).item();
        long report = 3236;
        long reward = 206080522;
        pc.quests().accept(report);
        fill();
        String before = state();
        assertEquals(hash("PrQuestAccept") + u32(accept) + u32(246) + u32(acceptItem) + NONE,
                hex(answer(sc.send(PacketWriter.message("PqQuestAccept").u32(accept)), "PrQuestAccept")));
        assertFalse(pc.quests().isActive(accept));
        for (int i = 0; i < s.services().quests().missions(report).size(); i++) {
            pc.quests().setCount(report, i, s.services().quests().missions(report).get(i).count());
        }
        PacketWriter req = PacketWriter.message("PqQuestReport").u32(0).u32(report).u32(0);
        assertEquals(hash("PrQuestReport") + u32(0) + u32(report) + u32(267) + u32(reward) + NONE, hex(answer(sc.send(req), "PrQuestReport")));
        assertTrue(pc.quests().isActive(report));
        assertEquals(before, state());
        free(inv.bagFor(reward), 1);
        assertTrue(has(sc.send(PacketWriter.message("PqQuestReport").u32(0).u32(report).u32(0)), "PrQuestReport"));
        assertFalse(pc.quests().isActive(report));
        assertEquals(1, inv.countOf(reward));
    }

    @Test
    @DisplayName("[K 0x6d4e30] an achievement reward without room is refused and can be claimed later")
    void achievement() throws IOException {
        long achv = 16010022;
        long item = 206020009;
        fill();
        int code = dev.everplanet.server.protocol.ResultCodes.invenFull(inv.bagFor(item));
        assertEquals(hash("PrAchvReceiveReward") + u32(achv) + u32(code) + NONE,
                hex(answer(sc.send(PacketWriter.message("PqAchvReceiveReward").u32(achv)), "PrAchvReceiveReward")));
        assertFalse(pc.achievementRewarded(achv));
        free(inv.bagFor(item), 1);
        assertTrue(hex(answer(sc.send(PacketWriter.message("PqAchvReceiveReward").u32(achv)), "PrAchvReceiveReward"))
                .startsWith(hash("PrAchvReceiveReward") + u32(achv) + u32(0)));
        assertEquals(1, inv.countOf(item));
    }

    @Test
    @DisplayName("[K 0x7afbf0] crafting: success is code 0, a full bag 45, missing materials 44")
    void crafting() throws IOException {
        long id = 10121001;
        var r = s.data().professions().recipe(id);
        pc.professions().learn(r.profession(), 1);
        pc.professions().setPractice(r.profession(), r.level(), 0);
        pc.professions().learnRecipe(id);
        PacketWriter req = PacketWriter.message("PqProduceFromRecipe").u32(id);
        assertEquals(hash("PrProduceFromRecipe") + u32(44) + "00" + NONE, hex(answer(sc.send(req), "PrProduceFromRecipe")));
        for (long[] m : r.materials()) {
            inv.add(m[0], (int) m[1] + 1);
        }
        String before = fill();
        assertEquals(hash("PrProduceFromRecipe") + u32(45) + "00" + NONE,
                hex(answer(sc.send(PacketWriter.message("PqProduceFromRecipe").u32(id)), "PrProduceFromRecipe")));
        assertEquals(before, state());
        free(inv.bagFor(r.product()), 1);
        byte[] a = answer(sc.send(PacketWriter.message("PqProduceFromRecipe").u32(id)), "PrProduceFromRecipe");
        assertEquals(0, code(a));
        assertTrue(hex(a).contains(u32(r.product())), "the product is in the archive");
        assertEquals(r.count(), inv.countOf(r.product()));
    }

    @Test
    @DisplayName("pet produce: refused before the materials go")
    void petProduce() throws IOException {
        int slot = sc.admin("pet_add", "pet", 1, "grade", 5).get("data").asInt();
        var line = s.data().pets().pet(1).produce().get(0);
        pc.buddymons().at(slot).intimacy = 100;
        for (long[] m : line.materials()) {
            inv.add(m[0], (int) m[1] + 1);
        }
        String before = fill();
        PacketWriter req = PacketWriter.message("PqPetProduce").u32(slot).u32(0);
        assertEquals(1, code(answer(sc.send(req), "PrPetProduce")));
        assertEquals(before, state());
        assertEquals(100, pc.buddymons().at(slot).intimacy);
        for (long[] it : line.items()) {
            free(inv.bagFor(it[0]), 1);
        }
        assertEquals(0, code(answer(sc.send(PacketWriter.message("PqPetProduce").u32(slot).u32(0)), "PrPetProduce")));
        assertEquals(line.items().get(0)[1], inv.countOf(line.items().get(0)[0]));
    }

    @Test
    @DisplayName("[K 0x7a86f0] a harvest without room: the tab code, the crop stays in the field")
    void harvest() throws IOException {
        sc.adminFrames("planet_enter");                // creates the planet; the zone change itself is not needed here
        s.setInPlanet(true);
        if (pc.planet() == null) {
            pc.setPlanet(new TreeMap<>(Map.of("name", "test")));
        }
        long crop = 10010001;                          // 플래닛 완두콩: every line has a chance, so it may give nothing
        long code = 0;
        String before = fill();
        for (int i = 0; i < 60 && code == 0; i++) {
            Map<String, Object> f = new TreeMap<>(Map.of("crop", crop, "time", 0L, "watered", 0L, "waters", 1, "soil", 100, "planted_ms", 0L));
            pc.planet().put("field", f);
            PacketWriter req = PacketWriter.message("PqPlanetAreaCommand").u32(3).bytes("harvest\0\0\0\0\0\0\0\0\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            code = code(answer(sc.send(req), "PrPlanetAreaCommand"));
            assertEquals(code == 0 ? 0L : crop, f.get("crop"));
        }
        assertTrue(code >= 150 && code <= 154, "tab code " + code);
        assertEquals(before, state());
    }

    @Test
    @DisplayName("a script gift that does not fit goes to the post box and comes back complete, also with its options after a save")
    void toPost() throws IOException {
        fill();
        MailHandlers.postRest(s, POTION, 3, null, null);
        byte[] rec = ItemRecord.createWithPreset(201311001, 1, 30);
        MailHandlers.postRest(s, 201311001, 1, null, rec);
        assertEquals(2, all(sc.send(PacketWriter.message("PqSyncTick").u32(1)), "PdZoneEffect").size());
        assertEquals(List.of(3, 1), pc.mailbox().all().stream().map(p -> p.count()).toList());
        var node = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(pc.toSave());
        assertTrue(node.toString().contains(hex(rec)), "the exact record is saved");
        free(200, 1);
        free(400, 1);
        sc.send(PacketWriter.message("PqPostGetAttachedItem").u32(1));
        sc.send(PacketWriter.message("PqPostGetAttachedItem").u32(2));
        assertEquals(3, inv.countOf(POTION));
        int slot = inv.snapshot().entrySet().stream().filter(e -> e.getValue()[0] == 201311001 && e.getKey() >= 200)
                .filter(e -> hex(rec).equals(hexOrNull(e.getKey()))).findFirst().map(Map.Entry::getKey).orElse(-1);
        assertTrue(slot >= 200, "the sword kept its options");
        assertEquals(List.of(0L, 0L), pc.mailbox().all().stream().map(p -> p.item()).toList());
    }

    private List<String> posts() {
        return pc.mailbox().all().stream().map(p -> p.item() + "x" + p.count()).toList();
    }

    @Test
    @DisplayName("PiGatherResource with full bags: the gathered item is in the post box")
    void gather() throws IOException {
        fill();
        var a = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                "{\"@\":\"PiGatherResource\",\"v\":[\"\",0,0,1,0,0,1," + POTION + ",2,10]}");
        s.reactors().action(null, a);
        assertEquals(0, inv.countOf(POTION));
        assertEquals(List.of(POTION + "x2"), posts());
    }

    @Test
    @DisplayName("the planet spring with full bags: the WellList item is in the post box")
    void spring() throws IOException {
        fill();
        var a = new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"@\":\"PiPlanetDailyGift\",\"v\":[\"\",0,0,-1]}");
        s.reactors().action(null, a);
        long[] gift = s.services().planets().dailyGift(-1, s.services().planets().initialLevel(), s.rng());
        assertEquals(List.of(gift[0] + "x" + gift[1]), posts());
        assertEquals(0, inv.countOf(gift[0]));
    }

    @Test
    @DisplayName("the clear chest of a dungeon with full bags: money at once, the star seed and the equipment by post")
    void dungeonChest() throws IOException {
        pc.setProgress(48, 0);
        sc.send(PacketWriter.message("PuEnterDungeon").u32(0).u32(3).u32(1));
        sc.send(PacketWriter.message("PuChaMoveZoneAck").u32(2));
        var reward = s.services().dungeons().reward(3, 1);
        assertNotNull(reward.seed());
        fill();
        long money = inv.money();
        String items = state().substring(state().indexOf(' '));
        s.dungeons().giveReward();
        assertTrue(inv.money() >= money + reward.moneyMin(), "money " + money + " -> " + inv.money());
        assertEquals(items, state().substring(state().indexOf(' ')));
        assertTrue(posts().contains(reward.seed() + "x1"), posts().toString());
        int n = posts().size();
        s.dungeons().giveReward();
        assertEquals(n, posts().size(), "one reward a run");
    }

    @Test
    @DisplayName("a pet present without room is refused and can be taken later the same day")
    void petPresent() throws IOException {
        int slot = sc.admin("pet_add", "pet", 1, "grade", 5).get("data").asInt();
        pc.buddymons().setRepresentative(slot);
        var w = s.data().pets().rules().playRewards().get(0);
        pc.buddymons().at(slot).intimacy = w.intimacy();
        String before = fill();
        assertEquals(hash("PrPetPresentGet") + u32(1) + NONE,
                hex(answer(sc.send(PacketWriter.message("PqPetPresentGet").u32(0)), "PrPetPresentGet")));
        assertEquals(before, state());
        free(inv.bagFor(w.item()), 1);
        assertEquals(0, code(answer(sc.send(PacketWriter.message("PqPetPresentGet").u32(0)), "PrPetPresentGet")));
        assertEquals(w.count(), inv.countOf(w.item()));
        assertEquals(1, code(answer(sc.send(PacketWriter.message("PqPetPresentGet").u32(0)), "PrPetPresentGet")), "once a day");
    }

    private String hexOrNull(int slot) {
        byte[] r = inv.recordAt(slot);
        return r == null ? null : hex(r);
    }

    @Test
    @DisplayName("PiItemGive of a reactor script with full bags: the item is in the post box")
    void reactorGive() throws IOException {
        fill();
        var a = new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"@\":\"PiItemGive\",\"v\":[\"\",0,0," + POTION + ",3]}");
        s.reactors().action(null, a);
        assertEquals(0, inv.countOf(POTION));
        assertNotNull(pc.mailbox().get(1));
        assertEquals(POTION, pc.mailbox().get(1).item());
        assertEquals(3, pc.mailbox().get(1).count());
    }
}
