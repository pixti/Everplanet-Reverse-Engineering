package dev.everplanet.server.item;

import dev.everplanet.server.protocol.PacketWriter;

/**
 * Inventory change entries - the list inside PdStatArchive / Pr* answers (archive mask byte 12 0x04),
 * T1 captures + client reader 0x44f880:
 * <pre>
 *   01 vint delta                         money change
 *   02 vint delta                         vault (my planet safe) money change
 *   03 u16 slot, record                   slot content (record forms of {@link ItemRecord})
 *   05 u16 slot, vint n                   remove n from a slot
 *   06 u16 a, u16 b, vint n, u32 ia, u32 ib   move / swap (n = -1 or >= count: swap)
 *   07 u16 slot, record                   replace the record of an occupied slot (durability)
 * </pre>
 * Entries are small immutable byte strings; builders here are the only place their layout is written.
 */
public final class InventoryEntry {

    private InventoryEntry() {
    }

    public static byte[] money(long delta) {
        return new PacketWriter(6).u8(1).vint((int) delta).toBytes();
    }

    public static byte[] bank(long delta) {
        return new PacketWriter(6).u8(2).vint((int) delta).toBytes();
    }

    /** kind 3 with the short record forms: [01][item] (count 1) or [03][item][vint count]. */
    public static byte[] set(int slot, long item, int count) {
        PacketWriter w = new PacketWriter(12).u8(3).u16(slot);
        return (count == 1 ? w.u8(1).u32(item) : w.u8(3).u32(item).vint(count)).toBytes();
    }

    /** kind 3 with a full record (equipment object, durability). */
    public static byte[] setRecord(int slot, byte[] record) {
        return new PacketWriter(3 + record.length).u8(3).u16(slot).bytes(record).toBytes();
    }

    /**
     * kind 8 [i8 section][i8 tab][i8 n]: a section's tab grows by n slots - section 2 = bag tabs (0 = 200 .. 5 = 1200),
     * 3 = the vault (K apply 0x48d890, reader 0x48d3e0 / T1 0x44f99d; the bag expansion tickets).
     */
    public static byte[] expand(int section, int tab, int n) {
        return new PacketWriter(4).u8(8).u8(section).u8(tab).u8(n).toBytes();
    }

    public static byte[] remove(int slot, int n) {
        return new PacketWriter(8).u8(5).u16(slot).vint(n).toBytes();
    }

    public static byte[] move(int from, int to, int n, long itemFrom, long itemTo) {
        return new PacketWriter(16).u8(6).u16(from).u16(to).vint(n).u32(itemFrom).u32(itemTo).toBytes();
    }

    public static byte[] update(int slot, byte[] record) {
        return new PacketWriter(3 + record.length).u8(7).u16(slot).bytes(record).toBytes();
    }
}
