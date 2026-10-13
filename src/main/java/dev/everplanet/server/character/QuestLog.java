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

    public synchronized boolean cancel(long quest) {
        return active.remove(quest) != null;
    }

    public synchronized Set<Long> activeIds() {
        return Set.copyOf(active.keySet());
    }

    public synchronized Set<Integer> completedIds() {
        return Set.copyOf(completed);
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
    }
}
