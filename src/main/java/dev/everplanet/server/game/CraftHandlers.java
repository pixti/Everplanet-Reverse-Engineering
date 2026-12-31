package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.CraftData;
import dev.everplanet.server.item.Equipment;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.util.ArrayList;
import java.util.List;

/**
 * Equipment enhancement, identification and gem sockets (T3 2nd capture; not in the Python reference).
 * <pre>
 * PqEnhanceItem  [slot][u32 money][u32 star dust] (costs computed by the client)
 *                -> PrEnhanceItem [u32 code][u32 slot][inventory block: dust -n, money -m, record update]  code 468 (T3 2/2)
 *                   refusal: [u32 481][slot][15 B 0][u8 0] (T3 13/13)
 * PqItemIdentify [slot][u32 0] -> PrItemIdentify [u8 1][u8 random stats][u32 slot][block: money, dust, record + sockets]
 * PqGemAttach    [slot][u32 gem item] -> PrGemAttach [u32 0][block: gem -1, record with the gem]   (T3 1/1)
 * PqGemDetach    [slot][u8 socket][3 B] -> PrGemDetach [u32 0][block: dust -n, record, gem back]  (T3 1/1)
 * PqDecomposeItem [slot] -> PrDecomposeItem [u32 482][block: slot -1, star dust +n]              (T3 4/4)
 * PuGemSynth     [slot A][slot B] -> PdGemSynth [u32 0][u32 result gem][block: money, dust, gems, result] (T3 6)
 * </pre>
 * Record fields: enhancement level = equipment sub 0x08 byte, sockets = sub 0x40 [0x80 | count][n][idx, gem] x n
 * (T3 records before / after each request). See EverPlanet docs/java-server/WORK.md 4.14 for the guessed rules.
 */
public final class CraftHandlers {

    static final int ENHANCE_OK = 468;
    static final int ENHANCE_REFUSED = 481;
    /** K code table (analysis/net/k-result-codes.txt): 469 enhance_Fail, 470 enhance_FailAndDestroyed, 477 EnhanceLevelLimitExcess. */
    static final int ENHANCE_FAIL = 469;
    static final int ENHANCE_DESTROYED = 470;
    static final int ENHANCE_LEVEL_LIMIT = 477;
    static final int DECOMPOSE_OK = 482;
    /** detach star dust = this x StarDustOnDetach ratio (T3 1/1: uncommon 1.5 -> 15; base GUESS). */
    private static final int DETACH_DUST_BASE = 10;

    public void register(MessageDispatcher d) {
        d.register("PqEnhanceItem", (c, b) -> enhance(c.game(), b))
                .register("PqItemIdentify", (c, b) -> identify(c.game(), b))
                .register("PqGemAttach", (c, b) -> gemAttach(c.game(), b))
                .register("PqGemDetach", (c, b) -> gemDetach(c.game(), b))
                .register("PqDecomposeItem", (c, b) -> decompose(c.game(), b))
                .register("PuGemSynth", (c, b) -> gemSynth(c.game(), b));
    }

    static byte[] enhanceAnswer(int code, int slot, List<byte[]> entries) {
        PacketWriter w = PacketWriter.message("PrEnhanceItem").u32(code).u32(slot);
        return (entries.isEmpty() ? w.zeros(16) : StatArchive.inventoryBlock(w, entries, null)).toBytes();
    }

    static byte[] identifyAnswer(int slot, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrItemIdentify").u8(1).u8(0).u32(slot), entries, null).toBytes();
    }

    /**
     * identify refused: [u8 0][u8 0][slot] + an empty archive. K handler 0x7b5250 passes the two bytes to the identify
     * window 0x8fbf20, which clears its waiting flag (+0x58) and shows 'ItemIdentify.error' (UI 13) when both are 0
     * (CONFIRMED static); without an answer the window stays waiting.
     */
    static byte[] identifyRefused(int slot) {
        return PacketWriter.message("PrItemIdentify").u8(0).u8(0).u32(slot).zeros(16).toBytes();
    }

