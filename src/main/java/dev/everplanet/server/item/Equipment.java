package dev.everplanet.server.item;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Worn-slot rules of the client (all static analysis of the T1 exe; Python reference inventory.py "equipment").
 *
 * <p>Slots 0..29 are worn (EquipSlotType, table 0xe7e738), bags start at 200 (six bags, 200 apart), the bank at 1400.
 */
public final class Equipment {

    public static final int WORN_SLOTS = 30;

    public static final List<String> SLOT_NAMES = List.of("body", "hair", "eye", "skin", "mouth", "ear", "expression", "cap",
            "glove", "upper", "lower", "back", "foot", "neck", "finger1", "finger2", "mainHand", "subHand", "capOv", "gloveOv",
            "upperOv", "lowerOv", "backOv", "footOv", "neckOv", "finger1Ov", "finger2Ov", "mainHandOv", "subHandOv", "earOv");

    /** ItemClass -> {slot, overlay slot} (0x521bb0, jump tables 0x521cd0 / 0x521c8c). */
    private static final Map<Integer, int[]> CLASS_SLOT = buildClassSlots();

    /** 0x4f7543: a ring goes to finger2(Ov) when finger1(Ov) is taken. */
    private static final Map<Integer, Integer> SECOND_RING = Map.of(14, 15, 25, 26);

    private Equipment() {
    }

    private static Map<Integer, int[]> buildClassSlots() {
        HashMap<Integer, int[]> m = new HashMap<>();
        for (int c = 16; c <= 34; c++) {
            m.put(c, new int[] {16, 27});
        }
        for (int c : new int[] {36, 37, 38}) {
            m.put(c, new int[] {16, 27});
        }
        for (int c : new int[] {35, 39, 57}) {
            m.put(c, new int[] {17, 28});
        }
        int[][] rest = {{40, 9, 20}, {41, 9, 20}, {42, 9, 20}, {43, 10, 21}, {44, 12, 23}, {45, 7, 18}, {46, 2, 2}, {47, 5, 29},
                {48, 8, 19}, {49, 4, 4}, {50, 11, 22}, {51, 1, 1}, {52, 0, 0}, {53, 3, 3}, {54, 6, 6}, {55, 14, 25}, {56, 13, 24}};
        for (int[] r : rest) {
            m.put(r[0], new int[] {r[1], r[2]});
        }
        return Map.copyOf(m);
    }

    /** 'worn' / 'bag' / 'bank' / null for a slot number, with the configured bag size. */
    public static SlotKind slotKind(int slot, int bagSize) {
        if (slot >= 0 && slot < WORN_SLOTS) {
            return SlotKind.WORN;
        }
        if (slot >= 200 && slot < 1400 && (slot - 200) % 200 < bagSize) {
            return SlotKind.BAG;
        }
        if (slot >= 1400 && slot < 1400 + 60) {         // the vault: 24, up to 60 with its expansion ticket (Inventory.slotKind)
            return SlotKind.BANK;
        }
        return null;
    }

    public enum SlotKind { WORN, BAG, BANK }

    /** slot (and overlay slot) for an item class, or null. */
    static int[] classSlots(Integer itemClass) {
        return itemClass == null ? null : CLASS_SLOT.get(itemClass);
    }

    /** worn slots this item may occupy (0x521bb0 + ring rule); empty when it is not equipment. */
    public static List<Integer> equipSlots(ItemData data, long item) {
        ItemData.EquipInfo info = data.equipInfo(item);
        int[] s = info == null ? null : classSlots(info.itemClass());
        if (s == null) {
            return List.of();
        }
        int slot = info.overlay() ? s[1] : s[0];
        Integer second = SECOND_RING.get(slot);
        return second != null ? List.of(slot, second) : List.of(slot);
    }

    /**
     * client equip rules 0x99ad40: job list (+0x98) -> error 0x1d, min level (+0x90) -> 0x1b, max level (+0x94) -> 0x1c,
     * plus the slot rule. Gender (+0xa8) is not checked: the character's gender encoding is UNKNOWN.
     *
     * @return null if allowed, else the reason
     */
    public static String check(ItemData data, long item, int slot, Integer level, Integer job) {
        List<Integer> ok = equipSlots(data, item);
        if (!ok.contains(slot)) {
            ItemData.EquipInfo info = data.equipInfo(item);
            return String.format("item %d (class %s) cannot go to worn slot %d %s (allowed %s)", item,
                    info == null ? null : info.itemClass(), slot, SLOT_NAMES.get(slot), ok.stream().map(SLOT_NAMES::get).toList());
        }
        ItemData.EquipInfo info = data.equipInfo(item);
        if (info.jobs() != null && info.jobs().length > 0 && job != null) {
            boolean found = false;
            for (byte b : info.jobs()) {
                found |= (b & 0xff) == job;
            }
            if (!found) {
                return "job " + job + " not in the item job list (0x1d)";
            }
        }
        if (info.minLevel() != 0 && level != null && level < info.minLevel()) {
            return "character level " + level + " < item min level " + info.minLevel() + " (0x1b)";
        }
        if (info.maxLevel() != 0 && level != null && level > info.maxLevel()) {
            return "character level " + level + " > item max level " + info.maxLevel() + " (0x1c)";
        }
        return null;
    }
}
