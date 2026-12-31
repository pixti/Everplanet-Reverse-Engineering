package dev.everplanet.server.item;

import java.util.Map;
import java.util.Set;

/**
 * The client's own item value (0x9928b0) and repair cost (0xa24210 -> 0x9933a0), recomputed by the server so a repair
 * answer charges exactly what the client shows (reference analysis/reports/durability-repair.md).
 *
 * <p>The client computes in float32; every intermediate is rounded to float32 at the same points ({@code (float)} casts),
 * otherwise the ceiling below can land one unit off. Captured check: T1-4 201526001 (class 37 two-hand, L1, common)
 * durability 29/30 -> cost 9 (value 800, product 8.0000007 -> f32 8.00000095 -> ceil 9).
 */
public final class RepairCost {

    /** weapon type by ItemClass (0x5994b0, table 0x599500). */
    private static final Map<Integer, Integer> WEAPON_TYPE = Map.ofEntries(Map.entry(16, 1), Map.entry(17, 2), Map.entry(18, 4),
            Map.entry(19, 4), Map.entry(20, 1), Map.entry(21, 2), Map.entry(22, 2), Map.entry(23, 1), Map.entry(24, 2),
            Map.entry(25, 2), Map.entry(26, 1), Map.entry(27, 1), Map.entry(28, 2), Map.entry(29, 4), Map.entry(30, 1),
            Map.entry(31, 2), Map.entry(32, 1), Map.entry(33, 1), Map.entry(34, 5), Map.entry(35, 3), Map.entry(36, 2),
            Map.entry(37, 2), Map.entry(38, 2), Map.entry(57, 3));
    /** accessory type (0x599530, table 0x599578). */
    private static final Map<Integer, Integer> ACC_TYPE = Map.of(46, 4, 47, 3, 49, 4, 51, 4, 52, 4, 53, 4, 54, 4, 55, 1, 56, 2);
    /** classes rated by their equip slot (0x9928b0 jump table 0x9929a4). */
    private static final Set<Integer> SLOT_VALUE_CLASSES = Set.of(39, 40, 41, 42, 43, 44, 45, 48, 50);

    /** a value or the reason it cannot be computed (unknown client rate). */
    public record Result(long value, String refusal) {
        static Result ok(long v) {
            return new Result(v, null);
        }

        static Result refused(String why) {
            return new Result(0, why);
        }
    }

    private final ItemData data;

    public RepairCost(ItemData data) {
        this.data = data;
    }

    /** client 0x9928b0(item, 0): f32(ev[level] x evMultiply + init) x type rate, then trunc(v x 0.01 + 0.5) x 100. */
    public Result itemValue(long item) {
        ItemData.EquipInfo info = data.equipInfo(item);
        int[] slots = info == null ? null : Equipment.classSlots(info.itemClass());
        if (slots == null) {
            return Result.ok(0);
        }
        int cls = info.itemClass();
        int slot = info.overlay() ? slots[1] : slots[0];
        ItemData.ValueCalc c = data.calc();
        int lvl = Math.min(Math.max(data.itemLevel(item), 0), c.maxLevel());
        Integer ev = c.ev().get(lvl);
        if (ev == null) {
            return Result.refused("LevelDb has no ev for level " + lvl);
        }
        float v = (float) (ev * (double) (float) c.evMul() + (double) (float) c.init());
        Double rate;
        if (WEAPON_TYPE.containsKey(cls)) {
            rate = c.weapon().get(WEAPON_TYPE.get(cls));
        } else if (SLOT_VALUE_CLASSES.contains(cls)) {
            rate = c.slot().get(slot);
            if (rate == null) {
                return Result.refused("item value rate of equip slot " + slot + " " + Equipment.SLOT_NAMES.get(slot) + " UNKNOWN");
            }
        } else if (ACC_TYPE.containsKey(cls)) {
            rate = c.acc().get(ACC_TYPE.get(cls));
            if (rate == null) {
                return Result.refused("item value rate of accessory type " + ACC_TYPE.get(cls) + " UNKNOWN");
            }
        } else {
            rate = null;
        }
        if (rate != null) {
            v = (float) ((double) v * (double) (float) rate.doubleValue());
        }
        return Result.ok((long) (v * (double) 0.01f + 0.5) * 100);
    }

    /**
     * repair cost of one record: 0 when max (b52) <= 0 or durability >= max; else
     * max(1, ceil(f32(value x repairCostModRate[grade] x f32(1 - dur/max)))) x count. Refused (no capture of those
     * factors): socket gems, equipment +0x3c != 0, records whose sockets cannot be located.
     */
    public Result cost(byte[] record) {
        ItemRecord r = ItemRecord.parse(record);
        Long item = r.item();
        int max = item == null ? 0 : data.maxDurability(item);
        if (max <= 0 || r.durability() == null || r.durability() >= max) {
            return Result.ok(0);
        }
        if (r.gems() == null) {
            return Result.refused("record cannot be walked (truncated / malformed): sockets / +0x3c not located");
        }
        if ((r.sub() & 0x20) != 0) {
            return Result.refused("equipment sub 0x20 enhancement bonus list present: its effect on the repair cost is not analysed (UNKNOWN)");
        }
        if (!r.gems().isEmpty() || (r.x3c() != null && r.x3c() != 0)) {
            return Result.refused("socket gems " + r.gems() + " / +0x3c=" + r.x3c() + ": those cost factors are not captured (UNKNOWN)");
        }
        boolean hasPreset = r.preset() != null && r.preset() != 0;
        Integer grade = hasPreset ? data.presetGrade(r.preset()) : Integer.valueOf(data.grade(item));
        Double rate = grade == null ? null : data.calc().repair().get(grade);
        if (rate == null) {
            return Result.refused("grade " + grade + " has no repairCostModRate");
        }
        Result value = itemValue(item);
        if (value.refusal() != null) {
            return value;
        }
        float loss = (float) (1.0 - (double) r.durability() / max);
        float product = (float) (value.value() * (double) (float) rate.doubleValue() * (double) loss);
        return Result.ok(Math.max(1, (long) Math.ceil(product)) * r.count());
    }
}
