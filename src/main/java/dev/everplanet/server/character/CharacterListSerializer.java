package dev.everplanet.server.character;

import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.protocol.PacketWriter;

import java.util.HexFormat;
import java.util.List;

/**
 * Character select screen messages (reference account_store.py; T1 captures 221218 / 181707 / 201302, T3 190924).
 * <pre>
 * PrChaList   [u32 0][u32 n] n x entry
 * entry       [u32 id][u16 slot][wstr name][u32 0][u8 state][u32 stamp][u8 job][u8 gender][u32 level]
 *             [u32 1][u8 a][u8 b][10 x 0] + 30 worn records (select-screen look)
 *             state 2 = deletion pending (stamp 0x20cbb4d8, T1 1/1), else 0; a, b: 1 1 on new characters (UNKNOWN)
 * PrChaCreate [u32 result][entry]   result -2 = 'failedSameName' (static 0x9332e0)
 * PrChaCheckName [u32 0 available / else 'notAvailableAlreadyUsed']
 * PrChaDelete [u32 result][u32 stamp]   PrChaRestore [u32 result]
 * </pre>
 */
public final class CharacterListSerializer {

    public static final long DELETE_STAMP = 0x20cbb4d8L;
    public static final long CREATE_SAME_NAME = 0xfffffffeL;
    public static final long NAME_TAKEN = 1;

    private CharacterListSerializer() {
    }

    /** one PrChaList / PrChaCreate entry. */
    public static byte[] entry(CharacterSave save, int slot, boolean deleting, int defaultJob) {
        List<Integer> look = save.listLook != null && save.listLook.size() >= 2 ? save.listLook : List.of(1, 1);
        PacketWriter w = new PacketWriter(256).u32(save.charId).u16(slot).wstr(save.name)
                .u32(0).u8(deleting ? 2 : 0).u32(deleting ? DELETE_STAMP : 0)
                .u8(save.job != null ? save.job : defaultJob).u8(save.gender != null ? save.gender : 2).u32(save.level)
                .u32(1).u8(look.get(0)).u8(look.get(1)).zeros(10);
        HexFormat hex = HexFormat.of();
        for (int s = 0; s < ChaSelectSerializer.WORN; s++) {
            String h = save.records.get(Integer.toString(s));
            w.bytes(wornLook(h == null ? null : hex.parseHex(h)));
        }
        return w.toBytes();
    }

    /**
     * a worn record reduced to the select-screen form (13/13 template records): avatar parts with sub 0x0002 keep
     * [05][item][0200][u8 colour]; any other item -> [01][item]; empty -> [00].
     */
    static byte[] wornLook(byte[] rec) {
        if (rec == null || rec.length == 0 || rec[0] == 0) {
            return new byte[] {0};
        }
        ItemRecord r = ItemRecord.parse(rec);
        if (r.sub() != null && r.sub() == 2) {
            return new PacketWriter(8).u8(5).u32(r.item()).u16(2).u8(rec[7]).toBytes();
        }
        return new PacketWriter(5).u8(1).u32(r.item()).toBytes();
    }

    public static byte[] prChaList(List<byte[]> entries) {
        PacketWriter w = PacketWriter.message("PrChaList").u32(0).u32(entries.size());
        entries.forEach(w::bytes);
        return w.toBytes();
    }

    public static byte[] prChaCreate(long result, byte[] entry) {
        return PacketWriter.message("PrChaCreate").u32(result).bytes(entry).toBytes();
    }

    public static byte[] prChaCheckName(long result) {
        return PacketWriter.message("PrChaCheckName").u32(result).toBytes();
    }

    public static byte[] prChaDelete(long result) {
        return PacketWriter.message("PrChaDelete").u32(result).u32(DELETE_STAMP).toBytes();
    }

    public static byte[] prChaRestore(long result) {
        return PacketWriter.message("PrChaRestore").u32(result).toBytes();
    }
}
