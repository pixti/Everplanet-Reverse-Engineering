package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.item.Equipment;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Items, shops and the inventory window (Python reference ep_server.Conn: on_PqInvenUse, on_PqShop*, on_PqRepair,
 * on_PqInvenMove / Remove / Sort, on_PqItemGet, on_PuInvenUseFuncItem, on_PqChangeQuickSlot, on_PqSchoolSkillLearn,
 * reactors). Prices: buy = the total the client sends; sell / rebuy = ItemTable price / 4 per item (LIKELY, 2/2).
 */
public final class ItemHandlers {

    /** T3 2nd capture (PqRepair [6]): PrRepair 24 B = [u32 1][empty inventory archive: 15 B zero mask][u8 0]. */
    private static final byte[] REPAIR_FAILED = PacketWriter.message("PrRepair").u32(1).zeros(16).toBytes();

    public void register(MessageDispatcher d) {
        d.register("PqInvenUse", (c, b) -> use(c.game(), b))
                .register("PqShopBuy", (c, b) -> buy(c.game(), b))
                .register("PqShopSell", (c, b) -> sell(c.game(), b))
                .register("PqShopRebuy", (c, b) -> rebuy(c.game(), b))
                .register("PqRepair", (c, b) -> repair(c.game(), b))
                .register("PqInvenMove", (c, b) -> move(c.game(), b))
                .register("PqInvenRemove", (c, b) -> remove(c.game(), b))
                .register("PqInvenSort", (c, b) -> sort(c.game(), b))
                .register("PqItemGet", (c, b) -> c.game().loot().pickUp(b.length >= 8 ? new PacketReader(b, 4).u32() : 0))
                .register("PuInvenUseFuncItem", (c, b) -> funcItem(c.game(), b))
                .register("PqChangeQuickSlot", (c, b) -> {
                    if (b.length >= 13) {
                        PacketReader r = new PacketReader(b, 4);
                        c.game().player().setQuickSlot((int) r.u32(), r.u8(), r.u32());
                    }
                    c.game().send("PrChangeQuickSlot", GameMessages.changeQuickSlot(b), "gen(quickslot)");
                    c.game().mark("QUICKSLOT");
                })
                .register("PqSwapQuickSlot", (c, b) -> {
                    if (b.length >= 22) {
                        PacketReader r = new PacketReader(b, 4);
                        int a = (int) r.u32();
                        int ta = r.u8();
                        long ia = r.u32();
                        int bb = (int) r.u32();
                        int tb = r.u8();
                        long ib = r.u32();
                        // the request carries both slots as they are; the server swaps them (T1 3/3, T3 1/1)
                        c.game().player().setQuickSlot(a, tb, ib);
                        c.game().player().setQuickSlot(bb, ta, ia);
                        c.game().send("PrSwapQuickSlot", GameMessages.swapQuickSlot(a, tb, ib, bb, ta, ia),
                                "gen(quick slots " + a + " <-> " + bb + " swapped, T1 form)");
                    }
                })
                .register("PqSchoolSkillLearn", (c, b) -> learn(c.game(), b))
                .register("PuTryExpireItem", (c, b) -> expireItems(c.game(), "PuTryExpireItem"))
                .register("PuTryUnlockItem", (c, b) -> unlockItems(c.game(), "PuTryUnlockItem"))
                .register("PqInvenItemLock", (c, b) -> lockItem(c.game(), b))
                .register("PqUnbindItem", (c, b) -> unbind(c.game(), b))
                .register("PuTryExpireTitle", (c, b) -> expireTitles(c.game()))
                .register("PuTryExpireVehicle", (c, b) -> expireVehicles(c.game(), "PuTryExpireVehicle"))
                .register("PuExtendVehicle", (c, b) -> extendVehicle(c.game(), b))
                .register("PqOverlayExtender", (c, b) -> overlayExtender(c.game(), b))
                .register("PqInvenUseAttrCapsule", (c, b) -> attrCapsule(c.game(), b))
                .register("PuCharActivity_InteractWithReactor", (c, b) -> c.game().log(String.format("InteractWithReactor 0x%08X - cast, answered at PqReactorTrigger",
                        b.length >= 8 ? new PacketReader(b, 4).u32() : 0)))
                .register("PqReactorTrigger", (c, b) -> {
                    long inst = b.length >= 8 ? new PacketReader(b, 4).u32() : 0;
                    long arg = b.length >= 12 ? new PacketReader(b, 8).u32() : 0;
                    c.game().reactors().trigger(inst, arg);
                });
    }

    /** player id -> {target slot, device slot, ms} of the last item lock (repeated requests of the K window). */
    private final java.util.Map<Long, long[]> lastLock = new java.util.concurrent.ConcurrentHashMap<>();

    private PlayerCharacter pc(GameSession s) {
        return s.player();
    }

    /**
     * PqInvenItemLock [u32 target slot][u32 device days][u32 device slot][u64 device serial] (K 0x900b49 fills the
     * struct: +0x10 = the device row +0x128 = b63; K check 2026-10-22: [202][3][405][..] for the 3-day device on the
     * dagger in 202). The window waits (+0x5c) for PrInvenItemLock [u32 code][archive]; K 0x7b33e0 applies the archive
     * on 0 and passes the code to the window 0x900f10. The device (ItemClass 113) is used up; the target record gets the
     * lock date now + b63 days (flag 0x20). Refusals: 593 itemLock_CannotLock (not equipment - the device text '지정한
     * 장비 아이템'), 594 itemLock_AlreadyLocked.
     */
    void lockItem(GameSession s, byte[] body) {
        if (body.length < 20) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long sentDays = r.u32();
        int device = (int) r.u32();
        // the K window sends the request every frame until the answer arrives (K check: 21 copies in 90 ms): copies of the
        // lock just made are dropped, else they would be refused (device gone) and the window shows the failure text
        long nowMs = System.currentTimeMillis();
        long[] last = lastLock.get(s.playerId());
        if (last != null && last[0] == slot && last[1] == device && nowMs - last[2] < 3000 && pc(s).inventory().itemAt(device) == null) {
            return;
        }
        Inventory inv = pc(s).inventory();
        Long devItem = inv.itemAt(device);
        Integer days = devItem == null ? null : s.data().items().lockDays(devItem);
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        Long target = inv.itemAt(slot);
        int code = days == null || slot == device || target == null || s.data().items().maxDurability(target) <= 0
                ? ResultCodes.ITEM_LOCK_CANNOT_LOCK : inv.locked(slot, now) ? ResultCodes.ITEM_LOCK_ALREADY_LOCKED : 0;
        if (code != 0) {
            s.send("PrInvenItemLock", PacketWriter.message("PrInvenItemLock").u32(code).zeros(16).toBytes(),
                    "gen(item lock refused " + code + ": device " + devItem + " @" + device + " (" + sentDays + " days sent), target " + target + " @" + slot + ")");
            return;
        }
        java.time.LocalDateTime until = now.plusDays(days);
        List<byte[]> ents = new ArrayList<>(inv.remove(device, 1).entries());
        ents.add(inv.lock(slot, dev.everplanet.server.item.ItemRecord.packDate(until)));
        lastLock.put(s.playerId(), new long[] {slot, device, nowMs});
        s.send("PrInvenItemLock", StatArchive.inventoryBlock(PacketWriter.message("PrInvenItemLock").u32(0), ents, null).toBytes(),
                "gen(item " + target + " @" + slot + " locked until " + until.withNano(0) + " by " + devItem + ")");
        AchievementHandlers.itemConsumed(s, devItem);
        s.save("item lock");
    }

