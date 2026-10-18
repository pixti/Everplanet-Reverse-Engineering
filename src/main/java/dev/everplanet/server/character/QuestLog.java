package dev.everplanet.server.character;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Active quests (5 mission counters each, the PrChaSelect layout) and completed quest ids.
 * Synchronized: missions advance from game timers and the session thread; the save reads it from another thread.
 */
public final class QuestLog {

    public static final int MISSIONS = 5;

    private final TreeMap<Long, int[]> active = new TreeMap<>();
    private final TreeSet<Integer> completed = new TreeSet<>();
    /** repeatable quests done in the current period: quest -> {count, epoch day, QuestTable b9 type}. */
    private final TreeMap<Integer, int[]> repeats = new TreeMap<>();

    /** QuestTable b9 repeatableType: 2 = daily ('(반복)', b10 repeatCount per day), 3 = weekly (reset Thursday, T3 #276). */
    public static final int DAILY = 2;
    public static final int WEEKLY = 3;

    public synchronized boolean isActive(long quest) {
        return active.containsKey(quest);
    }

    public synchronized boolean isCompleted(long quest) {
        return completed.contains((int) quest);
    }

    public synchronized void accept(long quest) {
        active.put(quest, new int[MISSIONS]);
    }

    /** mission counter, or -1 when the quest is not active / index out of range. */
    public synchronized int count(long quest, int mission) {
        int[] c = active.get(quest);
        return c == null || mission < 0 || mission >= c.length ? -1 : c[mission];
    }

    public synchronized void setCount(long quest, int mission, int value) {
        int[] c = active.get(quest);
        if (c != null && mission >= 0 && mission < c.length) {
            c[mission] = value;
        }
    }

    /** finishes an active quest. */
    public synchronized void complete(long quest) {
        active.remove(quest);
        completed.add((int) quest);
    }

    /**
     * finishes a repeatable quest: it stays out of the completed bitmap (T3 PrChaSelect 4/4: the reported daily 3563 is
     * not in the bitmap but in the +0xb98 list as count << 16 | quest) and counts in the current period.
     */
    public synchronized void completeRepeat(long quest, int type, long epochDay) {
        active.remove(quest);
        int[] r = repeats.get((int) quest);
        int count = r != null && !expired(r, epochDay) ? r[0] + 1 : 1;
        repeats.put((int) quest, new int[] {count, (int) epochDay, type});
    }

    private static boolean expired(int[] r, long today) {
        if (r[2] == WEEKLY) {
            long dow = java.time.LocalDate.ofEpochDay(today).getDayOfWeek().getValue();      // Monday 1 .. Sunday 7
            long lastThursday = today - ((dow - java.time.DayOfWeek.THURSDAY.getValue() + 7) % 7);
            return r[1] < lastThursday;
        }
        return r[1] < today;
    }

    /** drops the periods that are over (daily: an earlier day; weekly: before the last Thursday); true if any went. */
    public synchronized boolean expireRepeats(long today) {
        return repeats.values().removeIf(r -> expired(r, today));
    }

    /** midnight: the daily entries go (PdClearDailyQuest), weekly ones on a Thursday. */
    public synchronized void clearDaily(long today) {
        repeats.values().removeIf(r -> r[2] != WEEKLY || expired(r, today));
    }

    /** the PrChaSelect repeat list: count << 16 | quest for the current periods. */
    public synchronized List<Long> repeatList(long today) {
        List<Long> out = new ArrayList<>();
        repeats.forEach((q, r) -> {
            if (!expired(r, today)) {
                out.add((long) r[0] << 16 | q);
            }
        });
        return out;
    }

    public synchronized boolean cancel(long quest) {
        return active.remove(quest) != null;
    }

    public synchronized Set<Long> activeIds() {
        return Set.copyOf(active.keySet());
    }

    public synchronized Set<Integer> completedIds() {
        return Set.copyOf(completed);
    }

    void loadRepeats(Map<String, List<Integer>> save) {
        if (save != null) {
            save.forEach((q, r) -> {
                if (r.size() >= 3) {
                    repeats.put(Integer.parseInt(q), new int[] {r.get(0), r.get(1), r.get(2)});
                }
            });
        }
    }

    void load(Map<String, List<Integer>> activeSave, List<Integer> completedSave) {
        activeSave.forEach((q, c) -> {
            int[] a = new int[MISSIONS];
            for (int i = 0; i < Math.min(MISSIONS, c.size()); i++) {
                a[i] = c.get(i);
            }
            active.put(Long.parseLong(q), a);
        });
        completed.addAll(completedSave);
    }

    synchronized void store(CharacterSave s) {
        s.activeQuests = new TreeMap<>();
        active.forEach((q, c) -> {
            List<Integer> l = new ArrayList<>();
            for (int v : c) {
                l.add(v);
            }
            s.activeQuests.put(Long.toString(q), l);
        });
        s.completedQuests = new ArrayList<>(completed);
        s.repeatQuests = new TreeMap<>();
        repeats.forEach((q, r) -> s.repeatQuests.put(Integer.toString(q), List.of(r[0], r[1], r[2])));
    }
}
