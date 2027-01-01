package dev.everplanet.server.game;

import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.Mailbox;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.item.ItemExpiry;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.mail.AttendanceData;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.session.ServerContext;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Mail and attendance (T3 2nd capture; the Python reference sent an empty post box).
 * <pre>
 * post header  [u8 id][wstr sender][u32 0][wstr title][u32 sent][u32 expire]
 * PdOnOpenPostBox  [u32 0][n] (header [u32 0][u8 read][u32 kind] (kind 1: [u32 item][u32 0][u8 0][u32 count])) x n
 * PqPostRead [u32 id] -> PrPostRead [u8 1] header [u8 read][wstr body][u32 0][u8 0][u32 kind] (kind 1: [u8 0][record])
 * PqPostGetAllAttachments [u32 id] -> PrPostChanged [u32 0][u8 1] header [u8 read][wstr body][u32 0][u8 0][u32 0]
 *                                     [inventory block with the attachment]
 * PqPostDiscardAll -> PrPostDiscardAll [u32 0]
 * PqPostGetAttachedItem / PqPostGetAttachedMoney [u32 id] -> as PqPostGetAllAttachments (single-attachment posts here: money
 *        sent between characters goes straight to the marble, so a post carries no money part)
 * PqPostDiscard [u32 id] -> PrPostDiscard [u64 id] (GUESS: the discarded post's id, the reader takes 8 raw bytes)
 * PdPostUnreadList [n] ([u8 id][wstr sender][wstr title][u32 sent]) x n
 * PqAttendanceReward [u8 kind][3 B] -> PrAttendanceReward [u32 0][15 B 0][u8 0]   (T3 4/4), the reward comes by post
 * </pre>
 * Kind 3 of a post box element (T3 1 post, no payload) is not generated.
 * <pre>
 * PqPostSend [wstr to][wstr title][wstr body][u32 money][n][u32 slot x n] -> PrPostSend [u32 0][inventory block:
 *        money -(money + fee) in entries of at most 2,000,000 (T3 2/2), kind 5 [slot][count] per sent slot]
 * </pre>
 * Receivers = the account's other characters (single-player server): each item becomes one post, the money goes
 * straight to the receiver's marble with a post naming it. Fee = 1% rounded up (T3 454,543 -> 4,546; the other T3
 * sample charged 4% - rule UNKNOWN). Unknown receiver / short money: [u32 1] (GUESS, T3 had no failure).
 */
public final class MailHandlers {

    static final long MONEY_ENTRY_MAX = 2_000_000;

    private final ServerContext ctx;

    public MailHandlers(ServerContext ctx) {
        this.ctx = ctx;
    }

    static final String ATTENDANCE_SENDER = "출석 체크";
    static final String ATTENDANCE_TITLE = "출석 보상";
    static final String ATTENDANCE_BODY = "오늘의 출석 보상입니다.";
    static final String BONUS_TITLE = "누적 출석 보상";

    public void register(MessageDispatcher d) {
        d.register("PqAttendanceReward", (c, b) -> attendance(c.game(), LocalDateTime.now()))
                .register("PqPostRead", (c, b) -> read(c.game(), b))
                .register("PqPostGetAllAttachments", (c, b) -> takeAttachment(c.game(), b))
                .register("PqPostDiscardAll", (c, b) -> discardAll(c.game()))
                .register("PqPostGetAttachedItem", (c, b) -> takeAttachment(c.game(), b))
                .register("PqPostGetAttachedMoney", (c, b) -> takeAttachment(c.game(), b))
                .register("PqPostDiscard", (c, b) -> discard(c.game(), b))
                .register("PqPostSend", (c, b) -> send(c.game(), b, LocalDateTime.now()));
    }

    private static PacketWriter header(PacketWriter w, Mailbox.Post p) {
        return w.u8(p.id()).wstr(p.sender()).u32(0).wstr(p.title()).u32(p.sent()).u32(p.expire());
    }

