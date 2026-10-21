package dev.everplanet.server.game;

import dev.everplanet.server.cashshop.CashShopData;
import dev.everplanet.server.character.CashWallet;
import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.Equipment;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.session.ServerContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Cash shop (T3 2nd capture, every answer rebuilt from its field values; the Python reference replayed T1 answers).
 * <pre>
 * PqCsCheckProducts [u32][u32 1][u64 version][u32] -> PrCsCheckProducts [u32 send][u32 1][u64 version][u32 0]
 *        send 1 (client without the list) + PdCsSendProductsInfo x 18 [u32 i][u32 n][u8 1][u32 len][data]; else 0
 * PqCsGetBalance -> PrCsGetBalance [u32 0][u64 cash] + PdCsEpRefresh [u32 ep]
 * PqCsGetInventory -> PrCsGetInventory [u32 0][n] box: [u32 box][u32 product][u8 0][wstr owner][u32 kind (4 package,
 *        1 single)][wstr single item id][19 B 0][n] ([u32 item][wstr ""][u32 1][wstr item id][9 B 0]) x n
 * PqCsPurchaseItem [u32 1][u32 product][u32 count][u16 0] -> PrCsPurchaseItem [request][u32 0]  (box added)
 * PqCsPickUpOnce [u32 box][u32 product] -> PrCsPickUpOnce [u32 0][u32 0][inventory block] (sealed records, bag 1200)
 * PqCsRefund [u32 box][u32 product] -> PrCsRefund [u32 0] (cash back)
 * PqCsPurchaseItemByEp (as cash) -> PrCsPurchaseItemByEp [request][u32 0][inventory block][u32 ep] + PdCsEpRefresh
 * PqInvenUnsealCashItem [u32 slot][u64 serial] -> PrInvenUnsealCashItem [u32 0][u32 slot][u64 serial][block: kind 7]
 * PqCsItemSwapWithEp [u32 1][u32 slot] -> PrCsItemSwapWithEp [u32 0][block: kind 5 -1][u32 ep] + PdCsEpRefresh (+100)
 * PqCsCheckGiftTarget [wstr name] -> PrCsCheckGiftTarget [u32 0][wstr name][u32 id][u8 3][u8 2][u8 100]
 * PqCsPurchaseGift [u32 id][wstr name][wstr text][u32 1][u32 product][u32 1][u16 0] -> PrCsPurchaseGift [u32 0]
 * </pre>
 * Item records: sealed = [flags 0x09 | 0x84 for wearable][item]([u16 0x18][u8 0][u8 0])[u64 serial]([vint 100]);
 * unsealed / EP bought = flag 0x40 [u32 1] after the serial (client reader order). Serial = 0x0001_0000_0000_0000 | n.
 * Failures (short balance, unknown product / target, full bag) never appeared in T3: answered with result 1 (GUESS).
 */
public final class CashShopHandlers {

    static final int CASH_BAG = 1200;
    /** EP for swapping one unsealed cash item (T3 2/2: +100 for a 1,000 and a 500 product). */
    static final long SWAP_EP = 100;

    private final ServerContext ctx;

    public CashShopHandlers(ServerContext ctx) {
        this.ctx = ctx;
    }

    public void register(MessageDispatcher d) {
        d.register("PqCsCheckProducts", (c, b) -> checkProducts(c.game(), b))
                .register("PqCsGetBalance", (c, b) -> balance(c.game()))
                .register("PqCsGetInventory", (c, b) -> c.game().send("PrCsGetInventory", inventoryAnswer(c.game().player()), "gen(cash inventory)"))
                .register("PqCsPurchaseItem", (c, b) -> purchase(c.game(), b))
                .register("PqCsPickUpOnce", (c, b) -> pickUp(c.game(), b))
                .register("PqCsRefund", (c, b) -> refund(c.game(), b))
                .register("PqCsPurchaseItemByEp", (c, b) -> purchaseByEp(c.game(), b))
                .register("PqInvenUnsealCashItem", (c, b) -> unseal(c.game(), b))
                .register("PqCsItemSwapWithEp", (c, b) -> swap(c.game(), b))
                .register("PqCsCheckGiftTarget", (c, b) -> giftTarget(c.game(), b))
                .register("PqCsPurchaseGift", (c, b) -> gift(c.game(), b));
    }

    // ---- answers ------------------------------------------------------------------------------------------------------

