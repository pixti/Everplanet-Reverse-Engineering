package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.item.Equipment;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Equipment scrolls (WORK.md 4.102; K static analysis, no capture). The K use-item switch 0x78ef61 (ItemClass - 99, table
 * 0x78f0d8) opens one window per class; each window sends an 8-byte request when its cast bar completes.
 * <pre>
 * PqEnchantItem    [u32 equipment slot][u32 scroll item id]  (K 0x86ffd1: slot of the equipment widget, the scroll = the item at window +0x60)
 *                  -> PrEnchantItem [u32 code][archive]       (K 0x7b5730 -> 0x8704a0: 0 'EnchantItem.success', else the code text)
 * PqEnhanceScroll  [u32 scroll slot][u32 equipment slot]     (K 0x878f9f - the order differs from enchant)
 *                  -> PrEnhanceScroll [u32 code][u32 equipment slot][archive] (K 0x7ae320 -> 0x8793c0: 1 = failure view)
 * PqIncreaseSafety [u32 equipment slot][u32 scroll item id]  (K 0x8f3332; the window is opened with the item id, 0x78efc6)
 *                  -> PrIncreaseSafety [u32 code][u32 equipment slot][archive] (K 0x7ae490 -> 0x8f1e30: 0 'IncreaseSafety.success')
 * PqGemSocketExtend [u32 equipment slot][u32 scroll item id] (K 0x8e3766) -> PrGemSocketExtend [u32 code][archive] (K 0x7b5560)
 * PqItemUnidentify [u32 equipment slot][u32 scroll slot]     (K 0x903413) -> PrItemUnidentify [u8 ok][u32 slot][archive] (K 0x7b5360)
 * PqExchangeItem   [u32 slot]                                 -> PrExchangeItem [u32 code][archive]
 * </pre>
 * Scroll data (K ItemTable): b37 = success probability x 2^20 (none = always), b63 = enchant part mask (1 << the equip part of
 * K 0x498820, as magic stones) / enhance scroll level gain, b50 = the enchant stats, b61 = 6 bytes, one per item grade:
 * the highest level (enhance scroll: current enhance level, safety scroll: safety count) it can be used up to, 0xff = not for
 * that grade. The scroll is used up whether the roll succeeds or not (the windows' 'warning' text).
 */
public final class ScrollHandlers {

    static final int ENCHANT_CANNOT = 588;
    static final int ENCHANT_FAIL = 589;
    static final int ENCHANT_PART_FAIL = 590;
    static final int ENCHANT_NO_SCROLL = 591;
    static final int ENCHANT_NOT_SCROLL = 592;
    static final int ENHANCE_SAFETY_FULL = 474;
    static final int SAFETY_NOT_AVAILABLE = 475;
    static final int SAFETY_FAILED = 476;
    static final int ENHANCE_LEVEL_LIMIT = 477;
    static final int ENHANCE_NOT_SCROLL = 479;
    static final int ENHANCE_SCROLL_LEVEL_EXCESS = 480;
    static final int SOCKET_CANNOT_EXTEND = 559;
    static final int SOCKET_ALREADY_EXTENDED = 560;
    static final int SOCKET_EXTEND_FAILED = 565;
    static final int SOCKET_NOT_IDENTIFIED = 571;
    static final int UNIDENTIFY_INVALID = 622;
    static final int UNIDENTIFY_NOT_BAG = 623;
    static final int EXCHANGE_NOT_AVAILABLE = 500;

    static final int CLASS_INCREASE_SAFETY = 99;
    static final int CLASS_GEM_SOCKET_EXTEND = 100;
    static final int CLASS_ENCHANT = 101;
    static final int CLASS_ENHANCE_SCROLL = 102;
    static final int CLASS_UNIDENTIFY = 105;
    static final int CLASS_OVERLAY_ENCHANT = 117;
    /** enhancement levels per grade (EnhanceConst has 20 LevelEntity rows). */
    static final int MAX_ENHANCE_LEVEL = 20;

    public void register(MessageDispatcher d) {
        d.register("PqEnchantItem", (c, b) -> enchant(c.game(), b))
                .register("PqEnhanceScroll", (c, b) -> enhanceScroll(c.game(), b))
                .register("PqIncreaseSafety", (c, b) -> increaseSafety(c.game(), b))
                .register("PqGemSocketExtend", (c, b) -> socketExtend(c.game(), b))
                .register("PqItemUnidentify", (c, b) -> unidentify(c.game(), b))
                .register("PqExchangeItem", (c, b) -> exchange(c.game(), b));
    }

    // ---- answers ------------------------------------------------------------------------------------------------------

    static byte[] codeAnswer(String cls, int code, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message(cls).u32(code), entries, null).toBytes();
    }

    static byte[] slotAnswer(String cls, int code, int slot, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message(cls).u32(code).u32(slot), entries, null).toBytes();
    }

    static byte[] unidentifyAnswer(boolean ok, int slot, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrItemUnidentify").u8(ok ? 1 : 0).u32(slot), entries, null).toBytes();
    }

    // ---- scroll data --------------------------------------------------------------------------------------------------

    /** b37 / 2^20, 1 when the scroll has no probability. */
    static double successProb(JsonNode row) {
        JsonNode p = row == null ? null : row.get("b37");
        return p != null && Json.isInt(p) ? Json.asLong(p) / (double) (1 << 20) : 1.0;
    }

    /** the b61 limit of an item grade (1..6), or null when the scroll has no b61 (no limit); 0xff = not usable. */
    static Integer gradeLimit(JsonNode row, int grade) {
        JsonNode v = row == null ? null : row.get("b61");
        if (v == null || !v.isTextual() || v.asText().length() < 12) {
            return null;
        }
        int i = Math.max(1, Math.min(6, grade)) - 1;
        return Integer.parseInt(v.asText().substring(2 * i, 2 * i + 2), 16);
    }

    static long longField(JsonNode row, String f) {
        JsonNode v = row == null ? null : row.get(f);
        return v != null && Json.isInt(v) ? Json.asLong(v) : 0;
    }

    /** the first unlocked bag slot holding {@code item}, or null. */
    static Integer slotOf(Inventory inv, long item) {
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<Integer, long[]> e : inv.snapshot().entrySet()) {
            if (e.getKey() >= Equipment.WORN_SLOTS && e.getValue()[0] == item && !inv.locked(e.getKey(), now)) {
                return e.getKey();
            }
        }
        return null;
    }

    /** the equip part bit of an item (1 << K part, see {@link MagicStoneHandlers#CLASS_PART}), 0 without a part. */
    static int partBit(GameSession s, long item) {
        Integer c = s.data().items().itemClass(item);
        Integer part = c == null ? null : MagicStoneHandlers.CLASS_PART.get(c);
        return part == null ? 0 : 1 << part;
    }

    private record Target(Inventory inv, long item, byte[] record) {
    }

    /** the equipment of a slot whose record layout can be edited, or null. */
    private static Target target(GameSession s, int slot) {
        Inventory inv = s.player().inventory();
        Long item = inv.itemAt(slot);
        byte[] rec = inv.recordAt(slot);
        if (item == null || rec == null || (rec[0] & 4) == 0 || !ItemRecord.editable(rec)) {
            return null;
        }
        return new Target(inv, item, rec);
    }

    // ---- 마법 부여 (enchant) -------------------------------------------------------------------------------------------

    /**
     * enchant: the equipment record gets sub 0x80 = the scroll item id (K: the tooltip and the window read the stats of
     * that scroll, b50). Scroll class 101 needs an equipment part in its b63 mask; class 117 (overlay option) needs an overlay.
     * A failed roll (b37) still uses the scroll: 589 with the scroll removal.
     */
    void enchant(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long scroll = r.u32();
        List<byte[]> ents = new ArrayList<>();
        String log;
        int code;
        synchronized (s.player()) {
            Inventory inv = s.player().inventory();
            Integer scrollSlot = slotOf(inv, scroll);
            Integer cls = s.data().items().itemClass(scroll);
            Long item = inv.itemAt(slot);
            byte[] rec = inv.recordAt(slot);
            if (scrollSlot == null) {
                code = ENCHANT_NO_SCROLL;
            } else if (cls == null || cls != CLASS_ENCHANT && cls != CLASS_OVERLAY_ENCHANT) {
                code = ENCHANT_NOT_SCROLL;
            } else if (item == null || inv.locked(slot, LocalDateTime.now())) {
                code = item == null ? ENCHANT_CANNOT : ResultCodes.INVEN_LOCKED;
            } else {
                boolean overlay = s.data().items().takesMagicStone(item) || isOverlay(s, item);
                if (cls == CLASS_OVERLAY_ENCHANT) {
                    code = overlay ? 0 : ENCHANT_CANNOT;
                } else {
                    code = s.data().items().maxDurability(item) <= 0 ? ENCHANT_CANNOT
                            : (longField(s.data().items().kRow(scroll), "b63") & partBit(s, item)) == 0 ? ENCHANT_PART_FAIL : 0;
                }
                if (code == 0 && rec != null && (rec[0] & 4) == 0) {
                    rec = ItemRecord.withEmptyObject(rec);
                }
                if (code == 0 && (rec == null || !ItemRecord.editable(rec))) {
                    code = ENCHANT_CANNOT;
                }
            }
            if (code != 0) {
                s.send("PrEnchantItem", codeAnswer("PrEnchantItem", code, List.of()),
                        "gen(enchant slot " + slot + " with " + scroll + " refused " + code + ")");
                return;
            }
            ents.addAll(inv.remove(scrollSlot, 1).entries());
            double p = successProb(s.data().items().kRow(scroll));
            if (s.rng().nextDouble() < p) {
                byte[] after = ItemRecord.withEnchantment(rec, scroll);
                inv.put(slot, item, 1, after);
                ents.add(InventoryEntry.update(slot, after));
                code = 0;
                log = "enchant " + item + " slot " + slot + " = scroll " + scroll + " (prob " + p + ")";
            } else {
                code = ENCHANT_FAIL;
                log = "enchant " + item + " slot " + slot + " failed (prob " + p + "), scroll " + scroll + " used";
            }
        }
        s.send("PrEnchantItem", codeAnswer("PrEnchantItem", code, ents), "gen(" + log + ")");
        s.save("enchant");
    }

    static boolean isOverlay(GameSession s, long item) {
        JsonNode r = s.data().items().kRow(item);
        return r != null && (Json.truthy(r.get("b19")) || Json.truthy(r.get("b24")));
    }

    // ---- 강화 주문서 (enhance scroll) ---------------------------------------------------------------------------------

    /**
     * enhance scroll: +b63 enhancement levels with probability b37 when the current level is at most b61[grade]
     * (0xff / over = 480). A failure leaves the item as it was (the window's 'warning': only the scroll is lost) and is
     * answered with code 1 (Lfail: the K window 0x8793c0 has its own view for it).
     */
    void enhanceScroll(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int scrollSlot = (int) r.u32();
        int slot = (int) r.u32();
        List<byte[]> ents = new ArrayList<>();
        int code;
        String log;
        synchronized (s.player()) {
            Inventory inv = s.player().inventory();
            Long scroll = inv.itemAt(scrollSlot);
            Integer cls = scroll == null ? null : s.data().items().itemClass(scroll);
            Target t = target(s, slot);
            JsonNode row = scroll == null ? null : s.data().items().kRow(scroll);
            int level = t == null ? 0 : ItemRecord.enhanceLevel(t.record());
            int gain = (int) Math.max(1, longField(row, "b63"));
            Integer limit = t == null ? null : gradeLimit(row, s.data().items().grade(t.item()));
            if (cls == null || cls != CLASS_ENHANCE_SCROLL) {
                code = ENHANCE_NOT_SCROLL;
            } else if (t == null || s.data().items().maxDurability(t.item()) <= 0) {
                code = CraftHandlers.ENHANCE_REFUSED;
            } else if (inv.locked(slot, LocalDateTime.now())) {
                code = ResultCodes.INVEN_LOCKED;
            } else if (limit != null && (limit == 0xff || level > limit)) {
                code = ENHANCE_SCROLL_LEVEL_EXCESS;
            } else if (level + gain > MAX_ENHANCE_LEVEL) {
                code = ENHANCE_LEVEL_LIMIT;
            } else {
                code = 0;
            }
            if (code != 0) {
                s.send("PrEnhanceScroll", slotAnswer("PrEnhanceScroll", code, slot, List.of()),
                        "gen(enhance scroll " + scroll + " on slot " + slot + " refused " + code + ")");
                return;
            }
            ents.addAll(inv.remove(scrollSlot, 1).entries());
            double p = successProb(row);
            if (s.rng().nextDouble() < p) {
                byte[] after = ItemRecord.withEnhanceLevel(t.record(), level + gain);
                inv.put(slot, t.item(), 1, after);
                ents.add(InventoryEntry.update(slot, after));
                AchievementHandlers.enhanced(s, level + gain);
                log = "enhance scroll " + scroll + ": " + t.item() + " L" + level + " -> " + (level + gain) + " (prob " + p + ")";
            } else {
                code = 1;
                log = "enhance scroll " + scroll + " failed on " + t.item() + " L" + level + " (prob " + p + "), item unchanged";
            }
        }
        s.send("PrEnhanceScroll", slotAnswer("PrEnhanceScroll", code, slot, ents), "gen(" + log + ")");
        s.save("enhance scroll");
    }

    // ---- 강화 실패 보호 횟수 증가 (increase safety) ---------------------------------------------------------------------

    /**
     * safety scroll: safety count +1 with probability b37, up to b61[grade] (474 SafetyFull at the limit, 0xff = 475).
     * Needs a revealed count (identified equipment: sub 0x10). Failure = 476 with the scroll used.
     */
    void increaseSafety(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long scroll = r.u32();
        List<byte[]> ents = new ArrayList<>();
        int code;
        String log;
        synchronized (s.player()) {
            Inventory inv = s.player().inventory();
            Integer scrollSlot = slotOf(inv, scroll);
            Integer cls = s.data().items().itemClass(scroll);
            Target t = target(s, slot);
            JsonNode row = s.data().items().kRow(scroll);
            int safety = t == null ? -1 : ItemRecord.safetyCount(t.record());
            Integer limit = t == null ? null : gradeLimit(row, s.data().items().grade(t.item()));
            if (scrollSlot == null || cls == null || cls != CLASS_INCREASE_SAFETY || t == null || safety < 0 || limit != null && limit == 0xff) {
                code = SAFETY_NOT_AVAILABLE;
            } else if (inv.locked(slot, LocalDateTime.now())) {
                code = ResultCodes.INVEN_LOCKED;
            } else if (limit != null && safety >= limit) {
                code = ENHANCE_SAFETY_FULL;
            } else {
                code = 0;
            }
            if (code != 0) {
                s.send("PrIncreaseSafety", slotAnswer("PrIncreaseSafety", code, slot, List.of()),
                        "gen(increase safety " + scroll + " on slot " + slot + " refused " + code + " (safety " + safety + ", limit " + limit + "))");
                return;
            }
            ents.addAll(inv.remove(scrollSlot, 1).entries());
            double p = successProb(row);
            if (s.rng().nextDouble() < p) {
                byte[] after = ItemRecord.withSafetyCount(t.record(), safety + 1);
                inv.put(slot, t.item(), 1, after);
                ents.add(InventoryEntry.update(slot, after));
                log = "increase safety " + t.item() + " " + safety + " -> " + (safety + 1) + " (prob " + p + ")";
            } else {
                code = SAFETY_FAILED;
                log = "increase safety failed on " + t.item() + " (prob " + p + "), scroll used";
            }
        }
        s.send("PrIncreaseSafety", slotAnswer("PrIncreaseSafety", code, slot, ents), "gen(" + log + ")");
        s.save("increase safety");
    }

    // ---- 보석 소켓 확장 (gem socket extension) -------------------------------------------------------------------------

    /**
     * one extra socket in the header bits 3-4 (counted by K 0x451f90), once (560). The K item table has no ItemClass 100
     * item, so this path only runs for a request built otherwise; probability b37, failure 565.
     */
    void socketExtend(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long scroll = r.u32();
        List<byte[]> ents = new ArrayList<>();
        int code;
        String log;
        synchronized (s.player()) {
            Inventory inv = s.player().inventory();
            Integer scrollSlot = slotOf(inv, scroll);
            Integer cls = s.data().items().itemClass(scroll);
            Target t = target(s, slot);
            ItemRecord.Sockets so = t == null ? null : ItemRecord.sockets(t.record());
            if (scrollSlot == null || cls == null || cls != CLASS_GEM_SOCKET_EXTEND || t == null) {
                code = SOCKET_CANNOT_EXTEND;
            } else if (so == null) {
                code = SOCKET_NOT_IDENTIFIED;
            } else if (so.extended() > 0) {
                code = SOCKET_ALREADY_EXTENDED;
            } else if (inv.locked(slot, LocalDateTime.now())) {
                code = ResultCodes.INVEN_LOCKED;
            } else {
                code = 0;
            }
            if (code != 0) {
                s.send("PrGemSocketExtend", codeAnswer("PrGemSocketExtend", code, List.of()),
                        "gen(socket extend " + scroll + " on slot " + slot + " refused " + code + ")");
                return;
            }
            ents.addAll(inv.remove(scrollSlot, 1).entries());
            double p = successProb(s.data().items().kRow(scroll));
            if (s.rng().nextDouble() < p) {
                byte[] after = ItemRecord.withSockets(t.record(), new ItemRecord.Sockets(so.header() + (1 << 3), so.gems()));
                inv.put(slot, t.item(), 1, after);
                ents.add(InventoryEntry.update(slot, after));
                log = "socket extend " + t.item() + ": " + so.capacity() + " -> " + (so.capacity() + 1);
            } else {
                code = SOCKET_EXTEND_FAILED;
                log = "socket extend failed on " + t.item() + " (prob " + p + ")";
            }
        }
        s.send("PrGemSocketExtend", codeAnswer("PrGemSocketExtend", code, ents), "gen(" + log + ")");
        s.save("socket extend");
    }

    // ---- 장비 판별 초기화 (unidentify) ----------------------------------------------------------------------------------

    /**
     * the identification is undone (sockets and safety count removed, the 'safety known' flag cleared) so the item can be
     * identified again. Refused for worn items (623) and for items without identification or with gems (622 - GUESS:
     * the text names only fixed / unidentified items, gems would otherwise vanish).
     */
    void unidentify(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        int scrollSlot = (int) r.u32();
        List<byte[]> ents = new ArrayList<>();
        synchronized (s.player()) {
            Inventory inv = s.player().inventory();
            Long scroll = inv.itemAt(scrollSlot);
            Integer cls = scroll == null ? null : s.data().items().itemClass(scroll);
            Target t = target(s, slot);
            ItemRecord.Sockets so = t == null ? null : ItemRecord.sockets(t.record());
            int code = slot < Equipment.WORN_SLOTS ? UNIDENTIFY_NOT_BAG
                    : cls == null || cls != CLASS_UNIDENTIFY || so == null || !so.gems().isEmpty() ? UNIDENTIFY_INVALID
                    : inv.locked(slot, LocalDateTime.now()) ? ResultCodes.INVEN_LOCKED : 0;
            if (code != 0) {
                s.send("PrItemUnidentify", unidentifyAnswer(false, slot, List.of()), "gen(unidentify slot " + slot + " refused " + code + ")");
                return;
            }
            byte[] after = ItemRecord.withoutIdentification(t.record());
            after = ItemRecord.withFlagsWord(after, ItemRecord.flagsWord(after) & ~ItemRecord.FLAG_SAFETY_KNOWN);
            ents.addAll(inv.remove(scrollSlot, 1).entries());
            inv.put(slot, t.item(), 1, after);
            ents.add(InventoryEntry.update(slot, after));
        }
        s.send("PrItemUnidentify", unidentifyAnswer(true, slot, ents), "gen(unidentify slot " + slot + ": sockets / safety removed)");
        s.save("unidentify");
    }

    // ---- 특별한 교환증 신청 (exchange) ----------------------------------------------------------------------------------

    /**
     * exchange for the 특별한 교환증: the K tooltip (0xa9205a) names item 205798863, which is not in the K item table - no
     * item can be exchanged, every request is answered 500 exchange_NotAvailableItem (without an answer the window waits).
     */
    void exchange(GameSession s, byte[] body) {
        int slot = body.length >= 8 ? (int) new PacketReader(body, 4).u32() : -1;
        s.send("PrExchangeItem", codeAnswer("PrExchangeItem", EXCHANGE_NOT_AVAILABLE, List.of()),
                "gen(exchange slot " + slot + " refused 500: the exchange ticket item is not in the K table)");
    }
}
