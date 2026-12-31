package dev.everplanet.server.item;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The character's slots (worn 0..29, bags 200.., bank 1400..) and money; every change returns the inventory entries
 * that tell the client the same change (Python reference: inventory.Inventory).
 *
 * <p>Bags (CONFIRMED by every captured slot number): 200 equipment, 400 consumable, 600 ingredient, 800 quest,
 * 1000 other. Stacking goes onto the first slot of the same item below its max stack, then the first free slot.
 *
 * <p>Thread safety: methods are {@code synchronized}. The game session changes the inventory on its own thread, but
 * saving and the admin channel read it from other threads; one monitor keeps slot and record changes atomic. Changes
 * that span several objects (money spent + item added) are atomic through the server-wide game lock (ActiveCharacter).
 */
public final class Inventory {

    /** one occupied slot. {@code record} = the exact record bytes when known (durability, serial ...), else null. */
    private static final class Stack {
        long item;
        int count;
        byte[] record;
        /** packed expiry date (ItemRecord.packDate, record flag 0x10), kept when the record is regenerated; null = none. */
        Integer expire;

        Stack(long item, int count, byte[] record) {
            this.item = item;
            this.count = count;
            this.record = record;
            this.expire = record == null ? null : ItemRecord.expiry(record);
        }

        Stack(long item, int count, byte[] record, Integer expire) {
            this(item, count, record);
            this.expire = expire;
        }

        /** changes the count; a marked record (bound, locked ... - ItemRecord.marked) follows it, a plain one is dropped. */
        void recount(int n) {
            count = n;
            record = n > 0 && ItemRecord.marked(record) ? ItemRecord.withCount(record, n) : null;
        }

        /** true when plain items with this expiry date may be added to the stack: the same date and no marks of its own. */
        boolean plainLike(Integer date) {
            return Objects.equals(expire, date) && !ItemRecord.marked(record);
        }
    }

    /** result of {@link #add}: entries for the client and how many were actually stored (0 = bags full). */
    public record AddResult(List<byte[]> entries, int added) {
    }

    /** result of {@link #remove}: the removed item (null = empty slot), count and entries. */
    public record RemoveResult(Long item, int removed, List<byte[]> entries) {
    }

    /** result of {@link #move}: the kind 6 entry (plus, rarely, a second one: the swapped-out equipment going to its own tab), the items, or the refusal. */
    public record MoveResult(byte[] entry, long itemFrom, long itemTo, String refusal, byte[] extra) {

        public MoveResult(byte[] entry, long itemFrom, long itemTo, String refusal) {
            this(entry, itemFrom, itemTo, refusal, null);
        }
    }

    /** result of {@link #repair}. */
    public record RepairResult(List<byte[]> entries, long total, List<String> skipped) {
    }

    /** a durability change of the death penalty. */
    public record DurabilityChange(int slot, long item, int before, int after, int max) {
    }

    private static final Map<Long, Integer> GROUP_BAG = Map.of(201L, 200, 203L, 400, 204L, 600, 205L, 600, 231L, 800);
    public static final int REBUY_MAX = 12;

    private final ItemData data;
    private final int bagSize;
    /** slots added by the bag expansion tickets: bag base (200 .. 1200) -> extra slots. */
    private final Map<Integer, Integer> extraSlots = new TreeMap<>();
    /** GameConstDb / ItemTable: a bag tab holds at most 60 slots (expandBag* tickets: + b63 = 6). */
    public static final int MAX_BAG_SLOTS = 60;
    private final TreeMap<Integer, Stack> slots = new TreeMap<>();
    private final List<long[]> rebuy = new ArrayList<>();
    private Integer job;
    private long money;

    public Inventory(ItemData data, int bagSize) {
        this.data = data;
        this.bagSize = bagSize;
    }

    /** from a save's {slot: record hex} map. Records without an item id are dropped (empty record "00"). */
    public static Inventory fromSave(ItemData data, int bagSize, Map<String, String> records, long money, Integer job) {
        Inventory inv = new Inventory(data, bagSize);
        inv.job = job;
        inv.money = money;
        HexFormat hex = HexFormat.of();
        records.forEach((k, h) -> {
            byte[] rec = hex.parseHex(h);
            ItemRecord r = ItemRecord.parse(rec);
            if (r.item() != null && r.item() != 0) {
                if ((rec[0] & 4) == 0 && r.end() != null && data.maxDurability(r.item()) <= 0 && data.takesMagicStone(r.item())) {
                    rec = ItemRecord.withEmptyObject(rec);        // saves from before 4.101: the stone socket needs the object
                } else if ((rec[0] & 4) == 0 && r.end() != null && r.count() == 1 && data.maxDurability(r.item()) > 0) {
                    // saves from before 4.118: K-only equipment was given out without its equipment object
                    rec = ItemRecord.withNewDurability(ItemRecord.withEmptyObject(rec), data.maxDurability(r.item()));
                }
                inv.slots.put(Integer.parseInt(k), new Stack(r.item(), r.count(), rec));
            }
        });
        return inv;
    }