    static byte[] checkAnswer(boolean send) {
        return PacketWriter.message("PrCsCheckProducts").u32(send ? 1 : 0).u32(1).u64(CashShopData.VERSION).u32(0).toBytes();
    }

    static byte[] fragment(int index, int total, byte[] data) {
        return PacketWriter.message("PdCsSendProductsInfo").u32(index).u32(total).u8(1).u32(data.length).bytes(data).toBytes();
    }

    static byte[] balanceAnswer(long cash) {
        return PacketWriter.message("PrCsGetBalance").u32(0).u64(cash).toBytes();
    }

    static byte[] epRefresh(long ep) {
        return PacketWriter.message("PdCsEpRefresh").u32(ep).toBytes();
    }

    static byte[] inventoryAnswer(PlayerCharacter pc) {
        return inventoryAnswer(pc.name(), pc.wallet().boxes());
    }

    static byte[] inventoryAnswer(String owner, List<CashWallet.Box> boxes) {
        PacketWriter w = PacketWriter.message("PrCsGetInventory").u32(0).u32(boxes.size());
        for (CashWallet.Box b : boxes) {
            boolean single = b.items().size() == 1;
            w.u32(b.id()).u32(b.product()).u8(0).wstr(owner).u32(single ? 1 : 4).wstr(single ? Long.toString(b.items().get(0)) : "")
                    .zeros(19).u32(b.items().size());
            for (long it : b.items()) {
                w.u32(it).wstr("").u32(1).wstr(Long.toString(it)).zeros(9);
            }
        }
        return w.toBytes();
    }

    /** the request after the class hash, then the u32 result (PrCsPurchaseItem / ByEp / Gift echo form). */
    static PacketWriter echo(String cls, byte[] body, int result) {
        return PacketWriter.message(cls).bytes(Arrays.copyOfRange(body, 4, body.length)).u32(result);
    }

    /** a cash item record (T3 forms, see the class comment). */
    static byte[] record(boolean wearable, long item, long serial, boolean unsealed) {
        PacketWriter w = new PacketWriter(32).u8((wearable ? 0x8d : 0x09) | (unsealed ? 0x40 : 0)).u32(item);
        if (wearable) {
            w.u16(0x18).u8(0).u8(0);
        }
        w.u64(serial);
        if (unsealed) {
            w.u32(1);
        }
        if (wearable) {
            w.vint(100);
        }
        return w.toBytes();
    }

    // ---- handlers -----------------------------------------------------------------------------------------------------

    void checkProducts(GameSession s, byte[] body) {
        CashShopData data = s.data().cashShop();
        long version = body.length >= 20 ? new PacketReader(body, 12).u64() : 0;
        boolean send = version != CashShopData.VERSION && data.available();
        s.send("PrCsCheckProducts", checkAnswer(send), "gen(cash shop check: client version " + Long.toHexString(version)
                + (send ? ", list sent" : ", list held") + ", T3 form)");
        if (send) {
            List<byte[]> frags = data.fragments();
            for (int i = 0; i < frags.size(); i++) {
                s.quiet("PdCsSendProductsInfo", fragment(i, frags.size(), frags.get(i)));
            }
            s.log("PdCsSendProductsInfo x" + frags.size() + ": " + data.productCount() + " products (T3 list bytes)");
        }
        s.mark("CASH_SHOP");
    }

    void balance(GameSession s) {
        CashWallet w = s.player().wallet();
        s.send("PrCsGetBalance", balanceAnswer(w.cash()), "gen(cash " + w.cash() + ")");
        s.send("PdCsEpRefresh", epRefresh(w.ep()), "gen(EP " + w.ep() + ")");
    }

    void purchase(GameSession s, byte[] body) {
        if (body.length < 16) {
            return;
        }
        PacketReader r = new PacketReader(body, 8);
        long product = r.u32();
        int count = (int) Math.max(1, r.u32());
        CashShopData.Product p = s.data().cashShop().product(product);
        CashWallet w = s.player().wallet();
        if (p == null || p.items().isEmpty() || !w.spendCash(p.price() * count)) {
            s.send("PrCsPurchaseItem", echo("PrCsPurchaseItem", body, 1).toBytes(), "gen(cash purchase " + product + " refused: "
                    + (p == null ? "unknown product" : "cash " + w.cash()) + ", result 1 GUESS)");
            return;
        }
        for (int i = 0; i < count; i++) {
            w.addBox(product, p.price(), p.items());
        }
        s.send("PrCsPurchaseItem", echo("PrCsPurchaseItem", body, 0).toBytes(), "gen(cash purchase " + product + " x" + count + " -" + p.price() * count + ", T3 form)");
        cashBought(s, p, count);
        s.save("cash purchase");
    }

