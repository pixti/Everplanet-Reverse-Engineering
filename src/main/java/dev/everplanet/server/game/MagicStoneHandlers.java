package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.item.MagicStoneData;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.util.ArrayList;
import java.util.List;

/**
 * 마석 (magic stones) on overlay items (WORK.md 4.101; K static analysis, no capture). Stones are ItemClass 72 items
 * 2061 0GG T P: grade (b47), color T 1..4 (적 / 황 / 녹 / 청: b50 stat 74 / 75 / 76 / 77), part mask b63 (2 모자, 4 상의,
 * 8 하의, 16 장갑, 32 신발, 192 무기 = 1 << the overlay's class part, {@link #CLASS_PART}). An attached stone is a socket entry of the
 * overlay record (equipment object sub 0x40, {@link ItemRecord#withMagicStone}).
 * <pre>
 * PqMagicStoneAttach    [u32 overlay slot][u32 n][n x (u8 0, u32 stone slot)] (K 0x909f10 / writer 0x619700) -> PrMagicStoneAttach [code][archive]
 * PqMagicStoneUpgrade   [u32 stone slot]  -> PrMagicStoneUpgrade [code][u32 result 627 up / 628 same / 629 down / 630 break][u32 stone slot][archive]
 *                       (K reader 0x61b760, result window 0x90f330: 'Succeed' when up, else 'Fail', the stone shown from its slot)
 * PqDecomposeMagicStone [u32 stone slot]  -> PrDecomposeMagicStone [code][item record of the dust][archive] (K reader 0x614080)
 * PqMagicStoneMove      [u32 mover slot][u32 from overlay][u32 to overlay] (K 0x90cb35) -> PrMagicStoneMove [code][archive]
 * </pre>
 * Codes (K result table): 574 CannotAttach, 575 NotMagicStone, 577 SocketNotEnough, 578 StoneTypeNotMatch, 624 upgrade
 * Invalid, 632 InvenFull, 633 NoRequirement. Rates and counts: GameConstDbLocal MagicStoneUpgrade / DecomposeMagicStone.
 */
public final class MagicStoneHandlers {

    static final int OVERLAY_INVEN_NOT_ENOUGH = 494;
    static final int OVERLAY_ACQUIRE = 495;
    static final int OVERLAY_NON_DECOMPOSABLE = 496;
    static final int OVERLAY_CANNOT_EXPIRE_SET = 497;
    static final int CANNOT_ATTACH = 574;
    static final int NOT_MAGIC_STONE = 575;
    static final int SOCKET_NOT_ENOUGH = 577;
    static final int STONE_TYPE_NOT_MATCH = 578;
    static final int UPGRADE_INVALID = 624;
    static final int UPGRADE_UP = 627;
    static final int UPGRADE_SAME = 628;
    static final int UPGRADE_DOWN = 629;
    static final int UPGRADE_BREAK = 630;
    static final int UPGRADE_NO_REQUIREMENT = 633;
    static final int ITEM_CLASS_MAGIC_STONE = 72;
    static final int ITEM_CLASS_STONE_MOVER = 119;

    public void register(MessageDispatcher d) {
        d.register("PqMagicStoneAttach", (c, b) -> attach(c.game(), b))
                .register("PqMagicStoneUpgrade", (c, b) -> upgrade(c.game(), b))
                .register("PqDecomposeMagicStone", (c, b) -> decompose(c.game(), b))
                .register("PqMagicStoneMove", (c, b) -> move(c.game(), b))
                .register("PqDecomposeOverlayItem", (c, b) -> decomposeOverlay(c.game(), b));
    }

