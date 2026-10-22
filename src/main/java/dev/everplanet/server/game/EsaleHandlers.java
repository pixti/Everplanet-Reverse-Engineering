package dev.everplanet.server.game;

import dev.everplanet.server.character.Consignments;
import dev.everplanet.server.character.Mailbox;
import dev.everplanet.server.character.PlayerCharacter;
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
import java.util.Arrays;
import java.util.List;

/**
 * Consignment sale (위탁판매, T3 2nd capture; T1 only listed its live market at login).
 * <pre>
 * sale     [u64 id = state << 56 | n][wstr seller][item record][u32 total price][u32 price per item][u32 wire time]
 * PqEsaleSearch [.. filters ..][u8 page][u8 0] -> PrEsaleSearch [u32 page][u8 0][u32 total][u32 n] sale x n
 * PqEsaleQueryMySales                         -> PrEsaleQueryMySales [n] sale x n
 * PqEsaleLatestPrice [u32 item][8 B]          -> PrEsaleLatestPrice [request][u32 0]   (no trade history: 0)
 * PqEsaleRegister [u16 slot][u16 ?][u32 total price] -> PrEsaleRegister [u32 0][sale][block: kind 5 slot -1]
 * PqEsaleItemOperation [u64 id][u8 op][u32 price][item record]   op 202 = cancel (T3 1/1: the item back + money -6
 *        for 1,170 = 0.5% rounded up), 203 = sold money, 204 = expired item (T3 patch notes; never reached here)
 *        -> PrEsaleItemOperation [u32 0][u64 id][block] / refusal [u32 507][u64 id][15 B 0][u8 0] (T3 form)
 * </pre>
 * A single-player server has no buyers: listings stay until cancelled; search shows the player's own listings
 * (T3 did the same with its one player), filters ignored. The T3 success block carried 0x12 after the mask where
 * every other Pr block has 0 - written as 0 here.
 */
public final class EsaleHandlers {

    static final int OP_CANCEL = 202;
    static final int REFUSED = 507;

    public void register(MessageDispatcher d) {
        d.register("PqEsaleSearch", (c, b) -> search(c.game(), b))
                .register("PqEsaleQueryMySales", (c, b) -> c.game().send("PrEsaleQueryMySales", mySales(c.game().player()), "gen(my sales, T3 form)"))
                .register("PqEsaleLatestPrice", (c, b) -> c.game().send("PrEsaleLatestPrice",
                        PacketWriter.message("PrEsaleLatestPrice").bytes(Arrays.copyOfRange(b, 4, b.length)).u32(0).toBytes(), "gen(latest price 0, T3 form)"))
                .register("PqEsaleRegister", (c, b) -> register(c.game(), b, LocalDateTime.now()))
                .register("PqEsaleItemOperation", (c, b) -> operation(c.game(), b));
    }

    static PacketWriter sale(PacketWriter w, String seller, Consignments.Sale s) {
        return w.u64(s.id()).wstr(seller).bytes(s.record()).u32(s.price()).u32(s.unit()).u32(s.time());
    }

    static byte[] searchAnswer(int page, String seller, List<Consignments.Sale> sales) {
        PacketWriter w = PacketWriter.message("PrEsaleSearch").u32(page).u8(0).u32(sales.size()).u32(sales.size());
        sales.forEach(s -> sale(w, seller, s));
        return w.toBytes();
    }

    static byte[] mySales(PlayerCharacter pc) {
        return mySales(pc.name(), pc.consignments().all());
    }

    static byte[] mySales(String seller, List<Consignments.Sale> all) {
        PacketWriter w = PacketWriter.message("PrEsaleQueryMySales").u32(all.size());
        all.forEach(s -> sale(w, seller, s));
        return w.toBytes();
    }

    static byte[] registerAnswer(String seller, Consignments.Sale s, List<byte[]> entries) {
        return StatArchive.inventoryBlock(sale(PacketWriter.message("PrEsaleRegister").u32(0), seller, s), entries, null).toBytes();
    }

    static byte[] refused(long id) {
        return PacketWriter.message("PrEsaleItemOperation").u32(REFUSED).u64(id).zeros(16).toBytes();
    }