    static byte[] gemAnswer(String cls, int code, List<byte[]> entries) {
        PacketWriter w = PacketWriter.message(cls).u32(code);
        return (entries.isEmpty() ? w.zeros(16) : StatArchive.inventoryBlock(w, entries, null)).toBytes();
    }

    static byte[] decomposeAnswer(List<byte[]> entries) {
        return decomposeAnswer(DECOMPOSE_OK, entries);
    }

    /** the result codes are K message codes (482 decompose_AcquireStarDust_d, 487 decompose_NotAvailableItem - code table 4.82). */
    static byte[] decomposeAnswer(int code, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrDecomposeItem").u32(code), entries, null).toBytes();
    }

    /** gemSocket_* / gemSynth_* message codes of the K table (4.82) for the refusals that were not answered before. */
    static final int GEM_NOT_GEM = 553;
    static final int GEM_CANNOT_ATTACH = 554;
    static final int GEM_SOCKET_FULL = 555;
    static final int GEM_ATTACH_FAILED = 561;
    static final int GEM_NEED_STAR_DUST = 558;
    static final int GEM_NO_BAG_SLOT = 564;
    static final int GEM_NOT_IDENTIFIED = 571;
    static final int GEM_NO_GEM_ON_SLOT = 573;
    static final int DECOMPOSE_NOT_AVAILABLE = 487;
    static final int DECOMPOSE_INVEN_FULL = 489;

    /** a refused synthesis: the K window 0x8e56b0 shows the code's own message and applies no archive (K 0x7b5470). */
    static byte[] synthRefused(int code) {
        return PacketWriter.message("PdGemSynth").u32(code).u32(0).zeros(16).toBytes();
    }

    static byte[] synthAnswer(long result, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PdGemSynth").u32(0).u32(result), entries, null).toBytes();
    }

    /** marble / star dust of an identification: value x grade / 8, max(1, marble / 160) (T3 3/3 + the enhance L0 costs 2/2). */
    static long[] identifyCost(long value, int grade) {
        long money = value * grade / 8;
        return new long[] {money, Math.max(1, money / 160)};
    }

    private record Equip(PlayerCharacter pc, Inventory inv, long item, byte[] record, int grade) {
    }

    /** the equipment record of a slot that can take enhancement / socket edits, or null (logged). */
    private static Equip equip(GameSession s, int slot, String what) {
        PlayerCharacter pc = s.player();
        Inventory inv = pc.inventory();
        Long item = inv.itemAt(slot);
        byte[] rec = inv.recordAt(slot);
        if (item == null || rec == null || !ItemRecord.editable(rec) || s.data().items().maxDurability(item) <= 0) {
            s.log(what + " slot " + slot + ": no equipment record with a known layout (item " + item + ")");
            return null;
        }
        return new Equip(pc, inv, item, rec, s.data().items().grade(item));
    }

    /** removes {@code n} star dust; null (nothing removed) when the bags hold fewer. */
    private static List<byte[]> takeDust(Inventory inv, long n) {
        if (n <= 0) {
            return List.of();
        }
        if (inv.countOf(CraftData.STAR_DUST) < n) {
            return null;
        }
        return inv.removeItem(CraftData.STAR_DUST, (int) n);
    }

