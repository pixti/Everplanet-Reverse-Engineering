package dev.everplanet.server.character;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Posts and the attendance record of a character (T3 2nd capture; Java-only save keys {@code posts}, {@code attendance}).
 *
 * <p>Post ids are one byte on the wire (PdOnOpenPostBox element [u8 id]), so the smallest free id 1..255 is used.
 * Times are the client date type (K 0xae83d0, ItemRecord.packDate): low 16 bits = days since 1900-01-01, high 16 bits =
 * seconds of the day / 4 (CONFIRMED: the T3 post 0x52a5b4dd = 2026-10-08 23:30:28, two minutes into that 23:28 capture;
 * read as / 2 before, which gave 11:45); a post expires 30 days later, T3 4/4.
 */
public final class Mailbox {

    public static final int EXPIRE_DAYS = 30;
    private static final LocalDate DAY_ZERO = LocalDate.of(1900, 1, 1);

    /** one post; {@code item} 0 = no attachment; {@code itemExpire} = the attachment's packed expiry date (ItemRecord), or null;
     *  {@code record} = the exact record (hex) of an attachment with options, or null. */
    public record Post(int id, String sender, String title, String body, long sent, long expire, boolean read, long item, int count,
                       Integer itemExpire, String record) {

        public Post(int id, String sender, String title, String body, long sent, long expire, boolean read, long item, int count,
                    Integer itemExpire) {
            this(id, sender, title, body, sent, expire, read, item, count, itemExpire, null);
        }

        Post withRead() {
            return new Post(id, sender, title, body, sent, expire, true, item, count, itemExpire, record);
        }

        Post withTaken(int n) {
            return n >= count ? new Post(id, sender, title, body, sent, expire, read, 0, 0, null)
                    : new Post(id, sender, title, body, sent, expire, read, item, count - n, itemExpire, record);
        }
    }

    private final Map<Integer, Post> posts = new TreeMap<>();
    private final TreeSet<String> attended = new TreeSet<>();

    /** the wire time of a moment. */
    public static long wireTime(LocalDateTime t) {
        long day = ChronoUnit.DAYS.between(DAY_ZERO, t.toLocalDate());
        return (t.toLocalTime().toSecondOfDay() / 4L) << 16 | (day & 0xffff);
    }

    /** adds a post; null when all 255 ids are taken. */
    public synchronized Post add(String sender, String title, String body, long item, int count, LocalDateTime now) {
        return add(sender, title, body, item, count, null, now);
    }

    /** the same with an attachment expiry date (packed, null = none). */
    public synchronized Post add(String sender, String title, String body, long item, int count, Integer itemExpire, LocalDateTime now) {
        return add(sender, title, body, item, count, itemExpire, null, now);
    }

    /** the same with the attachment's exact record (null = a plain item). */
    public synchronized Post add(String sender, String title, String body, long item, int count, Integer itemExpire, byte[] record,
                                 LocalDateTime now) {
        int id = 1;
        while (posts.containsKey(id)) {
            id++;
        }
        if (id > 255) {
            return null;
        }
        Post p = new Post(id, sender, title, body, wireTime(now), wireTime(now.plusDays(EXPIRE_DAYS)), false, item, count, itemExpire,
                record == null ? null : java.util.HexFormat.of().formatHex(record));
        posts.put(id, p);
        return p;
    }

    public synchronized List<Post> all() {
        return List.copyOf(posts.values());
    }

    public synchronized List<Post> unread() {
        return posts.values().stream().filter(p -> !p.read()).toList();
    }

    public synchronized Post get(int id) {
        return posts.get(id);
    }

    public synchronized Post markRead(int id) {
        return posts.computeIfPresent(id, (k, p) -> p.withRead());
    }

    /** {@code n} of the attachment taken; the attachment is gone when all of it was taken. */
    public synchronized Post takeAttachment(int id, int n) {
        return posts.computeIfPresent(id, (k, p) -> p.withTaken(n));
    }

    /** removes one post (attachment or not); false when there is no such post. */
    public synchronized boolean discard(int id) {
        return posts.remove(id) != null;
    }

    /** removes read posts without an attachment; returns how many. */
    public synchronized int discardRead() {
        int before = posts.size();
        posts.values().removeIf(p -> p.read() && p.item() == 0);
        return before - posts.size();
    }

    /** records an attendance day (ISO date); false when it was already recorded. */
    public synchronized boolean attend(LocalDate day) {
        return attended.add(day.toString());
    }

    /** attendance days in the month of {@code day}. */
    public synchronized int attendedInMonth(LocalDate day) {
        String prefix = day.toString().substring(0, 7);
        return (int) attended.stream().filter(d -> d.startsWith(prefix)).count();
    }

    /** a post into another character's save (sending to the account's other characters). False when its box is full. */
    public static boolean deliver(CharacterSave s, String sender, String title, String body, long item, int count, LocalDateTime now) {
        return deliver(s, sender, title, body, item, count, null, now);
    }

    /** the same with the attachment's expiry date (packed, null = none). */
    public static boolean deliver(CharacterSave s, String sender, String title, String body, long item, int count, Integer itemExpire,
                                  LocalDateTime now) {
        Mailbox m = new Mailbox();
        m.load(s.posts, s.attendance);
        Post p = m.add(sender, title, body, item, count, itemExpire, now);
        s.posts = m.savedPosts();
        return p != null;
    }

    synchronized void load(List<CharacterSave.SavedPost> saved, List<String> days) {
        posts.clear();
        attended.clear();
        if (saved != null) {
            for (CharacterSave.SavedPost s : saved) {
                posts.put(s.id, new Post(s.id, s.sender, s.title, s.body, s.sent, s.expire, s.read, s.item, s.count, s.itemExpire, s.record));
            }
        }
        if (days != null) {
            attended.addAll(days);
        }
    }

    synchronized List<CharacterSave.SavedPost> savedPosts() {
        List<CharacterSave.SavedPost> out = new ArrayList<>();
        for (Post p : posts.values()) {
            CharacterSave.SavedPost s = new CharacterSave.SavedPost();
            s.id = p.id();
            s.sender = p.sender();
            s.title = p.title();
            s.body = p.body();
            s.sent = p.sent();
            s.expire = p.expire();
            s.read = p.read();
            s.item = p.item();
            s.count = p.count();
            s.itemExpire = p.itemExpire();
            s.record = p.record();
            out.add(s);
        }
        return out;
    }

    synchronized List<String> savedDays() {
        return List.copyOf(attended);
    }
}