    /** cancel fee: 0.5% rounded up (T3 1,170 -> 6). */
    static long cancelFee(long price) {
        return (price + 199) / 200;
    }

    void search(GameSession s, byte[] body) {
        int page = body.length >= 2 ? body[body.length - 2] & 0xff : 1;
        PlayerCharacter pc = s.player();
        s.send("PrEsaleSearch", searchAnswer(page, pc.name(), pc.consignments().all()), "gen(consignment search page " + page + ": own listings only, T3 form)");
    }

    void register(GameSession s, byte[] body, LocalDateTime now) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = r.u16();
        r.u16();
        long price = r.u32();
        PlayerCharacter pc = s.player();
        Inventory inv = pc.inventory();
        Long item = inv.itemAt(slot);
        if (item == null || price <= 0) {
            s.log("PqEsaleRegister slot " + slot + " price " + price + ": nothing to sell - not answered");
            return;
        }
        // K reader 0x617750: [u32 code][u8 has sale][sale][archive] - a refusal carries no sale. 510 = a dated item
        // (esale_CannotRegisterExpirableItem), 595 = a locked one (ItemLock: no trade - LIKELY code)
        int refuse = inv.expireAt(slot) != null ? ResultCodes.ESALE_CANNOT_REGISTER_EXPIRABLE
                : inv.locked(slot, now) ? ResultCodes.ITEM_LOCK_CANNOT_LOCKED_ITEM_CHANGE : 0;
        if (refuse != 0) {
            s.send("PrEsaleRegister", PacketWriter.message("PrEsaleRegister").u32(refuse).u8(0).zeros(16).toBytes(),
                    "gen(consignment of slot " + slot + " (" + item + ") refused " + refuse + ")");
            return;
        }
        int count = inv.countAt(slot);
        byte[] rec = inv.recordAt(slot);
        if (rec == null) {
            rec = ItemRecord.create(item, count, s.data().items().maxDurability(item));
        }
        inv.remove(slot, count);
        Consignments.Sale sale = pc.consignments().add(rec, price, Math.max(1, price / count), Mailbox.wireTime(now));
        s.send("PrEsaleRegister", registerAnswer(pc.name(), sale, List.of(InventoryEntry.remove(slot, -1))),
                "gen(consignment " + Long.toHexString(sale.id()) + ": " + item + " x" + count + " for " + price + ", T3 form)");
        s.save("consignment register");
    }

    void operation(GameSession s, byte[] body) {
        if (body.length < 13) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long id = r.u64();
        int op = r.u8();
        PlayerCharacter pc = s.player();
        Consignments.Sale sale = op == OP_CANCEL ? pc.consignments().take(id) : null;
        if (sale == null) {
            s.send("PrEsaleItemOperation", refused(id), "gen(consignment " + Long.toHexString(id) + " op " + op + " refused 507: "
                    + (op == OP_CANCEL ? "no such listing" : "nothing sold or expired on a single-player server") + ", T3 form)");
            return;
        }
        ItemRecord ir = ItemRecord.parse(sale.record());
        Integer slot = pc.inventory().putFirstFree(ir.item(), ir.count(), sale.record());
        if (slot == null) {
            pc.consignments().addBack(sale);
            s.send("PrEsaleItemOperation", refused(id), "gen(consignment cancel refused: bag full, 507)");
            return;
        }
        long fee = cancelFee(sale.price());
        List<byte[]> ents = new ArrayList<>();
        ents.add(InventoryEntry.setRecord(slot, sale.record()));
        if (fee > 0 && pc.inventory().money() >= fee) {
            ents.add(pc.inventory().moneyDelta(-fee));
        }
        PacketWriter w = PacketWriter.message("PrEsaleItemOperation").u32(0).u64(id);
        s.send("PrEsaleItemOperation", StatArchive.inventoryBlock(w, ents, null).toBytes(),
                "gen(consignment " + Long.toHexString(id) + " cancelled: item back to slot " + slot + ", fee " + fee + ", T3 form)");
        s.save("consignment cancel");
    }
}