    /**
     * enhancement: success / failure by EnhanceConst successProb of the current level. A failure first spends one safety
     * count (equipment sub 0x10, rolled at identification - the level stays, 'Enhance.safetyCountDown_ddd' is the
     * client's), else lowers the level by reduceLevel and may destroy the item (destructionProb). The costs are the
     * client's (request) - the server only checks that they can be paid. Codes = K table (WORK.md 4.102): 468 Success,
     * 469 Fail, 470 FailAndDestroyed, 481 CostInvalid (the T3 refusal).
     */
    void enhance(GameSession s, byte[] body) {
        if (body.length < 16) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long money = r.u32();
        long dust = r.u32();
        Equip e = equip(s, slot, "PqEnhanceItem");
        if (e == null) {
            s.send("PrEnhanceItem", enhanceAnswer(ENHANCE_REFUSED, slot, List.of()), "gen(enhance slot " + slot + " refused 481: no editable equipment)");
            return;
        }
        if (e.inv().locked(slot, java.time.LocalDateTime.now())) {
            s.send("PrEnhanceItem", enhanceAnswer(ResultCodes.INVEN_LOCKED, slot, List.of()), "gen(enhance slot " + slot + " refused 148: item locked)");
            return;
        }
        int level = ItemRecord.enhanceLevel(e.record());
        CraftData.EnhanceLevel rule = s.data().craft().enhance(e.grade(), level);
        if (rule == null || e.inv().money() < money || e.inv().countOf(CraftData.STAR_DUST) < dust) {
            s.send("PrEnhanceItem", enhanceAnswer(rule == null ? ENHANCE_LEVEL_LIMIT : ENHANCE_REFUSED, slot, List.of()),
                    "gen(enhance slot " + slot + " L" + level + " refused: " + (rule == null ? "top level (477)" : "money / star dust (481)") + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>(takeDust(e.inv(), dust));
        if (money > 0) {
            ents.add(e.inv().moneyDelta(-money));
        }
        boolean ok = s.rng().nextDouble() < rule.successProb();
        String result;
        int code = ENHANCE_OK;
        int safety = ItemRecord.safetyCount(e.record());
        if (ok) {
            byte[] rec = ItemRecord.withEnhanceLevel(e.record(), level + 1);
            e.inv().put(slot, e.item(), 1, rec);
            ents.add(InventoryEntry.update(slot, rec));
            result = "success L" + level + " -> " + (level + 1);
            AchievementHandlers.enhanced(s, level + 1);
        } else if (safety > 0) {
            byte[] rec = ItemRecord.withSafetyCount(e.record(), safety - 1);
            e.inv().put(slot, e.item(), 1, rec);
            ents.add(InventoryEntry.update(slot, rec));
            code = ENHANCE_FAIL;
            result = "failure kept L" + level + ", safety " + safety + " -> " + (safety - 1);
        } else if (s.rng().nextDouble() < rule.destructionProb()) {
            ents.addAll(e.inv().remove(slot, 1).entries());
            code = ENHANCE_DESTROYED;
            result = "failure, item destroyed";
        } else {
            int to = Math.max(0, level - rule.reduceLevel());
            byte[] rec = ItemRecord.withEnhanceLevel(e.record(), to);
            e.inv().put(slot, e.item(), 1, rec);
            ents.add(InventoryEntry.update(slot, rec));
            code = ENHANCE_FAIL;
            result = "failure L" + level + " -> " + to;
        }
        s.send("PrEnhanceItem", enhanceAnswer(code, slot, ents),
                String.format("gen(enhance %d slot %d %s, code %d, prob %.2f, money %d dust %d)", e.item(), slot, result, code, rule.successProb(), money, dust));
        s.save("enhance");
    }

    /** identification: adds the socket field with a socket count rolled in GemSocket CountRange (random stats not generated). */
    void identify(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int slot = (int) new PacketReader(body, 4).u32();
        Equip e = equip(s, slot, "PqItemIdentify");
        if (e == null) {
            s.send("PrItemIdentify", identifyRefused(slot), "gen(identify slot " + slot + " refused: no equipment)");
            return;
        }
        if (ItemRecord.sockets(e.record()) != null) {
            s.send("PrItemIdentify", identifyRefused(slot), "gen(identify slot " + slot + " refused: already identified)");
            return;
        }
        long[] cost = identifyCost(s.data().repairCost().itemValue(e.item()).value(), e.grade());
        if (e.inv().money() < cost[0] || e.inv().countOf(CraftData.STAR_DUST) < cost[1]) {
            s.send("PrItemIdentify", identifyRefused(slot), "gen(identify slot " + slot + " refused: cost " + cost[0] + " / dust " + cost[1] + " not payable)");
            return;
        }
        ItemData.EquipInfo info = s.data().items().equipInfo(e.item());
        int[] range = s.data().craft().socketRange(e.grade(), CraftData.socketType(info == null ? null : info.itemClass()));
        int count = range[0] + s.rng().nextInt(range[1] - range[0] + 1);
        List<byte[]> ents = new ArrayList<>();
        ents.add(e.inv().moneyDelta(-cost[0]));
        ents.addAll(takeDust(e.inv(), cost[1]));
        byte[] rec = ItemRecord.withSockets(e.record(), new ItemRecord.Sockets(0x80 | count, List.of()));
        int[] sr = s.data().craft().safetyRange(e.grade());
        int safety = sr[0] + (sr[1] > sr[0] ? s.rng().nextInt(sr[1] - sr[0] + 1) : 0);
        rec = ItemRecord.withFlagsWord(ItemRecord.withSafetyCount(rec, safety), ItemRecord.flagsWord(rec) | ItemRecord.FLAG_SAFETY_KNOWN);
        e.inv().put(slot, e.item(), 1, rec);
        ents.add(InventoryEntry.update(slot, rec));
        s.send("PrItemIdentify", identifyAnswer(slot, ents),
                "gen(identify " + e.item() + " slot " + slot + ": " + count + " sockets, safety " + safety + " (EnhanceConst safetyMin/Max), cost " + cost[0] + " / dust " + cost[1] + ")");
        s.save("identify");
    }

    /** attach a gem to the next socket; ProbOnAttach by gems already attached (failure: gem kept, answer [1] - GUESS). */
    void gemAttach(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long gem = r.u32();
        Equip e = equip(s, slot, "PqGemAttach");
        if (e == null) {
            s.send("PrGemAttach", gemAnswer("PrGemAttach", GEM_CANNOT_ATTACH, List.of()), "gen(gem attach slot " + slot + " refused 554: no editable equipment)");
            return;
        }
        if (e.inv().locked(slot, java.time.LocalDateTime.now())) {
            s.send("PrGemAttach", gemAnswer("PrGemAttach", ResultCodes.INVEN_LOCKED, List.of()), "gen(gem attach slot " + slot + " refused 148: item locked)");
            return;
        }
        ItemRecord.Sockets so = ItemRecord.sockets(e.record());
        int refusal = so == null ? GEM_NOT_IDENTIFIED : so.gems().size() >= so.capacity() ? GEM_SOCKET_FULL : e.inv().countOf(gem) < 1 ? GEM_NOT_GEM : 0;
        if (refusal != 0) {
            s.send("PrGemAttach", gemAnswer("PrGemAttach", refusal, List.of()), "gen(gem " + gem + " attach to slot " + slot + " refused " + refusal + ")");
            return;
        }
        if (s.rng().nextDouble() >= s.data().craft().attachProb(so.gems().size())) {
            s.send("PrGemAttach", gemAnswer("PrGemAttach", GEM_ATTACH_FAILED, List.of()), "gen(gem " + gem + " attach failed by ProbOnAttach: 561, gem kept - GUESS)");
            return;
        }
        List<byte[]> ents = new ArrayList<>(e.inv().removeItem(gem, 1));
        List<Long> gems = new ArrayList<>(so.gems());
        gems.add(gem);
        byte[] rec = ItemRecord.withSockets(e.record(), new ItemRecord.Sockets(so.header(), gems));
        e.inv().put(slot, e.item(), 1, rec);
        ents.add(InventoryEntry.update(slot, rec));
        s.send("PrGemAttach", gemAnswer("PrGemAttach", 0, ents), "gen(gem " + gem + " attached to slot " + slot + ", T3 form)");
        AchievementHandlers.count(s, AchievementHandlers.SOCKET_GEM, 0, 1, false);
        s.save("gem attach");
    }

    /** detach the gem of a socket back into the bags for star dust (StarDustOnDetach ratio of the item grade). */
    void gemDetach(GameSession s, byte[] body) {
        if (body.length < 9) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        int idx = r.u8();
        Equip e = equip(s, slot, "PqGemDetach");
        if (e == null) {
            s.send("PrGemDetach", gemAnswer("PrGemDetach", GEM_NO_GEM_ON_SLOT, List.of()), "gen(gem detach slot " + slot + " refused 573: no editable equipment)");
            return;
        }
        if (e.inv().locked(slot, java.time.LocalDateTime.now())) {
            s.send("PrGemDetach", gemAnswer("PrGemDetach", ResultCodes.INVEN_LOCKED, List.of()), "gen(gem detach slot " + slot + " refused 148: item locked)");
            return;
        }
        ItemRecord.Sockets so = ItemRecord.sockets(e.record());
        if (so == null || idx >= so.gems().size()) {
            s.send("PrGemDetach", gemAnswer("PrGemDetach", GEM_NO_GEM_ON_SLOT, List.of()), "gen(gem detach slot " + slot + " socket " + idx + " refused 573: no gem there)");
            return;
        }
        long dust = (long) Math.ceil(DETACH_DUST_BASE * s.data().craft().detachDustRatio(e.grade()));
        if (e.inv().countOf(CraftData.STAR_DUST) < dust) {
            s.send("PrGemDetach", gemAnswer("PrGemDetach", GEM_NEED_STAR_DUST, List.of()), "gen(gem detach slot " + slot + " refused 558: star dust " + dust + " missing)");
            return;
        }
        List<Long> gems = new ArrayList<>(so.gems());
        long gem = gems.remove(idx);
        if (!e.inv().hasRoom(gem, 1)) {            // checked before the dust is taken: the gem would be lost
            s.send("PrGemDetach", gemAnswer("PrGemDetach", GEM_NO_BAG_SLOT, List.of()), "gen(gem detach slot " + slot + " refused 564: no bag slot for gem " + gem + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>(takeDust(e.inv(), dust));
        byte[] rec = ItemRecord.withSockets(e.record(), new ItemRecord.Sockets(so.header(), gems));
        e.inv().put(slot, e.item(), 1, rec);
        ents.add(InventoryEntry.update(slot, rec));
        ents.addAll(e.inv().add(gem, 1).entries());
        s.send("PrGemDetach", gemAnswer("PrGemDetach", 0, ents), "gen(gem " + gem + " detached from slot " + slot + " for " + dust + " star dust, T3 form)");
        s.save("gem detach");
    }

    /**
     * decomposition: the item is removed and star dust given - the identification dust max(1, value x grade / 8 / 160)
     * (T3 3/3 with known items); GameConstDb decomposeCriticalProb (0.1) doubles it (GUESS: the 'luck' message exists,
     * T3 never showed it). Socket gems are lost (GemBackProbOnDecompose 0 for every grade).
     */
    void decompose(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int slot = (int) new PacketReader(body, 4).u32();
        Inventory inv = s.player().inventory();
        Long item = inv.itemAt(slot);
        if (item == null || s.data().items().maxDurability(item) <= 0 || slot < Equipment.WORN_SLOTS || inv.locked(slot, java.time.LocalDateTime.now())) {
            s.send("PrDecomposeItem", decomposeAnswer(DECOMPOSE_NOT_AVAILABLE, List.of()), "gen(decompose slot " + slot + " refused 487: not equipment in a bag (item " + item + "))");
            return;
        }
        long dust = identifyCost(s.data().repairCost().itemValue(item).value(), s.data().items().grade(item))[1];
        boolean luck = s.rng().nextDouble() < s.data().craft().decomposeCritical();
        if (luck) {
            dust *= 2;
        }
        if (!inv.hasRoom(CraftData.STAR_DUST, dust)) {
            s.send("PrDecomposeItem", decomposeAnswer(DECOMPOSE_INVEN_FULL, List.of()), "gen(decompose slot " + slot + " refused 489: no bag room for " + dust + " star dust)");
            return;
        }
        List<byte[]> ents = new ArrayList<>(inv.remove(slot, 1).entries());
        ents.addAll(inv.add(CraftData.STAR_DUST, (int) dust).entries());
        s.send("PrDecomposeItem", decomposeAnswer(ents), "gen(decompose " + item + " slot " + slot + ": star dust +" + dust + (luck ? " (luck x2, GUESS)" : "") + ", T3 form)");
        AchievementHandlers.count(s, AchievementHandlers.DECOMPOSE, 0, 1, false);
        s.save("decompose");
    }

    /**
     * gem synthesis (GameConstDb gemSynthVector / gemSynthCostVector): result grade = the higher material grade +
     * a gradeChange rolled from the table of the grade difference; cost = the cost row of the higher grade. GUESSES:
     * a negative change fails and consumes material B only (T3 2 failures lost one gem), the result keeps the family of
     * material A (T3 changed families), T3's own cost formula is not reproduced (its money / dust differ from the table).
     */
    void gemSynth(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slotA = (int) r.u32();
        int slotB = (int) r.u32();
        Inventory inv = s.player().inventory();
        CraftData craft = s.data().craft();
        Long a = inv.itemAt(slotA);
        Long b = inv.itemAt(slotB);
        Integer ga = a == null ? null : craft.gemGrade(a);
        Integer gb = b == null ? null : craft.gemGrade(b);
        if (ga == null || gb == null || slotA == slotB) {
            s.log("PuGemSynth " + slotA + " + " + slotB + ": two gems needed (" + a + ", " + b + ") - not answered");
            return;
        }
        int top = Math.max(ga, gb);
        CraftData.SynthCost cost = craft.synthCost(top);
        if (cost == null || inv.money() < cost.money() || inv.countOf(CraftData.STAR_DUST) < cost.starDust()) {
            s.log("PuGemSynth grade " + top + ": cost " + cost + " not payable - not answered (client: gemSynth_NotEnough*)");
            return;
        }
        int change = 0;
        double roll = s.rng().nextDouble();
        for (double[] o : craft.synthOutcomes(ga, gb)) {
            roll -= o[1];
            if (roll < 0) {
                change = (int) o[0];
                break;
            }
        }
        int grade = Math.min(13, top + change);
        List<Long> candidates = craft.gemsOf(CraftData.gemFamily(a), grade);
        boolean failed = change < 0 || candidates.isEmpty();
        long result = failed ? a : candidates.get(s.rng().nextInt(candidates.size()));
        if (!failed) {                             // tried first: a full bag took the gems, dust and money for nothing
            Inventory t = inv.trial();
            takeDust(t, cost.starDust());
            t.remove(slotA, 1);
            t.remove(slotB, 1);
            if (t.addAll(List.of(new long[] {result, 1})) != null) {
                int code = ResultCodes.invenFull(inv.bagFor(result));
                s.send("PdGemSynth", synthRefused(code), "gen(gem synthesis " + a + " + " + b + " refused " + code + ": no bag slot for " + result + ")");
                return;
            }
        }
        List<byte[]> ents = new ArrayList<>();
        ents.add(inv.moneyDelta(-cost.money()));
        ents.addAll(takeDust(inv, cost.starDust()));
        if (failed) {
            ents.addAll(inv.remove(slotB, 1).entries());
            s.send("PdGemSynth", synthAnswer(a, ents), "gen(gem synthesis " + a + " + " + b + " failed (change " + change + "), material B lost - GUESS)");
            s.save("gem synthesis");
            return;
        }
        ents.addAll(inv.remove(slotA, 1).entries());
        ents.addAll(inv.remove(slotB, 1).entries());
        ents.addAll(inv.add(result, 1).entries());
        s.send("PdGemSynth", synthAnswer(result, ents), "gen(gem synthesis " + a + " (G" + ga + ") + " + b + " (G" + gb + ") -> " + result + " (G" + grade + "))");
        s.save("gem synthesis");
    }
}
