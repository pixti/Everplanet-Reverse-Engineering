package dev.everplanet.server.character;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Cash shop state of a character (T3 2nd capture; Java-only save keys {@code cash}, {@code ep}, {@code cash_boxes},
 * {@code cash_serial}). A box = one purchase waiting in the cash inventory (PrCsGetInventory), taken out by
 * PqCsPickUpOnce or refunded by PqCsRefund. Start values = the T3 test account (cash 30,000,000, EP 1,000).
 */
public final class CashWallet {

    public static final long START_CASH = 30_000_000L;
    public static final long START_EP = 1_000L;

    /** one purchase in the cash inventory: box number (T3 225, 226, ..), product, paid cash, items. */
    public record Box(long id, long product, long paid, List<Long> items) {
    }

    private long cash = START_CASH;
    private long ep = START_EP;
    private long nextBox = 225;                    // T3: the first box of the account was 225 (0xe1)
    private long nextSerial = 0xd5;                // T3: item serials 0x0001_0000_0000_00d5 ..
    private final Map<Long, Box> boxes = new TreeMap<>();

    public synchronized long cash() {
        return cash;
    }

    public synchronized long ep() {
        return ep;
    }

    public synchronized void setCash(long v) {
        cash = Math.max(0, v);
    }

    public synchronized void setEp(long v) {
        ep = Math.max(0, v);
    }

    /** takes cash; false when the balance is short. */
    public synchronized boolean spendCash(long n) {
        if (n > cash) {
            return false;
        }
        cash -= n;
        return true;
    }

    public synchronized boolean spendEp(long n) {
        if (n > ep) {
            return false;
        }
        ep -= n;
        return true;
    }

    public synchronized void addEp(long n) {
        ep += n;
    }

    public synchronized Box addBox(long product, long paid, List<Long> items) {
        Box b = new Box(nextBox++, product, paid, List.copyOf(items));
        boxes.put(b.id(), b);
        return b;
    }

    /** puts a taken box back (pick up failed). */
    public synchronized void addBoxBack(Box b) {
        boxes.put(b.id(), b);
    }

    /** a gift into another character's save: a box in its cash inventory (T3: the receiving side never captured). */
    public static void giftTo(CharacterSave s, long product, long paid, List<Long> items) {
        CashWallet w = new CashWallet();
        w.load(s);
        w.addBox(product, paid, items);
        w.save(s);
    }

    public synchronized Box takeBox(long id) {
        return boxes.remove(id);
    }

    public synchronized List<Box> boxes() {
        return new ArrayList<>(boxes.values());
    }

    /** a new item serial, T3 form 0x0001_0000_0000_0000 | n. */
    public synchronized long nextSerial() {
        return 1L << 48 | nextSerial++;
    }

    void load(CharacterSave s) {
        if (s.cash != null) {
            cash = s.cash;
        }
        if (s.ep != null) {
            ep = s.ep;
        }
        if (s.cashSerial != 0) {
            nextSerial = s.cashSerial;
        }
        if (s.cashBoxes != null) {
            for (CharacterSave.SavedCashBox b : s.cashBoxes) {
                boxes.put(b.id, new Box(b.id, b.product, b.paid, b.items == null ? List.of() : List.copyOf(b.items)));
                nextBox = Math.max(nextBox, b.id + 1);
            }
        }
        if (s.cashBoxNext != 0) {
            nextBox = Math.max(nextBox, s.cashBoxNext);
        }
    }

    synchronized void save(CharacterSave s) {
        s.cash = cash;
        s.ep = ep;
        s.cashSerial = nextSerial;
        s.cashBoxNext = nextBox;
        s.cashBoxes = new ArrayList<>();
        for (Box b : boxes.values()) {
            CharacterSave.SavedCashBox x = new CharacterSave.SavedCashBox();
            x.id = b.id();
            x.product = b.product();
            x.paid = b.paid();
            x.items = new ArrayList<>(b.items());
            s.cashBoxes.add(x);
        }
    }
}