    static byte[] postBox(List<Mailbox.Post> posts) {
        PacketWriter w = PacketWriter.message("PdOnOpenPostBox").u32(0).u32(posts.size());
        for (Mailbox.Post p : posts) {
            header(w, p).u32(0).u8(p.read() ? 1 : 0);
            if (p.item() != 0) {
                w.u32(1).u32(p.item()).u32(0).u8(0).u32(p.count());
            } else {
                w.u32(0);
            }
        }
        return w.toBytes();
    }

    static byte[] readAnswer(Mailbox.Post p) {
        PacketWriter w = header(PacketWriter.message("PrPostRead").u8(1), p).u8(p.read() ? 1 : 0).wstr(p.body()).u32(0).u8(0);
        if (p.item() != 0) {
            w.u32(1).u8(0).bytes(ItemRecord.create(p.item(), p.count(), 0));
        } else {
            w.u32(0);
        }
        return w.toBytes();
    }

    static byte[] changedAnswer(Mailbox.Post p, List<byte[]> entries) {
        PacketWriter w = header(PacketWriter.message("PrPostChanged").u32(0).u8(1), p).u8(p.read() ? 1 : 0).wstr(p.body()).u32(0).u8(0).u32(0);
        return StatArchive.inventoryBlock(w, entries, null).toBytes();
    }

    static byte[] unreadList(List<Mailbox.Post> posts) {
        PacketWriter w = PacketWriter.message("PdPostUnreadList").u32(posts.size());
        posts.forEach(p -> w.u8(p.id()).wstr(p.sender()).wstr(p.title()).u32(p.sent()));
        return w.toBytes();
    }

    static final String REST_SENDER = "가방";
    static final String REST_TITLE = "받지 못한 아이템";
    static final String REST_BODY = "가방이 가득 차서 받지 못한 아이템입니다.";

    /**
     * what the full bags could not take of a grant nobody can refuse any more (reactor and monster scripts, dungeon chests, the
     * planet spring) goes into the post box. GUESS: the original's rule is UNKNOWN; the server invariant is that nothing is
     * lost. {@code record} = the exact item record of a single item with options, or null.
     */
    static void postRest(GameSession s, long item, int count, Integer itemExpire, byte[] record) {
        if (count <= 0) {
            return;
        }
        Mailbox box = s.player().mailbox();
        if (box.add(REST_SENDER, REST_TITLE, REST_BODY, item, count, itemExpire, record, LocalDateTime.now()) == null) {
            s.log("bags and post box full: item " + item + " x" + count + " LOST");
            return;
        }
        s.send("PdZoneEffect", GameMessages.zoneEffect(0, REST_TEXT, ""), "gen(bags full: item " + item + " x" + count + " -> post box, GUESS)");
        if (s.postBoxOpened()) {
            s.send("PdPostUnreadList", unreadList(box.unread()), "gen(unread posts after a full bag)");
        }
        s.save("bag rest to post");
    }

    static final String REST_TEXT = "가방이 가득 차서 우편함으로 보냈습니다.";

    /** the post box of the mailbox NPC service (14). */
    static void openPostBox(GameSession s) {
        s.setPostBoxOpened();
        List<Mailbox.Post> posts = s.player().mailbox().all();
        s.send("PdOnOpenPostBox", postBox(posts), "gen(post box: " + posts.size() + " posts, T3 form)");
    }

