package dev.everplanet.server.character;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Consignment (위탁판매) listings of a character (T3 2nd capture; Java-only save keys {@code sales}, {@code sale_next}).
 * Listing id = state << 56 | n (T3: 0x01.. listed, 0x02.. after PdEsaleStateChanged).
 */
public final class Consignments {

    public static final long LISTED = 1L << 56;

    /** one listing: id, item record, total price, price per item, wire time of the registration. */
    public record Sale(long id, byte[] record, long price, long unit, long time) {
    }

    private final Map<Long, Sale> sales = new TreeMap<>();
    private long next = 1;

    public synchronized Sale add(byte[] record, long price, long unit, long time) {
        Sale s = new Sale(LISTED | next++, record, price, unit, time);
        sales.put(s.id(), s);
        return s;
    }

    public synchronized void addBack(Sale s) {
        sales.put(s.id(), s);
    }

    public synchronized Sale take(long id) {
        return sales.remove(id);
    }

    public synchronized List<Sale> all() {
        return new ArrayList<>(sales.values());
    }

    void load(CharacterSave s) {
        next = Math.max(1, s.saleNext);
        if (s.sales != null) {
            for (CharacterSave.SavedSale x : s.sales) {
                sales.put(x.id, new Sale(x.id, HexFormat.of().parseHex(x.record), x.price, x.unit, x.time));
                next = Math.max(next, (x.id & 0xffffffffffffL) + 1);
            }
        }
    }

    synchronized void save(CharacterSave s) {
        s.saleNext = next;
        s.sales = new ArrayList<>();
        for (Sale x : sales.values()) {
            CharacterSave.SavedSale y = new CharacterSave.SavedSale();
            y.id = x.id();
            y.record = HexFormat.of().formatHex(x.record());
            y.price = x.price();
            y.unit = x.unit();
            y.time = x.time();
            s.sales.add(y);
        }
    }
}