    /** achievement kind 8 cashItemClassBuy [ItemClass] ('캐시 모자 구입 또는 선물하기' [45], hair [88], vault ticket [80]) per item bought. */
    private static void cashBought(GameSession s, CashShopData.Product p, int count) {
        for (long it : p.items()) {
            Integer cls = s.data().items().itemClass(it);
            if (cls != null) {
                AchievementHandlers.count(s, AchievementHandlers.CASH_CLASS_BUY, cls, count, false);
            }
        }
    }

    /** puts cash items into the cash bag; null when it has too few free slots (nothing added). */
    private static List<byte[]> addCashItems(GameSession s, List<Long> items, boolean unsealed) {
        PlayerCharacter pc = s.player();
        Inventory inv = pc.inventory();
        List<Integer> free = new ArrayList<>();
        for (int slot = CASH_BAG; slot < CASH_BAG + inv.bagSize(CASH_BAG) && free.size() < items.size(); slot++) {
            if (inv.itemAt(slot) == null) {
                free.add(slot);
            }
        }
        if (free.size() < items.size()) {
            return null;
        }
        List<byte[]> ents = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            long item = items.get(i);
            byte[] rec = record(!Equipment.equipSlots(s.data().items(), item).isEmpty(), item, pc.wallet().nextSerial(), unsealed);
            inv.put(free.get(i), item, 1, rec);
            ents.add(InventoryEntry.setRecord(free.get(i), rec));
        }
        return ents;
    }

    void pickUp(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        long box = new PacketReader(body, 4).u32();
        CashWallet w = s.player().wallet();
        CashWallet.Box b = w.takeBox(box);
        List<byte[]> ents = b == null ? null : addCashItems(s, b.items(), false);
        if (ents == null) {
            if (b != null) {
                w.addBoxBack(b);
            }
            s.send("PrCsPickUpOnce", PacketWriter.message("PrCsPickUpOnce").u32(1).u32(0).toBytes(),
                    "gen(cash pick up box " + box + " refused: " + (b == null ? "no such box" : "cash bag full") + ", GUESS form)");
            return;
        }
        s.send("PrCsPickUpOnce", StatArchive.inventoryBlock(PacketWriter.message("PrCsPickUpOnce").u32(0).u32(0), ents, null).toBytes(),
                "gen(cash pick up box " + box + ": " + b.items() + ", T3 form)");
        s.save("cash pick up");
    }

    void refund(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        long box = new PacketReader(body, 4).u32();
        CashWallet w = s.player().wallet();
        CashWallet.Box b = w.takeBox(box);
        if (b == null) {
            s.send("PrCsRefund", PacketWriter.message("PrCsRefund").u32(1).toBytes(), "gen(refund box " + box + ": no such box, result 1 GUESS)");
            return;
        }
        w.setCash(w.cash() + b.paid());
        s.send("PrCsRefund", PacketWriter.message("PrCsRefund").u32(0).toBytes(), "gen(refund box " + box + " +" + b.paid() + ", T3 form)");
        s.save("cash refund");
    }

    void purchaseByEp(GameSession s, byte[] body) {
        if (body.length < 16) {
            return;
        }
        long product = new PacketReader(body, 8).u32();
        CashShopData.Product p = s.data().cashShop().product(product);
        CashWallet w = s.player().wallet();
        List<byte[]> ents = null;
        if (p != null && !p.items().isEmpty() && w.ep() >= p.price()) {
            ents = addCashItems(s, p.items(), true);
        }
        if (ents == null) {
            s.send("PrCsPurchaseItemByEp", echo("PrCsPurchaseItemByEp", body, 1).toBytes(), "gen(EP purchase " + product + " refused (EP "
                    + w.ep() + "), result 1 GUESS)");
            return;
        }
        w.spendEp(p.price());
        PacketWriter out = StatArchive.inventoryBlock(echo("PrCsPurchaseItemByEp", body, 0), ents, null).u32(w.ep());
        s.send("PrCsPurchaseItemByEp", out.toBytes(), "gen(EP purchase " + product + " -" + p.price() + ", T3 form)");
        s.send("PdCsEpRefresh", epRefresh(w.ep()), "gen(EP " + w.ep() + ")");
        cashBought(s, p, 1);
        s.save("EP purchase");
    }

    void unseal(GameSession s, byte[] body) {
        if (body.length < 16) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long serial = r.u64();
        Inventory inv = s.player().inventory();
        Long item = inv.itemAt(slot);
        if (item == null) {
            s.log("PqInvenUnsealCashItem slot " + slot + ": empty - not answered");
            return;
        }
        byte[] rec = record(!Equipment.equipSlots(s.data().items(), item).isEmpty(), item, serial, true);
        inv.put(slot, item, 1, rec);
        PacketWriter w = PacketWriter.message("PrInvenUnsealCashItem").u32(0).u32(slot).u64(serial);
        s.send("PrInvenUnsealCashItem", StatArchive.inventoryBlock(w, List.of(InventoryEntry.update(slot, rec)), null).toBytes(),
                "gen(unseal slot " + slot + " item " + item + ", T3 form)");
        s.save("unseal");
    }

    void swap(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        int slot = (int) new PacketReader(body, 8).u32();
        Inventory inv = s.player().inventory();
        if (inv.itemAt(slot) == null || slot < CASH_BAG || slot >= CASH_BAG + inv.bagSize(CASH_BAG)) {
            s.log("PqCsItemSwapWithEp slot " + slot + ": no cash item - not answered");
            return;
        }
        long item = inv.itemAt(slot);
        inv.remove(slot, 1);
        CashWallet w = s.player().wallet();
        w.addEp(SWAP_EP);
        PacketWriter out = StatArchive.inventoryBlock(PacketWriter.message("PrCsItemSwapWithEp").u32(0), List.of(InventoryEntry.remove(slot, -1)), null)
                .u32(w.ep());
        s.send("PrCsItemSwapWithEp", out.toBytes(), "gen(swap " + item + " slot " + slot + " for " + SWAP_EP + " EP, T3 form)");
        s.send("PdCsEpRefresh", epRefresh(w.ep()), "gen(EP " + w.ep() + ")");
        s.save("EP swap");
    }

    /** another character of this account by name (the only possible gift receivers on a single-player server). */
    private CharacterSave receiver(GameSession s, String name) {
        return ctx.character().otherByName(s.player().charId(), name);
    }

    void giftTarget(GameSession s, byte[] body) {
        String name = body.length >= 8 ? new PacketReader(body, 4).wstr() : "";
        CharacterSave t = receiver(s, name);
        if (t == null) {
            s.send("PrCsCheckGiftTarget", PacketWriter.message("PrCsCheckGiftTarget").u32(1).wstr(name).u32(0).u8(0).u8(0).u8(0).toBytes(),
                    "gen(gift target '" + name + "': not a character of this account, result 1 GUESS)");
            return;
        }
        s.send("PrCsCheckGiftTarget", PacketWriter.message("PrCsCheckGiftTarget").u32(0).wstr(name).u32(t.charId)
                        .u8(t.job == null ? 0 : t.job).u8(2).u8(t.level).toBytes(),
                "gen(gift target '" + name + "' = " + t.charId + ", T3 form; bytes after the id read as job / 2 / level - GUESS)");
    }

    void gift(GameSession s, byte[] body) {
        PacketReader r = new PacketReader(body, 4);
        r.u32();
        String name = r.wstr();
        String text = r.wstr();
        r.u32();
        long product = r.u32();
        CashShopData.Product p = s.data().cashShop().product(product);
        CharacterSave t = receiver(s, name);
        CashWallet w = s.player().wallet();
        if (t == null || p == null || p.items().isEmpty() || !w.spendCash(p.price())) {
            s.send("PrCsPurchaseGift", PacketWriter.message("PrCsPurchaseGift").u32(1).toBytes(), "gen(gift " + product + " to '" + name + "' refused, result 1 GUESS)");
            return;
        }
        CashWallet.giftTo(t, product, p.price(), p.items());
        ctx.character().store().save(t, "cash gift from " + s.player().name());
        s.send("PrCsPurchaseGift", PacketWriter.message("PrCsPurchaseGift").u32(0).toBytes(),
                "gen(gift " + product + " to " + t.charId + " '" + name + "' (" + text + ") -" + p.price() + ", T3 form)");
        s.save("cash gift");
    }
}