    /**
     * attendance: once per local day the month's DefaultReward arrives by post, plus the accumulated-day bonus of
     * AttendanceCalendarTable. GUESSES: calendar id = month; a second request on the same day only gets the empty
     * answer; the calendar window state is not sent (its message is UNKNOWN).
     */
    void attendance(GameSession s, LocalDateTime now) {
        s.send("PrAttendanceReward", PacketWriter.message("PrAttendanceReward").zeros(20).toBytes(), "gen(attendance, T3 form)");
        PlayerCharacter pc = s.player();
        Mailbox box = pc.mailbox();
        if (!box.attend(now.toLocalDate())) {
            s.log("attendance " + now.toLocalDate() + ": already checked today - no reward");
            return;
        }
        AttendanceData data = s.data().attendance();
        int month = now.getMonthValue();
        List<AttendanceData.Reward> rewards = new ArrayList<>();
        AttendanceData.Reward daily = data.daily(month);
        if (daily != null) {
            rewards.add(daily);
        }
        int days = box.attendedInMonth(now.toLocalDate());
        List<AttendanceData.Reward> bonus = data.accumulated(month, days);
        for (AttendanceData.Reward r : rewards) {
            box.add(ATTENDANCE_SENDER, ATTENDANCE_TITLE, ATTENDANCE_BODY, r.item(), r.count(), ItemExpiry.packed(r.expire(), now), now);
        }
        for (AttendanceData.Reward r : bonus) {
            box.add(ATTENDANCE_SENDER, BONUS_TITLE, days + "일 출석 보상입니다.", r.item(), r.count(), ItemExpiry.packed(r.expire(), now), now);
        }
        s.save("attendance");
        // K 0x7b2190 fills the 'postBox' window without a null check: a list of 1+ posts before the window exists crashes
        // the client (T3 #70, relog crash after a new-character reward post) - only after the post box was opened here
        if (s.postBoxOpened()) {
            s.send("PdPostUnreadList", unreadList(box.unread()), "gen(attendance day " + days + " of month " + month + ": " + rewards.size()
                    + " daily + " + bonus.size() + " bonus posts)");
        } else {
            s.log("attendance day " + days + ": " + (rewards.size() + bonus.size()) + " posts stored, PdPostUnreadList held back (post box not opened yet)");
        }
    }

    void read(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int id = (int) new PacketReader(body, 4).u32();
        Mailbox.Post p = s.player().mailbox().markRead(id);
        if (p == null) {
            s.log("PqPostRead " + id + ": no such post - not answered");
            return;
        }
        s.send("PrPostRead", readAnswer(p), "gen(post " + id + " read, T3 form)");
        s.save("post read");
    }

    /** the attachment goes into the bags; what does not fit stays on the post. */
    void takeAttachment(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int id = (int) new PacketReader(body, 4).u32();
        PlayerCharacter pc = s.player();
        Mailbox.Post p = pc.mailbox().get(id);
        if (p == null || p.item() == 0) {
            s.log("post attachment request " + id + ": no attachment - not answered");
            return;
        }
        Inventory.AddResult added = p.record() == null ? pc.inventory().add(p.item(), p.count(), p.itemExpire()) : addRecord(pc.inventory(), p);
        if (added.added() == 0) {
            s.log("post attachment request " + id + ": bags full - not answered");
            return;
        }
        Mailbox.Post taken = pc.mailbox().takeAttachment(id, added.added());
        s.send("PrPostChanged", changedAnswer(taken, added.entries()), "gen(post " + id + " attachment " + p.item() + " x" + added.added() + ", T3 form)");
        if (REST_TITLE.equals(p.title())) {
            s.loot().acquired(p.item());            // the grant itself did not count it
        }
        s.save("post attachment");
    }

    private static Inventory.AddResult addRecord(Inventory inv, Mailbox.Post p) {
        byte[] rec = java.util.HexFormat.of().parseHex(p.record());
        Integer slot = inv.putFirstFree(p.item(), 1, rec);
        return slot == null ? new Inventory.AddResult(List.of(), 0) : new Inventory.AddResult(List.of(InventoryEntry.setRecord(slot, rec)), 1);
    }

    /** money entries of at most 2,000,000 each (T3 split 35,925,310 into 17 x 2,000,000 + 1,925,310). */
    static List<byte[]> moneyEntries(long delta) {
        List<byte[]> out = new ArrayList<>();
        long left = delta;
        while (left != 0) {
            long part = Math.max(-MONEY_ENTRY_MAX, Math.min(MONEY_ENTRY_MAX, left));
            out.add(InventoryEntry.money(part));
            left -= part;
        }
        return out;
    }

