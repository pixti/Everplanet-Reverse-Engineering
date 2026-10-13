package dev.everplanet.server.character;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** learned professions (id -> grade) and recipes of a character; saved as {@code professions} / {@code recipes}. */
public final class Professions {

    private final Map<Integer, Integer> grades = new TreeMap<>();
    private final Set<Long> recipes = new TreeSet<>();
    /** profession id -> {level, xp} (practice). */
    private final Map<Integer, int[]> practice = new TreeMap<>();

    public synchronized int grade(int profession) {
        return grades.getOrDefault(profession, 0);
    }

    public synchronized void learn(int profession, int grade) {
        grades.merge(profession, grade, Math::max);
    }

    public synchronized boolean unlearn(int profession) {
        practice.remove(profession);
        return grades.remove(profession) != null;
    }

    /** {level, xp} of a profession (level 1, xp 0 when never practised). */
    public synchronized int[] practice(int profession) {
        return practice.getOrDefault(profession, new int[] {1, 0}).clone();
    }

    public synchronized void setPractice(int profession, int level, int xp) {
        practice.put(profession, new int[] {level, xp});
    }

    public synchronized boolean learnRecipe(long recipe) {
        return recipes.add(recipe);
    }

    public synchronized boolean knowsRecipe(long recipe) {
        return recipes.contains(recipe);
    }

    synchronized void load(Map<String, Integer> savedGrades, List<Long> savedRecipes, Map<String, List<Integer>> savedPractice) {
        grades.clear();
        recipes.clear();
        practice.clear();
        if (savedPractice != null) {
            savedPractice.forEach((k, v) -> {
                if (v != null && v.size() >= 2) {
                    practice.put(Integer.parseInt(k), new int[] {v.get(0), v.get(1)});
                }
            });
        }
        if (savedGrades != null) {
            savedGrades.forEach((k, v) -> grades.put(Integer.parseInt(k), v));
        }
        if (savedRecipes != null) {
            recipes.addAll(savedRecipes);
        }
    }

    synchronized Map<String, Integer> savedGrades() {
        Map<String, Integer> out = new TreeMap<>();
        grades.forEach((k, v) -> out.put(Integer.toString(k), v));
        return out;
    }

    synchronized Map<String, List<Integer>> savedPractice() {
        Map<String, List<Integer>> out = new TreeMap<>();
        practice.forEach((k, v) -> out.put(Integer.toString(k), List.of(v[0], v[1])));
        return out;
    }

    synchronized List<Long> savedRecipes() {
        return List.copyOf(recipes);
    }
}