    /**
     * {slot: record hex} for every occupied slot: the stored record, or one generated from (item, count). Generated
     * equipment records (durability) are kept from now on so later wear changes them.
     */
    public synchronized Map<String, String> saveRecords() {
        Map<String, String> out = new LinkedHashMap<>();
        HexFormat hex = HexFormat.of();
        slots.forEach((s, st) -> {
            byte[] rec = st.record;
            if (rec == null) {
                int max = data.maxDurability(st.item);
                rec = st.expire != null ? recordOf(st) : newRecord(st.item, st.count);
                if (max > 0 || data.takesMagicStone(st.item)) {
                    st.record = rec;
                }
            }
            out.put(Integer.toString(s), hex.formatHex(rec));
        });
        return out;
    }

    /** the base bag size (all tabs before the expansion tickets). */
    public int bagSize() {
        return bagSize;
    }

    /** the slots of one bag tab (base 200 / 400 / .. 1200): the base size + its expansion. */
    public synchronized int bagSize(int bag) {
        return bagSize + extraSlots.getOrDefault(bag, 0);
    }

    /** 'worn' / 'bag' / 'bank' / null for a slot with this character's tab sizes. */
    public Equipment.SlotKind slotKind(int slot) {
        if (slot >= VAULT && slot >= VAULT + vaultSize()) {
            return null;
        }
        return Equipment.slotKind(slot, slot >= 200 && slot < VAULT ? bagSize(slot / 200 * 200) : bagSize);
    }

    /** the vault (my planet safe, slots 1400..): 24 + its expansion tickets (253030006 expandBank, + 6 up to 60). */
    public static final int VAULT = 1400;
    public static final int VAULT_BASE = 24;

    public synchronized int vaultSize() {
        return VAULT_BASE + extraSlots.getOrDefault(VAULT, 0);
    }

    public synchronized boolean expandVault(int n) {
        if (n <= 0 || vaultSize() + n > MAX_BAG_SLOTS) {
            return false;
        }
        extraSlots.merge(VAULT, n, Integer::sum);
        return true;
    }

    public synchronized Map<Integer, Integer> extraSlots() {
        return new TreeMap<>(extraSlots);
    }

    public synchronized void setExtraSlots(Map<Integer, Integer> extra) {
        extraSlots.clear();
        if (extra != null) {
            extra.forEach((b, n) -> {
                if (n != null && n > 0) {
                    extraSlots.put(b, Math.min(n, MAX_BAG_SLOTS - (b == VAULT ? VAULT_BASE : bagSize)));
                }
            });
        }
    }

    /** a tab grows by n slots (bag expansion ticket); false when it would pass MAX_BAG_SLOTS. */
    public synchronized boolean expand(int bag, int n) {
        if (n <= 0 || bagSize(bag) + n > MAX_BAG_SLOTS) {
            return false;
        }
        extraSlots.merge(bag, n, Integer::sum);
        return true;
    }

    public synchronized long money() {
        return money;
    }

    public synchronized void setJob(Integer job) {
        this.job = job;
    }

    /**
     * money change like the client (0x44f479): a decrease below 0 -> 0, an increase overflowing -> 0x7fffffff.
     * Returns the kind 1 entry.
     */
    public synchronized byte[] moneyDelta(long delta) {
        long m = money + delta;
        money = (delta < 0 && m < 0) ? 0 : Math.min(m, 0x7fffffffL);
        return InventoryEntry.money(delta);
    }

    /** ItemClass 122 petHatchery (K ItemClass name table 0xe631d0). */
    public static final int ITEM_CLASS_PET_HATCHERY = 122;

    /** K 0x494ba0 jump tables 0x49545c (ItemClass - 2 -> tab 1 consume) and 0x4954e0 (ItemClass - 58 -> tab 2 material); the rest tab 4. */
    static final java.util.Set<Integer> K_CONSUME = java.util.Set.of(2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 74, 88, 89, 90, 91, 92, 93, 95,
            99, 100, 101, 102, 103, 104, 105, 110, 111, 115, 116, 118, 120, 124, 125);
    static final java.util.Set<Integer> K_MATERIAL = java.util.Set.of(58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 71, 72);

