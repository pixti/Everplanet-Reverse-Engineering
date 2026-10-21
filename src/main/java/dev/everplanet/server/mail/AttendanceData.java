package dev.everplanet.server.mail;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Korean AttendanceCalendarTable: per calendar a daily DefaultReward item and bonus items at accumulated days.
 * Calendar id = month 1..12 (LIKELY: 12 calendars). T3: the daily reward 203069296 (출석체크 보상 주머니) arrived as a post.
 */
public final class AttendanceData {

    /** one reward item. */
    public record Reward(long item, int count, String expire) {
    }

    private record Calendar(Reward daily, Map<Integer, List<Reward>> byAccum) {
    }

    private final Lazy<Map<Integer, Calendar>> calendars;

    public AttendanceData(DataRoot root) {
        this.calendars = Lazy.of(() -> load(root.kGameDb("AttendanceCalendarTable")));
    }

    private static Map<Integer, Calendar> load(XmlFile x) {
        Map<Integer, Calendar> out = new HashMap<>();
        for (Element c : x.all("AttendanceCalendar")) {
            Element d = XmlFile.first(c, "DefaultReward");
            Reward daily = d == null ? null : new Reward(Long.parseLong(d.getAttribute("itemId")), 1, d.getAttribute("expireDateDelta"));
            Map<Integer, List<Reward>> acc = new HashMap<>();
            for (Element r : XmlFile.all(c, "AttendanceReward")) {
                List<Reward> items = new ArrayList<>();
                for (Element i : XmlFile.all(r, "ItemDelta")) {
                    String n = i.getAttribute("count");
                    items.add(new Reward(Long.parseLong(i.getAttribute("itemId")), n.isEmpty() ? 1 : Integer.parseInt(n), i.getAttribute("expireDateDelta")));
                }
                acc.put(Integer.parseInt(r.getAttribute("accum")), List.copyOf(items));
            }
            out.put(Integer.parseInt(c.getAttribute("id")), new Calendar(daily, Map.copyOf(acc)));
        }
        return Map.copyOf(out);
    }

    /** the daily reward of a month, or null. */
    public Reward daily(int month) {
        Calendar c = calendars.get().get(month);
        return c == null ? null : c.daily();
    }

    /** bonus rewards when the month's attendance count reaches {@code days}; empty otherwise. */
    public List<Reward> accumulated(int month, int days) {
        Calendar c = calendars.get().get(month);
        return c == null ? List.of() : c.byAccum().getOrDefault(days, List.of());
    }
}