    static long fee(long money) {
        return (money + 99) / 100;
    }

    void send(GameSession s, byte[] body, LocalDateTime now) {
        PacketReader r = new PacketReader(body, 4);
        String to = r.wstr();
        String title = r.wstr();
        String text = r.wstr();
        long money = r.u32();
        int n = (int) r.u32();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < n && r.remaining() >= 4; i++) {
            slots.add((int) r.u32());
        }
        PlayerCharacter pc = s.player();
        CharacterSave target = ctx.character().otherByName(pc.charId(), to);
        long cost = money + (money > 0 ? fee(money) : 0);
        String refusal = target == null ? "'" + to + "' is not another character of this account"
                : cost > pc.inventory().money() ? "money " + pc.inventory().money() + " < " + cost
                : slots.stream().anyMatch(sl -> pc.inventory().itemAt(sl) == null) ? "empty slot in " + slots : null;
        if (refusal == null && slots.stream().anyMatch(sl -> pc.inventory().locked(sl, now))) {
            // a locked item cannot be traded (ItemLock text) - K code 595 itemLock_CannotLockedItemChange (LIKELY)
            s.send("PrPostSend", PacketWriter.message("PrPostSend").u32(ResultCodes.ITEM_LOCK_CANNOT_LOCKED_ITEM_CHANGE).zeros(16).toBytes(),
                    "gen(post send refused 595: a locked item in " + slots + ")");
            return;
        }
        if (refusal != null) {
            s.send("PrPostSend", PacketWriter.message("PrPostSend").u32(1).zeros(16).toBytes(), "gen(post send refused: " + refusal + ", result 1 GUESS)");
            return;
        }
        List<byte[]> ents = new ArrayList<>();
        if (cost > 0) {
            pc.inventory().moneyDelta(-cost);
            ents.addAll(moneyEntries(-cost));
        }
        String sender = pc.name();
        for (int sl : slots) {
            long item = pc.inventory().itemAt(sl);
            int cnt = pc.inventory().countAt(sl);
            Integer exp = pc.inventory().expireAt(sl);
            ents.addAll(pc.inventory().remove(sl, cnt).entries());
            Mailbox.deliver(target, sender, title, text, item, cnt, exp, now);
        }
        if (money > 0) {
            target.money += money;
            Mailbox.deliver(target, sender, title, text + " (" + money + " 마블)", 0, 0, now);
        } else if (slots.isEmpty()) {
            Mailbox.deliver(target, sender, title, text, 0, 0, now);
        }
        ctx.character().store().save(target, "post from " + sender);
        AchievementHandlers.count(s, AchievementHandlers.POST_SEND, 0, 1, false);
        s.send("PrPostSend", StatArchive.inventoryBlock(PacketWriter.message("PrPostSend").u32(0), ents, null).toBytes(),
                "gen(post to " + target.charId + " '" + to + "': money " + money + " fee " + (cost - money) + ", slots " + slots + ", T3 form)");
        AchievementHandlers.count(s, 39, 0, 1, false);
        s.save("post send");
    }

    void discard(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        int id = (int) new PacketReader(body, 4).u32();
        if (!s.player().mailbox().discard(id)) {
            s.log("PqPostDiscard " + id + ": no such post - not answered");
            return;
        }
        s.send("PrPostDiscard", PacketWriter.message("PrPostDiscard").u64(id).toBytes(), "gen(post " + id + " discarded, answer form GUESS)");
        s.save("post discarded");
    }

    void discardAll(GameSession s) {
        int n = s.player().mailbox().discardRead();
        s.send("PrPostDiscardAll", PacketWriter.message("PrPostDiscardAll").u32(0).toBytes(), "gen(" + n + " read posts discarded, T3 form)");
        s.save("posts discarded");
    }
}