    /**
     * bag of an item by ItemClass b45 (CONFIRMED on every captured slot; class ranges LIKELY): 16-57 equipment 200,
     * 58-67 ingredients 600, 11-15 / 69-73 / 94 / 115 other 1000, the rest usable 400; no class -> by id group (T1 rule). Items of the K table follow
     * the K client's rule instead ({@link #K_CONSUME} / {@link #K_MATERIAL}, else other).
     * Cash items (K b23) go to the cash tab 1200 whatever their class (T3 7/7, equipment class 40 included). Class 94
     * vehicleExtender: the K vehicle window looks for feeds in the etc and cash tabs only (0x82ce39: tabs 5, and 4 when
     * the content flag is on) - LIKELY.
     */
    public int bagFor(long item) {
        if (data.cash(item)) {
            return 1200;
        }
        Integer c = data.itemClass(item);
        if (c == null) {
            long g = item / 1000000;
            return g == 203 ? 400 : GROUP_BAG.getOrDefault(g, 1000);
        }
        if (c >= 16 && c <= 57) {
            return 200;
        }
        if (data.kItemClass(item) != null) {
            // the K client's own rule (K 0x494ba0 -> item +0x134, WORK.md 4.99; T3 slots agree): an item put in another tab is not shown
            return K_CONSUME.contains(c) ? 400 : K_MATERIAL.contains(c) ? 600 : 1000;
        }
        if (c >= 58 && c <= 67) {
            return 600;
        }
        if ((c >= 11 && c <= 15) || (c >= 69 && c <= 73) || c == 94 || c == 115) {
            return 1000;
        }
        return 400;
    }

    /** true when {@link #add} can take all {@code n} of this item (no expiry date): stacks with room and free slots of its bag. */
    public synchronized boolean hasRoom(long item, long n) {
        int cap = data.maxStack(item);
        int bag = bagFor(item);
        long room = 0;
        for (int s = bag; s < bag + bagSize(bag) && room < n; s++) {
            Stack e = slots.get(s);
            room += e == null ? cap : e.item == item && e.plainLike(null) ? Math.max(0, cap - e.count) : 0;
        }
        return room >= n;
    }

    /** puts count x item into its bag: stack first, then free slots. Equipment gets a full record (kind 3 + record). */
    public synchronized AddResult add(long item, int count) {
        return add(item, count, null);
    }

