package dev.everplanet.server.game;

import dev.everplanet.server.character.CashWallet;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.item.InventoryEntry;

import java.util.List;

/** test access to the package-private cash shop / social answer builders (T3FormsTest). */
public final class CashShopHandlersAccess {

    private CashShopHandlersAccess() {
    }

    public static byte[] check(boolean send) {
        return CashShopHandlers.checkAnswer(send);
    }

    public static byte[] balance(long cash) {
        return CashShopHandlers.balanceAnswer(cash);
    }

    public static byte[] ep(long ep) {
        return CashShopHandlers.epRefresh(ep);
    }

    public static byte[] inventory(String owner, List<CashWallet.Box> boxes) {
        return CashShopHandlers.inventoryAnswer(owner, boxes);
    }

    public static byte[] record(boolean wearable, long item, long serial, boolean unsealed) {
        return CashShopHandlers.record(wearable, item, serial, unsealed);
    }

    public static byte[] pickUp(List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrCsPickUpOnce").u32(0).u32(0), entries, null).toBytes();
    }

    public static byte[] unseal(int slot, long serial, byte[] entry) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrInvenUnsealCashItem").u32(0).u32(slot).u64(serial), List.of(entry), null).toBytes();
    }

    public static byte[] swap(int slot, long ep) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrCsItemSwapWithEp").u32(0), List.of(InventoryEntry.remove(slot, -1)), null).u32(ep).toBytes();
    }

    public static byte[] echo(String cls, byte[] body, int result) {
        return CashShopHandlers.echo(cls, body, result).toBytes();
    }

    public static byte[] guildSearch(long page) {
        return SocialHandlers.guildSearch(page);
    }

    public static byte[] dungeonRanking(byte[] request) {
        return SocialHandlers.dungeonRanking(request);
    }

    public static byte[] cardDeckSlot(int slot) {
        return SocialHandlers.cardDeckSlot(slot);
    }

    public static byte[] esaleSearch(int page, String seller, List<dev.everplanet.server.character.Consignments.Sale> sales) {
        return EsaleHandlers.searchAnswer(page, seller, sales);
    }

    public static byte[] esaleMySales(String seller, List<dev.everplanet.server.character.Consignments.Sale> sales) {
        return EsaleHandlers.mySales(seller, sales);
    }

    public static byte[] esaleRegister(String seller, dev.everplanet.server.character.Consignments.Sale s, List<byte[]> entries) {
        return EsaleHandlers.registerAnswer(seller, s, entries);
    }

    public static byte[] esaleRefused(long id) {
        return EsaleHandlers.refused(id);
    }

    public static long esaleCancelFee(long price) {
        return EsaleHandlers.cancelFee(price);
    }

    public static byte[] epPurchase(byte[] body, byte[] entry, long ep) {
        return StatArchive.inventoryBlock(CashShopHandlers.echo("PrCsPurchaseItemByEp", body, 0), List.of(entry), null).u32(ep).toBytes();
    }
}
