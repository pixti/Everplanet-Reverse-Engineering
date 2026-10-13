package dev.everplanet.server.game;

import dev.everplanet.server.character.Mailbox;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.mail.AttendanceData;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;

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
 * PdPostUnreadList [n] ([u8 id][wstr sender][wstr title][u32 sent]) x n
 * PqAttendanceReward [u8 kind][3 B] -> PrAttendanceReward [u32 0][15 B 0][u8 0]   (T3 4/4), the reward comes by post
 * </pre>
 * Kind 3 of a post box element (T3 1 post, no payload) is not generated. Sending posts (PqPostSend) is not answered:
 * there is no receiver on a single-player server.
 */
public final class MailHandlers {

    static final String ATTENDANCE_SENDER = "출석 체크";
    static final String ATTENDANCE_TITLE = "출석 보상";
    static final String ATTENDANCE_BODY = "오늘의 출석 보상입니다.";
    static final String BONUS_TITLE = "누적 출석 보상";

    public void register(MessageDispatcher d) {
        d.register("PqAttendanceReward", (c, b) -> attendance(c.game(), LocalDateTime.now()))
                .register("PqPostRead", (c, b) -> read(c.game(), b))
                .register("PqPostGetAllAttachments", (c, b) -> takeAttachment(c.game(), b))
                .register("PqPostDiscardAll", (c, b) -> discardAll(c.game()));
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

    /** the post box of the mailbox NPC service (14). */
    static void openPostBox(GameSession s) {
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
            box.add(ATTENDANCE_SENDER, ATTENDANCE_TITLE, ATTENDANCE_BODY, r.item(), r.count(), now);
        }
        for (AttendanceData.Reward r : bonus) {
            box.add(ATTENDANCE_SENDER, BONUS_TITLE, days + "일 출석 보상입니다.", r.item(), r.count(), now);
        }
        s.save("attendance");
        s.send("PdPostUnreadList", unreadList(box.unread()), "gen(attendance day " + days + " of month " + month + ": " + rewards.size()
                + " daily + " + bonus.size() + " bonus posts)");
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
            s.log("PqPostGetAllAttachments " + id + ": no attachment - not answered");
            return;
        }
        var added = pc.inventory().add(p.item(), p.count());
        if (added.added() == 0) {
            s.log("PqPostGetAllAttachments " + id + ": bags full - not answered");
            return;
        }
        Mailbox.Post taken = pc.mailbox().takeAttachment(id, added.added());
        s.send("PrPostChanged", changedAnswer(taken, added.entries()), "gen(post " + id + " attachment " + p.item() + " x" + added.added() + ", T3 form)");
        s.save("post attachment");
    }

    void discardAll(GameSession s) {
        int n = s.player().mailbox().discardRead();
        s.send("PrPostDiscardAll", PacketWriter.message("PrPostDiscardAll").u32(0).toBytes(), "gen(" + n + " read posts discarded, T3 form)");
        s.save("posts discarded");
    }
}