    /** 헤르메스의 주문서: the unbinder item (description '귀속된 아이템을 귀속 해제하기 위해서 쓰이는 주문서'). */
    static final long UNBINDER = 253130001L;
    /** GameConstDb UnbindConst UnbinderItemMin by grade (common 1, uncommon 1, rare 2, epic 6, artifact 8, relic 10). */
    private static final int[] UNBINDER_MIN = {1, 1, 1, 2, 6, 8, 10};

    /**
     * PqUnbindItem [u32 slot] (K 0xa4efd2, window waits +0x44) -> PrUnbindItem [u32 code][archive]. The K window checks
     * first (0x4a8360) in this order and the server repeats it: 540 bag slots 200..1399 only, 541 equipment only, 542 no
     * cash items, 543 bindType 3 only, 544 sellable only (ItemData.sellable), 595 locked, 545 not bound, 546 unbound 5 times already, then
     * 547 too few unbinders. Unbinders needed (K 0x4a77b0) = max(UnbinderItemMin[grade], value / unbindCostConst 75 x
     * 0.002) - the value here is the server's item value model and the rounding up a GUESS. Success: the unbinders go,
     * the flags word loses bit 1 and counts one more unbind (bits 2..8).
     */
    void unbind(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int slot = (int) new PacketReader(body, 4).u32();
        Inventory inv = pc(s).inventory();
        Long item = inv.itemAt(slot);
        byte[] rec = inv.recordAt(slot);
        int word = rec == null ? 0 : dev.everplanet.server.item.ItemRecord.flagsWord(rec);
        int need = 0;
        int code;
        if (slot < 200 || slot > 0x577) {
            code = ResultCodes.UNBIND_FROM_BAG_ITEM_ONLY;
        } else if (item == null || s.data().items().maxDurability(item) <= 0) {
            code = ResultCodes.UNBIND_EQUIP_ITEM_ONLY;
        } else if (s.data().items().cash(item)) {
            code = ResultCodes.UNBIND_CASH_ITEM_NOT_AVAILABLE;
        } else if (s.data().items().bindType(item) != dev.everplanet.server.item.ItemData.BIND_ON_USE) {
            code = ResultCodes.UNBIND_BIND_WHEN_USE_ONLY;
        } else if (!s.data().items().sellable(item)) {
            code = ResultCodes.UNBIND_SELLABLE_ONLY;
        } else if (inv.locked(slot, java.time.LocalDateTime.now())) {
            code = ResultCodes.ITEM_LOCK_CANNOT_LOCKED_ITEM_CHANGE;
        } else if ((word & dev.everplanet.server.item.ItemRecord.FLAG_BOUND) == 0) {
            code = ResultCodes.UNBIND_NOT_BOUND;
        } else if ((word >> 1 & 7) >= 5) {
            code = ResultCodes.UNBIND_COUNT_EXCEEDED;
        } else {
            int grade = Math.max(0, Math.min(UNBINDER_MIN.length - 1, s.data().items().grade(item)));
            long value = s.data().repairCost().itemValue(item).value();
            need = Math.max(UNBINDER_MIN[grade], (int) Math.ceil(value / 75.0 * 0.002));
            code = inv.countOf(UNBINDER) < need ? ResultCodes.UNBIND_NOT_ENOUGH_UNBINDER : 0;
        }
        if (code != 0) {
            s.send("PrUnbindItem", PacketWriter.message("PrUnbindItem").u32(code).zeros(16).toBytes(),
                    "gen(unbind slot " + slot + " (" + item + ") refused " + code + (need > 0 ? ": " + need + " unbinders needed" : "") + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>(inv.removeItem(UNBINDER, need));
        ents.add(inv.updateFlags(slot, w -> (w & ~(dev.everplanet.server.item.ItemRecord.FLAG_BOUND | 0xe)) | Math.min(7, (w >> 1 & 7) + 1) << 1));
        s.send("PrUnbindItem", StatArchive.inventoryBlock(PacketWriter.message("PrUnbindItem").u32(0), ents, null).toBytes(),
                "gen(unbind " + item + " @" + slot + ": " + need + " unbinders, unbound " + ((word >> 1 & 7) + 1) + " times)");
        s.save("unbind");
    }

    /**
     * PuExtendVehicle [u32 vehicle][u32 feed item][u32 feed slot] (K 0x8319b6; the K dialog checks the feed slot holds
     * that ItemClass 94 item). The feed adds its b63 days to the vehicle's date, from now when it already ran out (the
     * item text: usable from 7 days left on, also after the end; an expired vehicle comes back). Answer (not captured,
     * LIKELY): the feed -1 and PdVehicleAcquired with the new date (K: 'extendedVehicle_s'). Vehicles without an end
     * are left alone.
     */
    void extendVehicle(GameSession s, byte[] body) {
        if (body.length < 16) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long vehicle = r.u32();
        long feed = r.u32();
        int slot = (int) r.u32();
        PlayerCharacter pc = pc(s);
        Inventory inv = pc.inventory();
        Integer days = s.data().items().feedDays(feed);
        Integer cur = pc.vehicleExpire(vehicle);
        Long inSlot = inv.itemAt(slot);
        if (days == null || inSlot == null || inSlot != feed || cur == null || !s.data().items().vehicleExtendable(vehicle)) {
            s.log("PuExtendVehicle vehicle " + vehicle + " feed " + feed + " @" + slot + ": " + (days == null ? "not a feed" : inSlot == null || inSlot != feed
                    ? "slot holds " + inSlot : cur == null ? "no dated vehicle" : "not extendable (VehicleTable b4 0)") + " - not answered");
            return;
        }
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        java.time.LocalDateTime from = dev.everplanet.server.item.ItemRecord.unpackDate(cur);
        java.time.LocalDateTime until = (from.isBefore(now) ? now : from).plusDays(days);
        int packed = dev.everplanet.server.item.ItemRecord.packDate(until);
        pc.setVehicleExpire(vehicle, packed);
        pc.addVehicle(vehicle);
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), inv.remove(slot, 1).entries()), "gen(vehicle feed " + feed + " @" + slot + " -1)");
        s.send("PdVehicleAcquired", GameMessages.vehicleAcquired(vehicle, packed), "gen(vehicle " + vehicle + " fed +" + days + " days -> " + until.withNano(0) + ")");
        AchievementHandlers.itemConsumed(s, feed);
        s.save("vehicle feed");
    }

    /** days left before the end that an extender may be used (K: GameConst +0x240 x 21600 quarter seconds; item text 7). */
    static final int OVERLAY_EXTEND_WINDOW_DAYS = 7;

    /**
     * PqOverlayExtender [u32 extender slot][u32 target slot] (K 0x967d4a: window +0x44 = the extender, +0x48 = the item it
     * checks with 0x4a8a60) -> PrOverlayExtender [u32 code][archive] (reader: code + archive). Refusals as the K check:
     * 634 overlayExtender_Invalid (not an overlay / class 46 / 49 / 53 item, isNotExtenderble, or no end date), 635
     * overlayExtender_NotExpired_d (more than 7 days left). Success: the date + the extender's b63 days, extender -1.
     */
    void overlayExtender(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int extSlot = (int) r.u32();
        int slot = (int) r.u32();
        Inventory inv = pc(s).inventory();
        Long ext = inv.itemAt(extSlot);
        Long item = inv.itemAt(slot);
        Integer days = ext == null ? null : s.data().items().overlayExtenderDays(ext);
        Integer cur = item == null ? null : inv.expireAt(slot);
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        int code = days == null || item == null || cur == null || !s.data().items().overlayExtendable(item) ? ResultCodes.OVERLAY_EXTENDER_INVALID
                : dev.everplanet.server.item.ItemRecord.unpackDate(cur).isAfter(now.plusDays(OVERLAY_EXTEND_WINDOW_DAYS)) ? ResultCodes.OVERLAY_EXTENDER_NOT_EXPIRED : 0;
        if (code != 0) {
            s.send("PrOverlayExtender", PacketWriter.message("PrOverlayExtender").u32(code).zeros(16).toBytes(),
                    "gen(overlay extender " + ext + " @" + extSlot + " on " + item + " @" + slot + " refused " + code + ")");
            return;
        }
        java.time.LocalDateTime until = dev.everplanet.server.item.ItemRecord.unpackDate(cur).plusDays(days);
        List<byte[]> ents = new ArrayList<>(inv.remove(extSlot, 1).entries());
        ents.add(inv.setExpire(slot, dev.everplanet.server.item.ItemRecord.packDate(until)));
        s.send("PrOverlayExtender", StatArchive.inventoryBlock(PacketWriter.message("PrOverlayExtender").u32(0), ents, null).toBytes(),
                "gen(overlay item " + item + " @" + slot + " extended +" + days + " days -> " + until.withNano(0) + ")");
        AchievementHandlers.itemConsumed(s, ext);
        s.save("overlay extend");
    }

    /** PuTryExpireVehicle and each zone ack (why null): vehicles past their date go, PdVehicleExpired lists them (dismounted first). */
    static void expireVehicles(GameSession s, String why) {
        PlayerCharacter pc = s.player();
        Long riding = pc.riding();
        List<Long> gone = pc.removeExpiredVehicles(java.time.LocalDateTime.now());
        if (gone.isEmpty()) {
            if (why != null) {
                s.log(why + ": no vehicle past its date");
            }
            return;
        }
        if (riding != null && gone.contains(riding)) {
            s.buffs().autoDismount("vehicle " + riding + " expired");
        }
        s.send("PdVehicleExpired", GameMessages.vehicleExpired(gone), "gen(" + (why == null ? "zone ack" : why) + ": vehicles expired " + gone + ")");
        s.save("vehicle expired");
    }

    /** PuTryUnlockItem (the client saw a lock date pass, K 0x6dcf2f) and each zone ack (why null): due locks end (kind 7 entries). */
    static void unlockItems(GameSession s, String why) {
        List<byte[]> ents = new ArrayList<>();
        List<Integer> done = s.player().inventory().unlockDue(java.time.LocalDateTime.now(), ents);
        if (done.isEmpty()) {
            if (why != null) {
                s.log(why + ": no lock past its date");
            }
            return;
        }
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), "gen(" + (why == null ? "zone ack" : why) + ": unlocked slots " + done + ")");
        s.save("item unlocked");
    }

    /**
     * PuTryExpireItem (empty body: the client saw an item date pass, K message 0x1de77508) and each zone ack (why null,
     * logged only when something went): every stack
     * whose expiry date (record flag 0x10) is due leaves the bags in one PdStatArchive inventory block (answer form
     * LIKELY: the original reply is not captured).
     */
    static void expireItems(GameSession s, String why) {
        List<byte[]> ents = new ArrayList<>();
        List<long[]> gone = s.player().inventory().removeExpired(java.time.LocalDateTime.now(), ents);
        if (gone.isEmpty()) {
            if (why != null) {
                s.log(why + ": no item past its expiry date");
            }
            return;
        }
        StringBuilder sb = new StringBuilder();
        gone.forEach(g -> sb.append(' ').append(g[1]).append(" x").append(g[2]).append(" @").append(g[0]));
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), "gen(" + (why == null ? "zone ack" : why) + ": expired" + sb + ")");
        s.save("items expired");
    }

    /** item script actions handed to the reactor engine (Reactors.action). */
    static final java.util.Set<String> ITEM_WORLD_ACTIONS = java.util.Set.of("PiReactorCall", "PiReactorSpawn", "PiMonsterSpawn",
            "PiMonsterAwake", "PiZoneEffect", "PiNpcSpawn", "PiBookOpen", "PiUiOpen", "PiNotice");

    /**
     * 칭호 부여 주문서 (ItemClass 103, WORK.md 4.107): b63 = the TitleTable id, b64 = f32 days (-1 / none = permanent; 14.0 for
     * 'Keyboard warrior'). The title comes with PdTitleAcquired carrying its end date; an owned permanent title refuses
     * (T3 refused-use form), an owned timed one gets the new end.
     */
    void titleScroll(GameSession s, int slot, long item) {
        titleScroll(s, slot, item, false);
    }

    /** func = the K client sent PuInvenUseFuncItem (K 2026-11-02: title scrolls come this way, no Pr answer awaited). */
    void titleScroll(GameSession s, int slot, long item, boolean func) {
        com.fasterxml.jackson.databind.JsonNode r = s.data().items().kRow(item);
        long title = r != null && Json.isInt(r.get("b63")) ? Json.asLong(r.get("b63")) : 0;
        float days = r != null && Json.isInt(r.get("b64")) ? Float.intBitsToFloat((int) Json.asLong(r.get("b64"))) : -1f;
        PlayerCharacter pc = pc(s);
        if (title == 0 || pc.ownsTitle(title) && pc.titleExpire(title) == null) {
            if (func) {
                s.log("title scroll " + item + " refused: " + (title == 0 ? "no title id" : "title " + title + " owned"));
                return;
            }
            s.send("PrInvenUse", PacketWriter.message("PrInvenUse").u8(0).u32(slot).u8(1).zeros(16).toBytes(),
                    "gen(title scroll " + item + " refused: " + (title == 0 ? "no title id" : "title " + title + " owned") + ", T3 form)");
            return;
        }
        Integer end = days > 0 ? dev.everplanet.server.item.ItemRecord.packDate(java.time.LocalDateTime.now().plusSeconds((long) (days * 86400))) : null;
        pc.acquireTitle(title, end);
        if (func) {
            s.send("PdStatArchive", StatArchive.inventory(s.playerId(), pc.inventory().remove(slot, 1).entries()), "gen(title scroll " + item + " slot " + slot + " -1)");
        } else {
            s.send("PrInvenUse", GameMessages.invenUse(slot, pc.inventory().remove(slot, 1).entries()), "gen(title scroll " + item + " used)");
        }
        s.send("PdTitleAcquired", GameMessages.titleAcquired(title, end), "gen(title " + title + " from scroll " + item + (end == null ? ", permanent" : ", " + days + " days") + ")");
        s.save("title scroll");
    }

    /** PuTryExpireTitle (the client saw a title end pass): PdTitleExpired with the titles whose end date passed. */
    void expireTitles(GameSession s) {
        List<Long> gone = pc(s).expireTitles(java.time.LocalDateTime.now());
        if (gone.isEmpty()) {
            s.log("PuTryExpireTitle: no title past its end");
            return;
        }
        s.send("PdTitleExpired", GameMessages.titleExpired(gone), "gen(titles expired " + gone + ")");
        s.save("title expiry");
    }

    static final String BAG_FULL_TEXT = "가방이 가득 찼습니다.";

    /**
     * PqInvenUse [slot] -> PrInvenUse (slot -1, given items) + PdQuestUpdateMission for PiQuestAchieve (T1-1 quest 20
     * rebuilt byte-identical). Use script = K ItemTable b32 first, T1 for items K lacks.
     */

    void use(GameSession s, byte[] body) {
        Integer slot = body.length >= 8 ? (int) new PacketReader(body, 4).u32() : null;
        Inventory inv = pc(s).inventory();
        Long item = slot == null ? null : inv.itemAt(slot);
        if (item == null) {
            s.log("PqInvenUse slot " + slot + ": empty in the session bags - not answered");
            return;
        }
        Integer cls = s.data().items().itemClass(item);
        if (cls != null && cls == 74) {
            expandCardBook(s, slot, item);
            return;
        }
        if (cls != null && cls >= 75 && cls <= 80) {
            expandBag(s, slot, item, cls == 80 ? Inventory.VAULT : 200 * (cls - 74));
            return;
        }
        if (cls != null && cls == 103) {
            titleScroll(s, slot, item);
            return;
        }
        ItemData.UseData use = s.data().items().use(item);
        List<JsonNode> acts = use == null ? List.of() : use.actions();
        String refusal = ItemScripts.check(s, acts);
        if (refusal != null) {
            // T3 form of a refused use: [u8 0][slot][u8 1][empty archive], the item stays (T3 3/3)
            s.send("PrInvenUse", PacketWriter.message("PrInvenUse").u8(0).u32(slot).u8(1).zeros(16).toBytes(),
                    "gen(item use slot " + slot + " item " + item + " refused: " + refusal + ", T3 form)");
            return;
        }
        // the gifts are rolled and tried on a copy of the bags first: a full bag lost the box and its content
        java.util.Map<JsonNode, List<long[]>> gifts = new java.util.IdentityHashMap<>();
        Inventory trial = inv.trial();
        Long full = null;
        for (JsonNode a : acts) {
            String name = Json.action(a);
            JsonNode v = Json.values(a);
            int b = Reactors.argBase(v);
            List<long[]> g = List.of();
            if ("PiRandomItemGive".equals(name)) {
                g = RandomItems.gives(v, s.rng());
            } else if ("PiItemGive".equals(name) && v.size() > b + 1 && Json.truthy(v.get(b))) {
                long n = Json.intOr(v.get(b + 1), 0);
                g = List.of(new long[] {Json.asLong(v.get(b)), n == 0 ? 1 : n});
            } else if ("PiItemTake".equals(name) && v.size() > b + 1) {
                trial.removeItem(Json.asLong(v.get(b)), (int) Math.max(1, Json.asLong(v.get(b + 1))));
            }
            gifts.put(a, g);
            full = full != null ? full : trial.addAll(g);
        }
        if (full != null) {
            s.send("PrInvenUse", PacketWriter.message("PrInvenUse").u8(0).u32(slot).u8(1).zeros(16).toBytes(),
                    "gen(item use slot " + slot + " item " + item + " refused: no bag room for " + full + ")");
            s.send("PdZoneEffect", GameMessages.zoneEffect(0, BAG_FULL_TEXT, ""), "gen(item use refusal text, localhost)");
            return;
        }
        List<byte[]> ents = new ArrayList<>();
        List<long[]> missions = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<JsonNode> world = new ArrayList<>();
        List<JsonNode> after = new ArrayList<>();
        for (JsonNode a : acts) {
            String name = Json.action(a);
            JsonNode v = Json.values(a);
            int b = Reactors.argBase(v);
            if ("PiQuestAchieve".equals(name) && v.size() > b + 2) {
                long q = Json.asLong(v.get(b + 1));
                long idx = Json.asLong(v.get(b + 2));
                if (pc(s).quests().isActive(q)) {
                    missions.add(new long[] {q, idx});
                } else {
                    skipped.add(name + "(quest " + q + " not active)");
                }
            } else if ("PiRandomItemGive".equals(name) || "PiItemGive".equals(name) && v.size() > b + 1 && Json.truthy(v.get(b))) {
                for (long[] g : gifts.get(a)) {
                    ents.addAll(inv.add(g[0], (int) g[1]).entries());
                }
            } else if ("PiItemTake".equals(name) && v.size() > b + 1) {
                ents.addAll(inv.removeItem(Json.asLong(v.get(b)), (int) Math.max(1, Json.asLong(v.get(b + 1)))));
            } else if ("PiRandomMoneyGive".equals(name)) {
                long m = ItemScripts.randomMoney(v, s.rng());
                if (m > 0) {
                    ents.add(inv.moneyDelta(m));
                }
            } else if ("PiPlanetCommand".equals(name) && v.size() > b && v.get(b).isTextual()) {
                String why = s.planets().itemCommand(v.get(b).asText(), v.size() > b + 1 ? Json.asLong(v.get(b + 1)) : 0);
                if (why != null) {
                    s.send("PrInvenUse", PacketWriter.message("PrInvenUse").u8(0).u32(slot).u8(1).zeros(16).toBytes(),
                            "gen(item use slot " + slot + " item " + item + " refused: " + why + ", T3 form)");
                    return;
                }
            } else if (ITEM_WORLD_ACTIONS.contains(name)) {
                world.add(a);
            } else if (ItemScripts.AFTER.contains(name)) {
                after.add(a);
            } else if (!ItemScripts.CHECKS.contains(name)) {
                skipped.add(name);
            }
        }
        List<byte[]> all = new ArrayList<>(s.data().items().reusable(item) ? List.of() : inv.remove(slot, 1).entries());
        all.addAll(ents);
        s.send("PrInvenUse", GameMessages.invenUse(slot, all), "gen(item use slot " + slot + " item " + item + ")");
        // reactor / monster scripts of quest items run through the reactor engine after the answer (T1 231005600:
        // PrInvenUse, then the called reactor's change + its monster, then PdReactorSpawn)
        for (JsonNode a : world) {
            s.reactors().action(null, a);
        }
        for (JsonNode a : after) {
            ItemScripts.apply(s, a);
        }
        AchievementHandlers.itemConsumed(s, item);
        for (long[] m : missions) {
            long q = m[0];
            int idx = (int) m[1];
            var ms = s.services().quests().missions(q);
            int need = idx < ms.size() && ms.get(idx).count() > 0 ? ms.get(idx).count() : 1;
            int cnt = pc(s).quests().count(q, idx);
            if (cnt >= 0 && cnt < need) {
                pc(s).quests().setCount(q, idx, cnt + 1);
                s.send("PdQuestUpdateMission", GameMessages.questUpdateMission(q, idx, cnt, cnt + 1),
                        String.format("gen(quest %d mission %d %d/%d by item %d)", q, idx, cnt + 1, need, item));
            }
        }
        if (!skipped.isEmpty()) {
            s.log("item " + item + " use actions not generated (packets UNKNOWN / not applicable): " + skipped);
        }
        for (byte[] e : ents) {
            if (e[0] == 3) {
                s.loot().acquired(new PacketReader(e, 4).u32());
            }
        }
        s.mark("ITEM_USE");
    }

    /**
     * monster card book slot tickets (ItemClass 74: 253260001 .. 3, b63 step 1 / 2 / 3 -> 30 / 35 / 40 slots, each step
     * once and in order - item text; the K client says 'CannotExpandCardInvenByStep' itself). Answer: PrInvenUse with the
     * ticket -1, then the card book slot count (element 5 kind 0) in a PdStatArchive (GUESS: no capture).
     */
    private void expandCardBook(GameSession s, int slot, long item) {
        Integer step = s.data().items().iParam(item);
        var book = pc(s).cardBook();
        int want = step == null ? 0 : dev.everplanet.server.character.CardBook.BASE_SLOTS + 5 * step;
        int need = want - 5;
        if (step == null || book.capacity() != need) {
            s.send("PrInvenUse", PacketWriter.message("PrInvenUse").u8(0).u32(slot).u8(1).zeros(16).toBytes(),
                    "gen(card slot ticket " + item + " step " + step + " refused: book has " + book.capacity() + ", the step needs " + need + ")");
            return;
        }
        book.setCapacity(want);
        s.send("PrInvenUse", GameMessages.invenUse(slot, pc(s).inventory().remove(slot, 1).entries()), "gen(card slot ticket " + item + " -1)");
        s.send("PdStatArchive", StatArchive.cardBookBlock(PacketWriter.message("PdStatArchive"), null, List.of(StatArchive.cardSetting(0, want)), s.playerId()).toBytes(),
                "gen(card book slots " + need + " -> " + want + ")");
        AchievementHandlers.itemConsumed(s, item);
        s.save("card slots");
    }

    /**
     * the bag expansion tickets 253030001 .. 005 (ItemClass 75 expandBagEquip .. 79 expandBagEtc = tabs 200 .. 1000) and
     * the vault ticket 253030006 (80 expandBank, T3 '금고 기본 24, 확장권 → 60'):
     * one ticket = + ItemTable b63 (6) slots, at most 60 a tab (item text; T3 #298 '1개 소모 후 해당 탭 +6칸(최대 60)').
     * PrInvenUse [ticket -1][entry kind 8 [2][tab][6]] (the kind 8 form from the K reader; the answer of the original
     * server UNKNOWN). Full tab: the T3 refusal form [u8 0][slot][u8 1][empty].
     */
    private void expandBag(GameSession s, int slot, long item, int bag) {
        Inventory inv = pc(s).inventory();
        int n = 6;                      // ItemTable b63 of all five tickets
        boolean vault = bag == Inventory.VAULT;
        if (!(vault ? inv.expandVault(n) : inv.expand(bag, n))) {
            s.send("PrInvenUse", PacketWriter.message("PrInvenUse").u8(0).u32(slot).u8(1).zeros(16).toBytes(),
                    "gen(bag expansion " + item + " refused: tab " + bag + " has " + (vault ? inv.vaultSize() : inv.bagSize(bag)) + " of " + Inventory.MAX_BAG_SLOTS + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>(inv.remove(slot, 1).entries());
        // kind 8 section 2 = a bag tab, 3 = the vault (K 0x48d890: the vault branch ignores the tab)
        ents.add(dev.everplanet.server.item.InventoryEntry.expand(vault ? 3 : 2, vault ? 0 : bag / 200 - 1, n));
        s.send("PrInvenUse", GameMessages.invenUse(slot, ents), "gen(" + (vault ? "vault" : "bag tab " + bag) + " +" + n + " -> "
                + (vault ? inv.vaultSize() : inv.bagSize(bag)) + " slots)");
        AchievementHandlers.itemConsumed(s, item);
        s.save("bag expansion");
    }

    /** PqShopBuy [npc][item][0][count][total] -> PrShopBuy [0][3][item][count] + entries; bags full -> T2 failure form. */
    void buy(GameSession s, byte[] body) {
        if (body.length < 24) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long npc = r.u32();
        long item = r.u32();
        r.u32();
        int count = (int) r.u32();
        long total = r.u32();
        Inventory inv = pc(s).inventory();
        if (total > inv.money()) {
            // PrShopBuy [u32 code] .. (K 0x7aaac0 shows the code's message): 18 notEnoughMoney - before, the money went negative
            s.send("PrShopBuy", PacketWriter.message("PrShopBuy").u32(ResultCodes.NOT_ENOUGH_MONEY).zeros(17).toBytes(),
                    "gen(shop buy " + item + " x" + count + " refused 18: money " + inv.money() + " < " + total + ")");
            return;
        }
        Inventory.AddResult ar = inv.add(item, count);
        if (ar.added() == 0) {
            s.send("PrShopBuy", PacketWriter.message("PrShopBuy").zeros(21).toBytes(), "gen(shop buy " + item + " x" + count + ": bags full -> T2 failure form)");
            return;
        }
        long price = count != 0 ? total * ar.added() / count : total;
        List<byte[]> ents = new ArrayList<>(ar.entries());
        ents.add(inv.moneyDelta(-price));
        s.send("PrShopBuy", GameMessages.shopBuy(item, ar.added(), ents), String.format("gen(shop buy %d x%d -%d, npc 0x%08X)", item, ar.added(), price, npc));
        s.loot().acquired(item);
        s.mark("SHOP_BUY");
    }

    void sell(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        int count = (int) r.u32();
        Inventory inv = pc(s).inventory();
        if (inv.locked(slot, java.time.LocalDateTime.now())) {
            s.send("PrShopSell", PacketWriter.message("PrShopSell").zeros(25).toBytes(), "gen(shop sell slot " + slot + " refused: item locked -> T2 failure form)");
            return;
        }
        Inventory.RemoveResult rr = inv.remove(slot, count);
        if (rr.item() == null) {
            s.send("PrShopSell", PacketWriter.message("PrShopSell").zeros(25).toBytes(), "gen(shop sell slot " + slot + " empty -> T2 failure form)");
            return;
        }
        long money = (long) (s.data().items().priceUnit(rr.item()) / 4) * rr.removed();
        inv.addRebuy(rr.item(), rr.removed());
        List<byte[]> ents = new ArrayList<>(rr.entries());
        ents.add(inv.moneyDelta(money));
        s.send("PrShopSell", GameMessages.shopSell(ents, rr.item(), rr.removed(), money), String.format("gen(shop sell slot %d %d x%d +%d)", slot, rr.item(), rr.removed(), money));
        s.loot().itemMissions(rr.item());
        s.mark("SHOP_SELL");
    }

    void rebuy(GameSession s, byte[] body) {
        int idx = body.length >= 8 ? (int) new PacketReader(body, 4).u32() : 0;
        Inventory inv = pc(s).inventory();
        long[] it = inv.rebuyAt(idx);
        if (it == null) {
            s.log("PqShopRebuy index " + idx + ": nothing sold - not answered");
            return;
        }
        if (inv.noRoomFor(List.of(it)) != null) {          // checked before the entry leaves the list
            int code = ResultCodes.invenFull(inv.bagFor(it[0]));
            s.send("PrShopRebuy", GameMessages.shopRebuyRefused(code), "gen(shop rebuy " + it[0] + " x" + it[1] + " refused " + code + ": no bag room)");
            return;
        }
        long money = (long) (s.data().items().priceUnit(it[0]) / 4) * it[1];
        if (money > inv.money()) {
            s.send("PrShopRebuy", GameMessages.shopRebuyRefused(ResultCodes.NOT_ENOUGH_MONEY),
                    "gen(shop rebuy " + it[0] + " x" + it[1] + " refused 18: " + money + " > " + inv.money() + ")");
            return;
        }
        inv.takeRebuy(idx);
        Inventory.AddResult ar = inv.add(it[0], (int) it[1]);     // everything fits (checked above)
        List<byte[]> ents = new ArrayList<>(ar.entries());
        ents.add(inv.moneyDelta(-money));
        s.send("PrShopRebuy", GameMessages.shopRebuy(it[0], ar.added(), ents), String.format("gen(shop rebuy %d x%d -%d)", it[0], ar.added(), money));
        s.loot().acquired(it[0]);
        s.mark("SHOP_REBUY");
    }

    /**
     * PqRepair [type][slot]: 4 = one slot (T1-4 [4][16]), 5 = all worn slots (LIKELY). PrRepair [0][kind 7 per slot +
     * kind 1 -cost] (T1-4 rebuilt byte-identical). Nothing to repair / type 6: PrRepair [1] = the T3 failure form.
     */
    void repair(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long kind = r.u32();
        int slot = (int) r.u32();
        List<Integer> slots;
        if (kind == 4) {
            slots = List.of(slot);
        } else if (kind == 5) {
            slots = IntStream.range(0, Equipment.WORN_SLOTS).boxed().toList();
        } else {
            s.send("PrRepair", REPAIR_FAILED, "gen(repair type " + kind + ": failure [1], T3 form)");
            return;
        }
        Inventory.RepairResult rr = pc(s).inventory().repair(slots, s.data().repairCost());
        rr.skipped().forEach(x -> s.log("PqRepair slot " + x + " not repaired"));
        if (rr.entries().isEmpty()) {
            s.send("PrRepair", REPAIR_FAILED, "gen(repair type " + kind + " slot " + slot + ": nothing to repair -> failure [1], T3 form)");
            return;
        }
        s.send("PrRepair", GameMessages.repair(rr.entries()), "gen(repair type " + kind + ": cost " + rr.total() + ")");
        AchievementHandlers.count(s, AchievementHandlers.REPAIR, 0, 1, false);       // T1 2026-09-30: PrRepair then the kind 41 updates
        s.mark("REPAIR");
    }

    /**
     * PqInvenMove [from][to][i32 n] -> PrInvenMove [0][kind 6 entry]. Refused: PrInvenMove [u32 code][empty block] - the K
     * handler 0x7bda80 shows the code's message (CONFIRMED): the equipment checks carry their codes (0x1b / 0x1c / 0x1d =
     * item_UseChaLevelIsLow / High / JobClassNotMeet of the code table), a split over the stack limit 157, others 1 (fail).
     */
    void move(GameSession s, byte[] body) {
        if (body.length < 16) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int from = (int) r.u32();
        int to = (int) r.u32();
        int n = r.i32();
        Inventory.MoveResult mr = pc(s).inventory().move(from, to, n, pc(s).level());
        if (mr.refusal() != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(0x([0-9a-f]+)\\)").matcher(mr.refusal());
            int code = m.find() ? Integer.parseInt(m.group(1), 16) : mr.refusal().contains("stack limit") ? ResultCodes.INVEN_MAX_STACK : ResultCodes.FAIL;
            s.send("PrInvenMove", StatArchive.inventoryBlock(PacketWriter.message("PrInvenMove").u32(code), List.of(), null).toBytes(),
                    "gen(PqInvenMove " + from + " -> " + to + " (n " + n + ") refused " + code + ": " + mr.refusal() + ")");
            return;
        }
        Inventory inv0 = pc(s).inventory();
        for (int slot : new int[] {from, to}) {
            // '영웅급 장비 착용하기' [itemGradeEquip 4] / '유물 아이템 장착' [5]: the grade (preset grade, else b46) of what is worn now
            Long worn = inv0.slotKind(slot) == Equipment.SlotKind.WORN ? inv0.itemAt(slot) : null;
            if (worn != null) {
                byte[] rec = inv0.recordAt(slot);
                Long preset = rec == null ? null : dev.everplanet.server.item.ItemRecord.parse(rec).preset();
                Integer pg = preset == null ? null : s.data().items().presetGrade(preset);
                int grade = pg != null ? pg : s.data().items().grade(worn);
                for (int g = 2; g <= grade; g++) {
                    AchievementHandlers.count(s, AchievementHandlers.GRADE_EQUIP, g, 1, true);
                }
            }
        }
        List<byte[]> moveEnts = new ArrayList<>(mr.extra() == null ? List.of(mr.entry()) : List.of(mr.entry(), mr.extra()));
        // bindType 3 (bound when used): wearing it binds it - flags word bit 1 (K 0x4a7a30), after the move entry
        for (int slot : new int[] {from, to}) {
            Long worn = inv0.slotKind(slot) == Equipment.SlotKind.WORN ? inv0.itemAt(slot) : null;
            byte[] rec = worn == null ? null : inv0.recordAt(slot);
            if (worn != null && s.data().items().bindType(worn) == dev.everplanet.server.item.ItemData.BIND_ON_USE
                    && (rec == null || (dev.everplanet.server.item.ItemRecord.flagsWord(rec) & dev.everplanet.server.item.ItemRecord.FLAG_BOUND) == 0)) {
                byte[] e = inv0.updateFlags(slot, w -> w | dev.everplanet.server.item.ItemRecord.FLAG_BOUND);
                if (e != null) {
                    moveEnts.add(e);
                    s.log("item " + worn + " @" + slot + " bound when worn (bindType 3)");
                }
            }
        }
        s.send("PrInvenMove", GameMessages.invenMove(moveEnts), String.format("gen(move %d %d -> %d%s, n %d)", mr.itemFrom(), from, to,
                mr.itemTo() != 0 ? " (swap with " + mr.itemTo() + ")" : "", n));
        s.mark("INVEN_MOVE");
    }

    /**
     * PqInvenRemove [slot][i32 n] (n -1 = whole slot) -> PrInvenRemove [u8 1][inventory] (T1 handler 0xaabb80 shows
     * 'invenRemoveFailed' when the first byte is 0). Worn slots refused.
     */
    void remove(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        int n = r.i32();
        Inventory inv = pc(s).inventory();
        if (inv.slotKind(slot) == Equipment.SlotKind.WORN) {
            s.log("PqInvenRemove slot " + slot + ": worn slot - not answered");
            return;
        }
        if (inv.itemAt(slot) == null) {
            s.log("PqInvenRemove slot " + slot + ": empty - not answered");
            return;
        }
        if (inv.locked(slot, java.time.LocalDateTime.now())) {
            // first byte 0 = the client's 'invenRemoveFailed' (T1 0xaabb80; ItemLock.invenRemoveFailed text)
            s.send("PrInvenRemove", StatArchive.inventoryBlock(PacketWriter.message("PrInvenRemove").u8(0), List.of(), null).toBytes(),
                    "gen(delete slot " + slot + " refused: item locked)");
            return;
        }
        Inventory.RemoveResult rr = inv.remove(slot, n < 0 ? inv.countAt(slot) : n);
        s.send("PrInvenRemove", StatArchive.inventoryBlock(PacketWriter.message("PrInvenRemove").u8(1), rr.entries(), null).toBytes(),
                "gen(delete slot " + slot + " item " + rr.item() + " x" + rr.removed() + ")");
        s.save("item delete");
    }

    /**
     * PqInvenSort [u8 1 + 3 B][i32 tab][u8 action + 3 B] (T3: action 1 = merge, 0 = sort) -> PrInvenSort
     * [u32 0][15 B mask][u8 0][n][(from, to) x n][u32 1][u32 tab] (T3 16/16, the block always empty).
     * Sort: the pair list (T3 form, CONFIRMED accepted by the K based T3 client). Merge with partial stacks to combine:
     * T3 never merged anything, so the counts go through the inventory block like the Python reference (remove all +
     * set sorted, n = 0) - GUESS, verify on T3 with two partial stacks. Tab outside 0..5: every tab, Python form.
     */
    void sort(GameSession s, byte[] body) {
        int tab = body.length >= 12 ? new PacketReader(body, 8).i32() : -1;
        boolean merge = body.length >= 13 && body[12] == 1;
        var inv = pc(s).inventory();
        if (tab >= 0 && tab < 6 && !(merge && inv.mergeable(200 * (tab + 1)))) {
            List<Inventory.Move> moves = inv.sortMoves(200 * (tab + 1));
            List<int[]> pairs = moves.stream().map(m -> new int[] {m.from(), m.to()}).toList();
            s.send("PrInvenSort", GameMessages.invenSortMoves(pairs, tab), "gen(inventory sort tab " + tab + ": " + moves.size() + " moves, T3 form)");
            s.save("inventory sort");
            return;
        }
        List<Integer> tabs = tab < 0 || tab >= 6 ? List.of(0, 1, 2, 3, 4, 5) : List.of(tab);
        List<byte[]> ents = new ArrayList<>();
        for (int k : tabs) {
            ents.addAll(inv.sortBag(200 * (k + 1)));
        }
        PacketWriter w = StatArchive.inventoryBlock(PacketWriter.message("PrInvenSort").u32(0), ents, null).u32(0).u32(1).u32(Math.max(tab, 0));
        s.send("PrInvenSort", w.toBytes(), "gen(inventory " + (merge ? "merge" : "sort") + " tab " + tab + ": " + ents.size() + " entries, block form (GUESS))");
        s.save("inventory sort");
    }

    /**
     * PqInvenUseAttrCapsule [slot] (속성 캡슐, e.g. 폴로의 장난감): only the T3 FAILURE answer is known (2/2):
     * PrInvenUseAttrCapsule 29 B [u32 1][u32 item][u8 0][15 B zero mask][u8 0]. The success form is UNKNOWN (no capture)
     * -> the item stays; test on T2 / K with a real capsule before generating an opening.
     */
    void attrCapsule(GameSession s, byte[] body) {
        int slot = body.length >= 8 ? (int) new PacketReader(body, 4).u32() : -1;
        Long item = slot < 0 ? null : pc(s).inventory().itemAt(slot);
        s.send("PrInvenUseAttrCapsule", PacketWriter.message("PrInvenUseAttrCapsule").u32(1).u32(item == null ? 0 : item).u8(0).zeros(15).u8(0).toBytes(),
                "gen(attribute capsule slot " + slot + " item " + item + ": failure [1], T3 form - success form UNKNOWN)");
    }

    /** vehicle capsule (ItemClass 93) -> slot -1 + PdVehicleAcquired (the client's own id rule); others: captured replay. */
    void funcItem(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long item = r.u32();
        Inventory inv = pc(s).inventory();
        Long inSlot = inv.itemAt(slot);
        Integer cls = inSlot != null && inSlot == item ? s.data().items().itemClass(item) : null;
        if (cls != null && cls == 103) {
            titleScroll(s, slot, item, true);
            return;
        }
        Long vid = inSlot != null && inSlot == item ? s.data().items().vehicleForCapsule(item) : null;
        if (vid == null || !s.data().items().vehicles().containsKey(vid)) {
            NpcHandlers.replayAll(s, "func_item", body, "FUNC_ITEM");
            return;
        }
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), inv.remove(slot, 1).entries()), "gen(capsule " + item + " slot " + slot + " -1)");
        AchievementHandlers.itemConsumed(s, item);
        // b63 days from now, or added to a running date of the same vehicle (K shows 'extendedVehicle_s')
        Integer days = s.data().items().vehicleDays(item);
        Integer exp = null;
        if (days != null) {
            Integer cur = pc(s).ownsVehicle(vid) ? pc(s).vehicleExpire(vid) : null;
            java.time.LocalDateTime now = java.time.LocalDateTime.now();
            java.time.LocalDateTime from = cur == null || !pc(s).ownsVehicle(vid) ? now : dev.everplanet.server.item.ItemRecord.unpackDate(cur);
            exp = dev.everplanet.server.item.ItemRecord.packDate((from.isBefore(now) ? now : from).plusDays(days));
        }
        boolean forever = pc(s).ownsVehicle(vid) && pc(s).vehicleExpire(vid) == null;
        if (!forever) {
            pc(s).setVehicleExpire(vid, exp);
        }
        Integer sent = forever ? null : exp;
        s.send("PdVehicleAcquired", GameMessages.vehicleAcquired(vid, sent), "gen(vehicle " + vid + " from capsule " + item
                + (sent == null ? ", no end" : " until " + dev.everplanet.server.item.ItemRecord.unpackDate(sent)) + ")");
        pc(s).addVehicle(vid);
        s.mark("FUNC_ITEM");
    }

    /**
     * PqSchoolSkillLearn [skill] -> the next level bounded by SkillTable b17 (max level; required character level LIKELY,
     * logged not enforced), used skill points + cost. PrSchoolSkillLearn rebuilt byte-identical (T1-1 x3, T1-4 x1).
     */
    void learn(GameSession s, byte[] body) {
        Long skill = body.length >= 8 ? new PacketReader(body, 4).u32() : null;
        Progression.SkillRule rule = skill == null ? null : s.data().progression().skillRule(skill);
        if (rule == null) {
            // K 0x7ab390 applies nothing when the code is not 0 (no message, no waiting state): a plain refusal
            s.send("PrSchoolSkillLearn", PacketWriter.message("PrSchoolSkillLearn").u32(1).zeros(16).toBytes(),
                    "gen(skill " + skill + " learn refused: not in SkillTable)");
            return;
        }
        PlayerCharacter pc = pc(s);
        int cur = pc.skillLevel(skill);
        int next = cur + 1;
        if (next > rule.maxLevel()) {
            // K 0x7ab390 applies nothing when the code is not 0 (no message, no waiting state): a plain refusal
            s.send("PrSchoolSkillLearn", PacketWriter.message("PrSchoolSkillLearn").u32(1).zeros(16).toBytes(),
                    "gen(skill " + skill + " learn refused: already at max level " + rule.maxLevel() + ")");
            return;
        }
        Integer req = next - 1 < rule.requiredLevels().size() ? rule.requiredLevels().get(next - 1) : null;
        if (req != null && req != 0 && pc.level() < req) {
            s.log("PqSchoolSkillLearn " + skill + " L" + next + ": SkillTable b17 v[2]=" + req + " > character L" + pc.level() + " (LIKELY req level; not enforced)");
        }
        int used;
        synchronized (pc) {
            pc.setSkillLevel(skill, next);
            pc.addUsedSkillPoints(rule.cost());
            used = pc.usedSkillPoints();
        }
        s.send("PrSchoolSkillLearn", GameMessages.schoolSkillLearn(skill, next, used),
                String.format("gen(skill %d L%d -> L%d / max %d, used SP %d)", skill, cur, next, rule.maxLevel(), used));
        s.mark("SKILL_LEARN");
    }
}