    /**
     * the same with an expiry date (packed, null = none): it stacks only onto stacks with the same date, and its entries
     * carry the full record with the date (a short [03][item][n] record would drop it on the client).
     */
    public synchronized AddResult add(long item, int count, Integer expire) {
        List<byte[]> out = new ArrayList<>();
        int left = count;
        int cap = data.maxStack(item);
        int bag = bagFor(item);
        for (int s = bag; s < bag + bagSize(bag); s++) {
            Stack e = slots.get(s);
            if (left > 0 && e != null && e.item == item && e.count < cap && e.plainLike(expire)) {
                int n = Math.min(cap - e.count, left);
                e.recount(e.count + n);
                left -= n;
                out.add(expire == null ? InventoryEntry.set(s, item, e.count) : InventoryEntry.setRecord(s, recordOf(e)));
            }
        }
        for (int s = bag; s < bag + bagSize(bag) && left > 0; s++) {
            if (slots.containsKey(s)) {
                continue;
            }
            int n = Math.min(cap, left);
            left -= n;
            int max = data.maxDurability(item);
            if (max > 0 || data.takesMagicStone(item)) {
                // equipment: the kind 3 entry carries the full record (equipment object) - without it the client tooltip
                // shows the name only (K report 2026-10-06)
                byte[] rec = newRecord(item, n);
                if (expire != null) {
                    rec = ItemRecord.withExpiry(rec, expire);
                }
                slots.put(s, new Stack(item, n, rec, expire));
                out.add(InventoryEntry.setRecord(s, rec));
            } else if (expire != null) {
                Stack st = new Stack(item, n, null, expire);
                slots.put(s, st);
                out.add(InventoryEntry.setRecord(s, recordOf(st)));
            } else if (Integer.valueOf(ITEM_CLASS_PET_HATCHERY).equals(data.itemClass(item))) {
                // a 버디몬 부화기 is named by its item serial (K 0xacd195: item +8 u64 -> hatchery list 0x4d0020)
                byte[] rec = ItemRecord.withSerial(item, java.util.concurrent.ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE));
                slots.put(s, new Stack(item, n, rec));
                out.add(InventoryEntry.setRecord(s, rec));
            } else {
                slots.put(s, new Stack(item, n, null));
                out.add(InventoryEntry.set(s, item, n));
            }
        }
        return new AddResult(out, count - left);
    }

    /** a copy of the slots to try a change on: what fits here fits in the real bags (the same {@link #add} / {@link #remove} rules). */
    public synchronized Inventory trial() {
        Inventory t = new Inventory(data, bagSize);
        t.extraSlots.putAll(extraSlots);
        t.job = job;
        t.money = money;
        slots.forEach((s, e) -> t.slots.put(s, new Stack(e.item, e.count, e.record == null ? null : e.record.clone(), e.expire)));
        return t;
    }

    /** adds every {item, count}; the first item that does not fit completely, or null when all fit (meant for a {@link #trial}). */
    public synchronized Long addAll(List<long[]> give) {
        for (long[] g : give) {
            if (add(g[0], (int) g[1]).added() < g[1]) {
                return g[0];
            }
        }
        return null;
    }

    /** the first {item, count} of the list the bags cannot take together with the ones before it, or null; nothing changes. */
    public Long noRoomFor(List<long[]> give) {
        return trial().addAll(give);
    }

    /** removes up to n from a slot. */
    public synchronized RemoveResult remove(int slot, int n) {
        Stack e = slots.get(slot);
        if (e == null) {
            return new RemoveResult(null, 0, List.of());
        }
        int k = Math.min(n, e.count);
        e.recount(e.count - k);
        if (e.count <= 0) {
            slots.remove(slot);
        }
        return new RemoveResult(e.item, k, List.of(InventoryEntry.remove(slot, k)));
    }

    /** removes {@code n} of an item from the first slots holding it (quest items, reactor takes). */
    public synchronized List<byte[]> removeItem(long item, int n) {
        List<byte[]> out = new ArrayList<>();
        int left = n;
        for (Integer s : new ArrayList<>(slots.keySet())) {
            Stack e = slots.get(s);
            if (left > 0 && e.item == item) {
                RemoveResult r = remove(s, left);
                out.addAll(r.entries());
                left -= r.removed();
            }
        }
        return out;
    }

    /** a slot move of a sort: the item of {@code from} goes to {@code to} (all moves of one answer at once). */
    public record Move(int from, int to) {
    }

    /** true when two partial stacks of the same plain item could be merged in this bag. */
    public synchronized boolean mergeable(int bag) {
        Map<Long, Integer> partial = new HashMap<>();
        for (Stack e : slots.subMap(bag, bag + bagSize(bag)).values()) {
            if (e.record == null && e.count < data.maxStack(e.item) && partial.merge(e.item, 1, Integer::sum) > 1) {
                return true;
            }
        }
        return false;
    }

    /**
     * sorts one bag without merging -> the moves of the T3 PrInvenSort pair list, ordered by destination.
     * T3 form (16/16): a permutation of the slots bag .. last occupied slot, empty slots included - the items packed from
     * the first slot, the empty slots after them in their old order (tab 0: 24 pairs over 200..224 holding 18 items).
     * T3 order (reconstructed from the tab 0 / 2 sorts and the relog's PrChaSelect, docs WORK.md 4.6): equipment the
     * current job may wear first (b40 job list empty or holding the job), ItemClass, equipment by item level (b44) high
     * first, item id. Stable for equal items. T3 is a re-implementation - the original order stays UNKNOWN.
     */
    public synchronized List<Move> sortMoves(int bag) {
        record Old(int slot, Stack stack) {
        }
        if (slots.subMap(bag, bag + bagSize(bag)).isEmpty()) {
            return List.of();
        }
        int last = slots.subMap(bag, bag + bagSize(bag)).lastKey();
        List<Old> items = new ArrayList<>();
        List<Integer> empty = new ArrayList<>();
        for (int s = bag; s <= last; s++) {
            Stack e = slots.get(s);
            if (e == null) {
                empty.add(s);
            } else {
                items.add(new Old(s, e));
            }
        }
        items.sort(Comparator.comparingInt((Old o) -> wearable(o.stack.item) ? 0 : 1)
                .thenComparingInt(o -> {
                    Integer c = data.itemClass(o.stack.item);
                    return c == null || c == 0 ? 999 : c;
                })
                .thenComparingInt(o -> bagFor(o.stack.item) == 200 ? -data.itemLevel(o.stack.item) : 0)
                .thenComparingLong(o -> o.stack.item));
        List<Integer> from = new ArrayList<>();
        items.forEach(o -> from.add(o.slot));
        from.addAll(empty);
        List<Move> moves = new ArrayList<>();
        for (Old o : items) {
            slots.remove(o.slot);
        }
        for (int k = 0; k < from.size(); k++) {
            if (k < items.size()) {
                slots.put(bag + k, items.get(k).stack);
            }
            if (from.get(k) != bag + k) {
                moves.add(new Move(from.get(k), bag + k));
            }
        }
        return moves;
    }

    /** true unless the item has a job list (b40) without the current job. */
    private boolean wearable(long item) {
        ItemData.EquipInfo info = data.equipInfo(item);
        if (info == null || info.jobs() == null || info.jobs().length == 0 || job == null) {
            return true;
        }
        for (byte b : info.jobs()) {
            if ((b & 0xff) == job) {
                return true;
            }
        }
        return false;
    }

    /**
     * sort one bag (base 200 / 400 / ...): merge stacks, order by ItemClass then item id, pack from the first slot.
     * Entries: every old slot removed, then every new slot set. Localhost rule (T1 answered sorts with nothing moved).
     */
    public synchronized List<byte[]> sortBag(int bag) {
        record Old(int slot, long item, int count, byte[] record, Integer expire) {
        }
        List<Old> old = new ArrayList<>();
        slots.subMap(bag, bag + bagSize(bag)).forEach((s, e) -> old.add(new Old(s, e.item, e.count, e.record, e.expire)));
        if (old.isEmpty()) {
            return List.of();
        }
        List<Stack> merged = new ArrayList<>();
        for (Old o : old) {
            int cnt = o.count;
            int cap = data.maxStack(o.item);
            if (o.record == null && cap > 1) {
                for (Stack m : merged) {
                    if (m.item == o.item && m.record == null && m.count < cap && Objects.equals(m.expire, o.expire)) {
                        int n = Math.min(cap - m.count, cnt);
                        m.count += n;
                        cnt -= n;
                        if (cnt == 0) {
                            break;
                        }
                    }
                }
                if (cnt == 0) {
                    continue;
                }
            }
            merged.add(new Stack(o.item, cnt, o.record, o.expire));
        }
        merged.sort(Comparator.comparingInt((Stack m) -> {
            Integer c = data.itemClass(m.item);
            return c == null || c == 0 ? 999 : c;          // Python: (item_class or 999) - class 0 sorts last too
        }).thenComparingLong(m -> m.item));
        List<byte[]> ents = new ArrayList<>();
        for (Old o : old) {
            ents.add(InventoryEntry.remove(o.slot, o.count));
            slots.remove(o.slot);
        }
        for (int k = 0; k < merged.size(); k++) {
            Stack m = merged.get(k);
            int s = bag + k;
            slots.put(s, m);
            byte[] rec = m.record != null ? m.record : m.expire != null ? recordOf(m) : null;
            ents.add(rec != null ? InventoryEntry.setRecord(s, rec) : InventoryEntry.set(s, m.item, m.count));
        }
        return ents;
    }

    /**
     * PqInvenMove [from, to, n] applied like the client applies entry kind 6 (0x44f440): n == -1 or >= the stack swaps
     * the two slots, else n items move to {@code to}. Equipping arrives as [empty worn slot][bag slot][-1] (the client
     * sends the worn slot first, 0x957db6) - a whole-slot move is a swap, so it is the same as the reverse.
     */
    public synchronized MoveResult move(int from, int to, int n, int charLevel) {
        Equipment.SlotKind kf = slotKind(from);
        Equipment.SlotKind kt = slotKind(to);
        if (kf == null || kt == null || from == to) {
            return refuse("invalid slot " + from + " -> " + to);
        }
        if (n < 0 && !slots.containsKey(from) && slots.containsKey(to)) {
            int t = from;
            from = to;
            to = t;
            kf = slotKind(from);
        }
        Stack a = slots.get(from);
        Stack b = slots.get(to);
        if (a == null) {
            return refuse("slot " + from + " empty");
        }
        boolean full = n < 0 || n >= a.count;
        if (kf == Equipment.SlotKind.WORN && n >= 0 && !full) {
            return refuse("worn slot moves must be whole (client sends -1)");
        }
        if (full && b != null && kf == Equipment.SlotKind.WORN && kt == Equipment.SlotKind.BAG && fits(a.item, to, charLevel) != null
                && fits(b.item, from, charLevel) == null) {
            // the same swap sent the other way round ([worn][bag]): handled as [bag][worn]
            int t = from;
            from = to;
            to = t;
            Stack x = a;
            a = b;
            b = x;
            kf = slotKind(from);
            kt = slotKind(to);
        }
        String why = fits(a.item, to, charLevel);
        Integer own = null;
        if (why == null && b != null && full) {
            why = fits(b.item, from, charLevel);
            if (why != null && kt == Equipment.SlotKind.WORN && kf == Equipment.SlotKind.BAG) {
                // T3 #29: a quest hat over a normal hat - the worn one goes to a free slot of ITS tab instead of the refusal
                int bag = bagFor(b.item);
                for (int sl = bag; sl < bag + bagSize(bag) && own == null; sl++) {
                    if (!slots.containsKey(sl)) {
                        own = sl;
                    }
                }
                if (own != null) {
                    why = null;
                }
            }
        }
        if (why != null) {
            return refuse(why);
        }
        if (!full) {
            if (slotKind(to) == Equipment.SlotKind.WORN) {
                return refuse("split into a worn slot");
            }
            if (b != null && b.item != a.item) {
                return refuse("split onto a different item");
            }
            if (b != null && !Objects.equals(a.expire, b.expire)) {
                return refuse("split onto a stack with another expiry date");
            }
            if (b != null && (ItemRecord.marked(a.record) || ItemRecord.marked(b.record))) {
                return refuse("split between stacks with their own bound / lock marks");
            }
            if (b != null && b.count + n > data.maxStack(b.item)) {
                return refuse("split over the stack limit " + data.maxStack(b.item));
            }
        }
        long ia = a.item;
        long ib = b != null ? b.item : 0;
        if (own != null) {
            slots.put(to, a);
            slots.remove(from);
            slots.put(own, b);
            return new MoveResult(InventoryEntry.move(from, to, -1, ia, ib), ia, ib, null, InventoryEntry.move(from, own, -1, ib, 0));
        }
        if (full) {
            if (b != null) {
                slots.put(from, b);
            } else {
                slots.remove(from);
            }
            slots.put(to, a);
        } else {
            if (b != null) {
                b.recount(b.count + n);
            } else {
                slots.put(to, new Stack(a.item, n, ItemRecord.marked(a.record) ? ItemRecord.withCount(a.record, n) : null, a.expire));
            }
            a.recount(a.count - n);
        }
        return new MoveResult(InventoryEntry.move(from, to, n, ia, ib), ia, ib, null);
    }

    private static MoveResult refuse(String why) {
        return new MoveResult(null, 0, 0, why);
    }

    private String fits(long item, int slot, int charLevel) {
        Equipment.SlotKind k = slotKind(slot);
        if (k == Equipment.SlotKind.WORN) {
            return Equipment.check(data, item, slot, charLevel, job);
        }
        if (k == Equipment.SlotKind.BAG && bagFor(item) != slot / 200 * 200) {
            return "item " + item + " belongs to bag " + bagFor(item) + ", not " + slot / 200 * 200;
        }
        return null;
    }

    public synchronized int countOf(long item) {
        return slots.values().stream().filter(e -> e.item == item).mapToInt(e -> e.count).sum();
    }

    /** item in a slot, or null. */
    public synchronized Long itemAt(int slot) {
        Stack e = slots.get(slot);
        return e == null ? null : e.item;
    }

    public synchronized int countAt(int slot) {
        Stack e = slots.get(slot);
        return e == null ? 0 : e.count;
    }

    /** a copy of slot -> (item, count) for display and quest checks. */
    public synchronized Map<Integer, long[]> snapshot() {
        Map<Integer, long[]> out = new TreeMap<>();
        slots.forEach((s, e) -> out.put(s, new long[] {e.item, e.count}));
        return out;
    }

    public synchronized int occupied() {
        return slots.size();
    }

    // ---- durability / repair ----------------------------------------------------------------------------------------

    /** {durability, max} of the record in a slot, or null. */
    public synchronized int[] durability(int slot) {
        Stack e = slots.get(slot);
        if (e == null || e.record == null) {
            return null;
        }
        ItemRecord r = ItemRecord.parse(e.record);
        return r.durability() == null ? null : new int[] {r.durability(), data.maxDurability(r.item())};
    }

    /** stores a durability clamped to 0..max -> the kind 7 entry, or null (no durability field). */
    public synchronized byte[] setDurability(int slot, int value) {
        Stack e = slots.get(slot);
        if (e == null || e.record == null) {
            return null;
        }
        ItemRecord r = ItemRecord.parse(e.record);
        if (r.durability() == null) {
            return null;
        }
        int max = data.maxDurability(r.item());
        int v = max > 0 ? Math.max(0, Math.min(value, max)) : Math.max(0, value);
        e.record = ItemRecord.withDurability(e.record, v);
        return InventoryEntry.update(slot, e.record);
    }

    /** durability -1 (or amount) -> kind 7 entry, or null when there is nothing to wear. */
    public synchronized byte[] wear(int slot, int amount) {
        int[] d = durability(slot);
        if (d == null || d[0] <= 0) {
            return null;
        }
        return setDurability(slot, d[0] - amount);
    }

    /**
     * field-death durability penalty - the arithmetic the client itself runs on durability event kind 3 (T1 0x56fa50):
     * skip max <= 0 or durability <= 0, loss = min(dur, clamp(trunc(max x percent / 100), 1, max)). The server only
     * mirrors it (T1 sent no kind 7 entry, 2/2).
     */
    public synchronized List<DurabilityChange> deathPenalty(int percent) {
        List<DurabilityChange> out = new ArrayList<>();
        for (int s = 0; s < Equipment.WORN_SLOTS; s++) {
            int[] d = durability(s);
            if (d == null || d[1] <= 0 || d[0] <= 0) {
                continue;
            }
            int loss = Math.min(d[0], Math.max(1, Math.min(d[1], (int) (d[1] * percent / 100.0))));
            setDurability(s, d[0] - loss);
            out.add(new DurabilityChange(s, slots.get(s).item, d[0], d[0] - loss, d[1]));
        }
        return out;
    }

    /** repairs slots to max durability: kind 7 entries + one money entry (-cost); undamaged slots are skipped. */
    public synchronized RepairResult repair(List<Integer> repairSlots, RepairCost pricing) {
        List<byte[]> ents = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        long total = 0;
        for (int s : repairSlots) {
            Stack e = slots.get(s);
            if (e == null) {
                continue;
            }
            if (e.record == null) {
                skipped.add(s + ": record bytes of this slot not known");
                continue;
            }
            RepairCost.Result c = pricing.cost(e.record);
            if (c.refusal() != null) {
                skipped.add(s + ": " + c.refusal());
                continue;
            }
            if (c.value() > 0) {
                ents.add(setDurability(s, data.maxDurability(ItemRecord.parse(e.record).item())));
                total += c.value();
            }
        }
        if (!ents.isEmpty()) {
            ents.add(moneyDelta(-total));
        }
        return new RepairResult(ents, total, skipped);
    }

    // ---- rebuy list (client 0xa252b0: appended, 12 max, oldest dropped) ------------------------------------------------

    public synchronized void addRebuy(long item, int count) {
        rebuy.add(new long[] {item, count});
        while (rebuy.size() > REBUY_MAX) {
            rebuy.remove(0);
        }
    }

    /** {item, count} at the client's list index, which stays in the list; null = no such entry. */
    public synchronized long[] rebuyAt(int index) {
        return index >= 0 && index < rebuy.size() ? rebuy.get(index).clone() : null;
    }

    /** removes and returns {item, count} at the client's list index, or null. */
    public synchronized long[] takeRebuy(int index) {
        return index >= 0 && index < rebuy.size() ? rebuy.remove(index) : null;
    }

    /** the stored record of a slot (copy), or null. */
    public synchronized byte[] recordAt(int slot) {
        Stack e = slots.get(slot);
        return e == null || e.record == null ? null : e.record.clone();
    }

    /** puts a whole stack with its record into the first free slot of its bag; null when the bag is full. */
    public synchronized Integer putFirstFree(long item, int count, byte[] record) {
        int bag = bagFor(item);
        for (int s = bag; s < bag + bagSize(bag); s++) {
            if (!slots.containsKey(s)) {
                slots.put(s, new Stack(item, count, record));
                return s;
            }
        }
        return null;
    }

    /**
     * a new record: equipment with its durability, overlay items that take a magic stone (ItemTable b24) with an empty
     * equipment object (the K stone check 0x4a8710 needs item +0x20), the short forms otherwise.
     */
    private byte[] newRecord(long item, int count) {
        int max = data.maxDurability(item);
        return max <= 0 && data.takesMagicStone(item) ? ItemRecord.createWithObject(item) : ItemRecord.create(item, count, max);
    }

    /** a generated record of a stack with its expiry date: [create(item, count)] + flag 0x10. */
    private byte[] recordOf(Stack st) {
        if (st.record != null) {
            return st.record;
        }
        byte[] rec = newRecord(st.item, st.count);
        return st.expire == null ? rec : ItemRecord.withExpiry(rec, st.expire);
    }

    /** the packed lock-until date of a slot (record flag 0x20), or null. */
    public synchronized Integer lockAt(int slot) {
        Stack e = slots.get(slot);
        return e == null || e.record == null ? null : ItemRecord.lockUntil(e.record);
    }

    /**
     * true when the slot's item is locked (no sell / delete / enhance / trade - ItemLock.confirm_dd): the K client reads
     * the flags word bit 0x20 (0x4a7b00); a lock date still ahead counts as well.
     */
    public synchronized boolean locked(int slot, LocalDateTime now) {
        Stack e = slots.get(slot);
        if (e == null || e.record == null) {
            return false;
        }
        Integer l = ItemRecord.lockUntil(e.record);
        return (ItemRecord.flagsWord(e.record) & ItemRecord.FLAG_LOCKED) != 0 || l != null && ItemRecord.unpackDate(l).isAfter(now);
    }

    /** the record of a slot with its flags word changed by {@code f}: the kind 7 entry, or null for an empty slot. */
    public synchronized byte[] updateFlags(int slot, java.util.function.IntUnaryOperator f) {
        Stack e = slots.get(slot);
        if (e == null) {
            return null;
        }
        byte[] rec = recordOf(e);
        if (rec == null) {
            rec = newRecord(e.item, e.count);
        }
        e.record = ItemRecord.withFlagsWord(rec, f.applyAsInt(ItemRecord.flagsWord(rec)));
        return InventoryEntry.update(slot, e.record);
    }

    /** locks a slot until the packed date: the record gets flag 0x20; the kind 7 entry, or null for an empty slot. */
    public synchronized byte[] lock(int slot, int packed) {
        Stack e = slots.get(slot);
        if (e == null) {
            return null;
        }
        byte[] rec = recordOf(e);
        rec = ItemRecord.withLock(rec != null ? rec : newRecord(e.item, e.count), packed);
        e.record = ItemRecord.withFlagsWord(rec, ItemRecord.flagsWord(rec) | ItemRecord.FLAG_LOCKED);
        return InventoryEntry.update(slot, e.record);
    }

    /** ends the locks that are due: the record loses flag 0x20, one kind 7 entry each into {@code out}; the slots. */
    public synchronized List<Integer> unlockDue(LocalDateTime now, List<byte[]> out) {
        List<Integer> done = new ArrayList<>();
        slots.forEach((s, e) -> {
            Integer l = e.record == null ? null : ItemRecord.lockUntil(e.record);
            if (l != null && !ItemRecord.unpackDate(l).isAfter(now)) {
                byte[] rec = ItemRecord.withLock(e.record, null);
                e.record = (ItemRecord.flagsWord(rec) & ItemRecord.FLAG_LOCKED) != 0
                        ? ItemRecord.withFlagsWord(rec, ItemRecord.flagsWord(rec) & ~ItemRecord.FLAG_LOCKED) : rec;
                out.add(InventoryEntry.update(s, e.record));
                done.add(s);
            }
        });
        return done;
    }

    /** sets the expiry date of a slot (record flag 0x10): the kind 7 entry, or null for an empty slot. */
    public synchronized byte[] setExpire(int slot, int packed) {
        Stack e = slots.get(slot);
        if (e == null) {
            return null;
        }
        byte[] rec = e.record != null ? e.record : newRecord(e.item, e.count);
        e.record = ItemRecord.withExpiry(rec, packed);
        e.expire = packed;
        return InventoryEntry.update(slot, e.record);
    }

    /** the packed expiry date of a slot, or null. */
    public synchronized Integer expireAt(int slot) {
        Stack e = slots.get(slot);
        return e == null ? null : e.expire;
    }

    /** removes every stack whose expiry date is at or before {@code now}: {slot, item, count} of each, entries in {@code out}. */
    public synchronized List<long[]> removeExpired(LocalDateTime now, List<byte[]> out) {
        List<long[]> gone = new ArrayList<>();
        for (Integer s : new ArrayList<>(slots.keySet())) {
            Stack e = slots.get(s);
            if (e.expire != null && !ItemRecord.unpackDate(e.expire).isAfter(now)) {
                slots.remove(s);
                out.add(InventoryEntry.remove(s, e.count));
                gone.add(new long[] {s, e.item, e.count});
            }
        }
        return gone;
    }

    /** places a full record into a slot (character creation, captured replies). */
    public synchronized void put(int slot, long item, int count, byte[] record) {
        slots.put(slot, new Stack(item, count, record));
    }
}
