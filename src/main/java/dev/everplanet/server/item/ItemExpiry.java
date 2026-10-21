package dev.everplanet.server.item;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Data expiry deltas (expireDateDelta of ItemDelta / WellItem / Item rows; server data, the client has no parser):
 * <pre>
 *   d+N Thh:mm:ss        now + N days + the time (d+28T00:00:00 attendance, d+0T01:00:00 PC cafe 1 h) - LIKELY
 *   nwW:D:h:m:s          the next weekday D (0 = Sunday, C tm_wday) at h:m:s after now, W weeks later (dungeon star
 *                        emblem nw0:5:0:0:0) - GUESS: field order read as week:day:hour:minute:second like d+DThh:mm:ss
 * </pre>
 */
public final class ItemExpiry {

    private static final Pattern DAYS = Pattern.compile("d\\+(\\d+)T(\\d+):(\\d+):(\\d+)");
    private static final Pattern WEEKDAY = Pattern.compile("nw(\\d+):(\\d+):(\\d+):(\\d+):(\\d+)");

    private ItemExpiry() {
    }

    /** the expiry time of a delta at {@code now}, or null for an empty / unknown delta. */
    public static LocalDateTime resolve(String delta, LocalDateTime now) {
        if (delta == null || delta.isBlank()) {
            return null;
        }
        Matcher m = DAYS.matcher(delta.trim());
        if (m.matches()) {
            return now.plusDays(Long.parseLong(m.group(1)))
                    .plus(Duration.ofHours(Long.parseLong(m.group(2))).plusMinutes(Long.parseLong(m.group(3))).plusSeconds(Long.parseLong(m.group(4))));
        }
        m = WEEKDAY.matcher(delta.trim());
        if (m.matches()) {
            int dow = Integer.parseInt(m.group(2)) % 7;
            DayOfWeek day = dow == 0 ? DayOfWeek.SUNDAY : DayOfWeek.of(dow);
            LocalTime at = LocalTime.of(Integer.parseInt(m.group(3)) % 24, Integer.parseInt(m.group(4)) % 60, Integer.parseInt(m.group(5)) % 60);
            LocalDateTime t = now.toLocalDate().atTime(at);
            while (t.getDayOfWeek() != day || !t.isAfter(now)) {
                t = t.plusDays(1).toLocalDate().atTime(at);
            }
            return t.plusWeeks(Long.parseLong(m.group(1)));
        }
        return null;
    }

    /** the packed client date of a delta (ItemRecord.packDate), or null. */
    public static Integer packed(String delta, LocalDateTime now) {
        LocalDateTime t = resolve(delta, now);
        return t == null ? null : ItemRecord.packDate(t);
    }
}