    private static PacketWriter answer(String cls, int code, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message(cls).u32(code), entries, null);
    }

    private static void refuse(GameSession s, String cls, int code, int slot, String why) {
        // PrMagicStoneUpgrade has [u32 result][u32 slot] and PrDecomposeMagicStone an item record before the archive (K readers
        // 0x61b760 / 0x614080): both refusals were too short for the reader before 4.119
        PacketWriter w = PacketWriter.message(cls).u32(code);
        if ("PrMagicStoneUpgrade".equals(cls)) {
            w.u32(0).u32(slot);
        } else if ("PrDecomposeMagicStone".equals(cls)) {
            w.u8(0);
        }
        s.send(cls, StatArchive.inventoryBlock(w, List.of(), null).toBytes(), "gen(" + cls + " refused " + code + ": " + why + ")");
    }

    static boolean isStone(GameSession s, Long item) {
        Integer c = item == null ? null : s.data().items().itemClass(item);
        return c != null && c == ITEM_CLASS_MAGIC_STONE;
    }

    /**
     * equip part of an ItemClass (K 0x498820, run for classes 0..139 under Unicorn 2026-11-01): 1 모자, 2 상의, 3 하의, 4 장갑,
     * 5 신발, 6 / 7 = the two weapon hands, 8..10 others; the stone part mask b63 is 1 << the part (2 / 4 / 8 / 16 / 32 / 192).
     */
    static final java.util.Map<Integer, Integer> CLASS_PART = java.util.Map.ofEntries(
            java.util.Map.entry(16, 6), java.util.Map.entry(17, 7), java.util.Map.entry(18, 6), java.util.Map.entry(19, 6), java.util.Map.entry(20, 6),
            java.util.Map.entry(21, 7), java.util.Map.entry(22, 7), java.util.Map.entry(23, 6), java.util.Map.entry(24, 7), java.util.Map.entry(25, 7),
            java.util.Map.entry(26, 6), java.util.Map.entry(27, 6), java.util.Map.entry(28, 7), java.util.Map.entry(29, 6), java.util.Map.entry(30, 6),
            java.util.Map.entry(31, 7), java.util.Map.entry(32, 6), java.util.Map.entry(33, 6), java.util.Map.entry(34, 6), java.util.Map.entry(35, 8),
            java.util.Map.entry(36, 7), java.util.Map.entry(37, 7), java.util.Map.entry(38, 7), java.util.Map.entry(39, 9), java.util.Map.entry(40, 2),
            java.util.Map.entry(41, 2), java.util.Map.entry(42, 2), java.util.Map.entry(43, 3), java.util.Map.entry(44, 5), java.util.Map.entry(45, 1),
            java.util.Map.entry(47, 10), java.util.Map.entry(48, 4), java.util.Map.entry(57, 8));

    /** the overlay item's part bit (1 << its class part), 0 when it cannot take stones (no b24 socket / no part). */
    static int overlayPart(GameSession s, Long item) {
        JsonNode r = item == null ? null : s.data().items().kRow(item);
        Integer c = item == null ? null : s.data().items().itemClass(item);
        Integer part = c == null ? null : CLASS_PART.get(c);
        if (r == null || !Json.truthy(r.get("b24")) || part == null) {
            return 0;
        }
        return 1 << part;
    }

    static long stoneParts(GameSession s, long stone) {
        JsonNode r = s.data().items().kRow(stone);
        return r != null && Json.isInt(r.get("b63")) ? Json.asLong(r.get("b63")) : 0;
    }

    void attach(GameSession s, byte[] body) {
        if (body.length < 4 + 13) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        int n = (int) r.u32();
        r.u8();
        int stoneSlot = (int) r.u32();
        Inventory inv = s.player().inventory();
        List<byte[]> ents;
        long stone;
        synchronized (s.player()) {
            Long item = inv.itemAt(slot);
            Long st = inv.itemAt(stoneSlot);
            byte[] rec = inv.recordAt(slot);
            int part = overlayPart(s, item);
            int code = n != 1 || item == null || rec == null ? CANNOT_ATTACH : !isStone(s, st) ? NOT_MAGIC_STONE : part == 0 ? SOCKET_NOT_ENOUGH
                    : (stoneParts(s, st) & part) == 0 ? STONE_TYPE_NOT_MATCH : inv.locked(slot, java.time.LocalDateTime.now()) ? ResultCodes.INVEN_LOCKED : 0;
            if (code != 0) {
                refuse(s, "PrMagicStoneAttach", code, slot, "stone " + st + " @" + stoneSlot + " on " + item + " @" + slot);
                return;
            }
            stone = st;
            ents = new ArrayList<>(inv.remove(stoneSlot, 1).entries());
            byte[] after = ItemRecord.withMagicStone(rec, stone);
            inv.put(slot, item, 1, after);
            ents.add(InventoryEntry.update(slot, after));
        }
        s.send("PrMagicStoneAttach", answer("PrMagicStoneAttach", 0, ents).toBytes(), "gen(magic stone " + stone + " attached to slot " + slot + ")");
        s.save("magic stone attach");
    }

    void upgrade(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int slot = (int) new PacketReader(body, 4).u32();
        Inventory inv = s.player().inventory();
        MagicStoneData d = s.data().magicStones();
        List<byte[]> ents = new ArrayList<>();
        int result;
        long after;
        Long stone;
        synchronized (s.player()) {
            stone = inv.itemAt(slot);
            MagicStoneData.Upgrade u = stone == null ? null : d.upgrade(MagicStoneData.grade(stone));
            if (!isStone(s, stone) || u == null) {
                refuse(s, "PrMagicStoneUpgrade", UPGRADE_INVALID, slot, "slot " + slot + " item " + stone);
                return;
            }
            if (inv.countOf(u.requireItem()) < u.requireCount()) {
                refuse(s, "PrMagicStoneUpgrade", UPGRADE_NO_REQUIREMENT, slot, "needs " + u.requireCount() + " x " + u.requireItem());
                return;
            }
            double roll = s.rng().nextDouble();
            int grade = MagicStoneData.grade(stone);
            if (roll < u.up()) {
                result = UPGRADE_UP;
                after = MagicStoneData.withGrade(stone, grade + 1);
            } else if (roll < u.up() + u.same()) {
                result = UPGRADE_SAME;
                after = stone;
            } else if (roll < u.up() + u.same() + u.down()) {
                result = UPGRADE_DOWN;
                after = MagicStoneData.withGrade(stone, Math.max(1, grade - u.downLevels()));
            } else {
                result = UPGRADE_BREAK;
                after = stone;
            }
            if (s.data().items().itemClass(after) == null) {
                after = stone;
                result = UPGRADE_SAME;
            }
            // one stone of a stack changes: the others stay in the slot, the changed one goes to another (before 4.119 it
            // replaced the whole stack)
            boolean split = result != UPGRADE_BREAK && after != stone && inv.countAt(slot) > 1;
            if (split) {
                Inventory t = inv.trial();
                t.removeItem(u.requireItem(), u.requireCount());
                t.remove(slot, 1);
                if (t.addAll(List.of(new long[] {after, 1})) != null) {
                    refuse(s, "PrMagicStoneUpgrade", ResultCodes.invenFull(inv.bagFor(after)), slot, "no bag slot for " + after + " out of a stack");
                    return;
                }
            }
            ents.addAll(inv.removeItem(u.requireItem(), u.requireCount()));
            if (split) {
                ents.addAll(inv.remove(slot, 1).entries());
                ents.addAll(inv.add(after, 1).entries());
            } else if (result == UPGRADE_BREAK) {
                ents.addAll(inv.remove(slot, 1).entries());
            } else if (after != stone) {
                // the same slot keeps the stone (a remove + add crashed the K client: its upgrade window holds the slot)
                byte[] rec = ItemRecord.create(after, 1, 0);
                inv.put(slot, after, 1, rec);
                ents.add(InventoryEntry.update(slot, rec));
            }
        }
        // [u32 result][u32 the stone's bag slot]: the K window looks the slot up (0xa6d430 -> item, null = crash, K test
        // 2026-11-01 with the item id there) and keeps showing it; after a break the slot is empty
        s.send("PrMagicStoneUpgrade", StatArchive.inventoryBlock(PacketWriter.message("PrMagicStoneUpgrade").u32(0).u32(result).u32(slot), ents, null).toBytes(),
                "gen(magic stone upgrade " + stone + " @" + slot + " -> " + result + " " + after + ")");
        s.save("magic stone upgrade");
    }

    void decompose(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int slot = (int) new PacketReader(body, 4).u32();
        Inventory inv = s.player().inventory();
        MagicStoneData d = s.data().magicStones();
        List<byte[]> ents = new ArrayList<>();
        int n;
        Long stone;
        synchronized (s.player()) {
            stone = inv.itemAt(slot);
            if (!isStone(s, stone)) {
                refuse(s, "PrDecomposeMagicStone", NOT_MAGIC_STONE, slot, "slot " + slot + " item " + stone);
                return;
            }
            n = d.decomposeCount(s.rng());
            Inventory t = inv.trial();
            t.remove(slot, 1);
            if (t.addAll(List.of(new long[] {d.decomposeReward(), n})) != null) {
                refuse(s, "PrDecomposeMagicStone", ResultCodes.invenFull(inv.bagFor(d.decomposeReward())), slot, "no bag room for " + n + " x " + d.decomposeReward());
                return;
            }
            ents.addAll(inv.remove(slot, 1).entries());
            Inventory.AddResult a = inv.add(d.decomposeReward(), n);
            ents.addAll(a.entries());
            n = a.added();
        }
        byte[] reward = ItemRecord.create(d.decomposeReward(), Math.max(1, n), 0);
        s.send("PrDecomposeMagicStone", StatArchive.inventoryBlock(PacketWriter.message("PrDecomposeMagicStone").u32(0).bytes(reward), ents, null).toBytes(),
                "gen(magic stone " + stone + " decomposed -> " + n + " x " + d.decomposeReward() + ")");
        s.save("magic stone decompose");
    }

    /**
     * 치장 아이템 분해 (NPC service 26): PqDecomposeOverlayItem [u32 overlay slot] (writer 4 B) -> PrDecomposeOverlayItem
     * [code 495 on success][archive] (K handler 0x7add30 applies the archive, counts the stones / dust it added and
     * 0x850530 shows code 495 decomposeOverlay_AcquireMagicStone_dd with them, other codes as their own message). OverlayDecomposeConst: stone count (1), grade (OrderGroup 0 weights 0.86 / 0.22 /
     * 0.02), dust 4 / 5 / 6; refusals 496 NonDecomposable (no b24), 497 dated items (expireSetCheck), 494 bag. GUESS: the stone
     * color is random and its part is the overlay's (random 1..6 for parts without stones); an attached stone is lost.
     */
    void decomposeOverlay(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int slot = (int) new PacketReader(body, 4).u32();
        Inventory inv = s.player().inventory();
        MagicStoneData d = s.data().magicStones();
        MagicStoneData.OverlayDecompose od = d.overlayDecompose();
        List<byte[]> ents = new ArrayList<>();
        List<Long> stones = new ArrayList<>();
        int dust;
        Long item;
        synchronized (s.player()) {
            item = inv.itemAt(slot);
            int part = overlayPart(s, item);
            int code = item == null || !s.data().items().takesMagicStone(item) ? OVERLAY_NON_DECOMPOSABLE
                    : od.expireCheck() && inv.expireAt(slot) != null ? OVERLAY_CANNOT_EXPIRE_SET
                    : inv.locked(slot, java.time.LocalDateTime.now()) ? ResultCodes.INVEN_LOCKED : 0;
            if (code != 0) {
                refuse(s, "PrDecomposeOverlayItem", code, slot, "item " + item + " @" + slot);
                return;
            }
            int n = MagicStoneData.pick(od.stoneCounts(), s.rng());
            for (int i = 0; i < n; i++) {
                int p = part > 0 ? Integer.numberOfTrailingZeros(part) : 1 + s.rng().nextInt(6);
                long st = MagicStoneData.stone(Math.max(1, MagicStoneData.pick(od.grades(), s.rng())), 1 + s.rng().nextInt(4), Math.min(6, p));
                if (s.data().items().itemClass(st) != null) {
                    stones.add(st);
                }
            }
            dust = MagicStoneData.pick(od.dustCounts(), s.rng());
            List<long[]> give = new ArrayList<>();
            stones.forEach(st -> give.add(new long[] {st, 1}));
            give.add(new long[] {MagicStoneData.DUST, dust});
            Inventory t = inv.trial();
            t.remove(slot, 1);
            if (t.addAll(give) != null) {
                refuse(s, "PrDecomposeOverlayItem", OVERLAY_INVEN_NOT_ENOUGH, slot, "no bag room for stones " + stones + " + " + dust + " dust");
                return;
            }
            ents.addAll(inv.remove(slot, 1).entries());
            for (long st : stones) {
                ents.addAll(inv.add(st, 1).entries());
            }
            ents.addAll(inv.add(MagicStoneData.DUST, dust).entries());
        }
        // success = 495 decomposeOverlay_AcquireMagicStone_dd: K 0x850530 formats that code with the counts it took from the
        // archive (code 0 printed '[s:GameMsg.success]', K test 2026-11-01)
        s.send("PrDecomposeOverlayItem", answer("PrDecomposeOverlayItem", OVERLAY_ACQUIRE, ents).toBytes(),
                "gen(overlay " + item + " @" + slot + " decomposed -> stones " + stones + " + " + dust + " dust)");
        s.save("overlay decompose");
    }

    void move(GameSession s, byte[] body) {
        if (body.length < 16) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int moverSlot = (int) r.u32();
        int from = (int) r.u32();
        int to = (int) r.u32();
        Inventory inv = s.player().inventory();
        List<byte[]> ents = new ArrayList<>();
        Long stone;
        synchronized (s.player()) {
            Long mover = inv.itemAt(moverSlot);
            Integer mc = mover == null ? null : s.data().items().itemClass(mover);
            Long src = inv.itemAt(from);
            Long dst = inv.itemAt(to);
            byte[] srcRec = inv.recordAt(from);
            byte[] dstRec = inv.recordAt(to);
            stone = ItemRecord.magicStone(srcRec);
            int part = overlayPart(s, dst);
            int code = mc == null || mc != ITEM_CLASS_STONE_MOVER || src == null || dst == null || from == to ? CANNOT_ATTACH
                    : stone == null ? NOT_MAGIC_STONE : part == 0 || overlayPart(s, src) != part ? STONE_TYPE_NOT_MATCH : 0;
            if (code != 0) {
                refuse(s, "PrMagicStoneMove", code, from, "mover " + mover + " from " + src + " @" + from + " to " + dst + " @" + to + " stone " + stone);
                return;
            }
            ents.addAll(inv.remove(moverSlot, 1).entries());
            byte[] a = ItemRecord.withMagicStone(srcRec, 0);
            inv.put(from, src, 1, a);
            ents.add(InventoryEntry.update(from, a));
            // the target is bound (MagicStone.Move.startConfirm_dd)
            byte[] b = ItemRecord.withMagicStone(dstRec, stone);
            b = ItemRecord.withFlagsWord(b, ItemRecord.flagsWord(b) | ItemRecord.FLAG_BOUND);
            inv.put(to, dst, 1, b);
            ents.add(InventoryEntry.update(to, b));
        }
        s.send("PrMagicStoneMove", answer("PrMagicStoneMove", 0, ents).toBytes(), "gen(magic stone " + stone + " moved slot " + from + " -> " + to + ")");
        s.save("magic stone move");
    }
}
