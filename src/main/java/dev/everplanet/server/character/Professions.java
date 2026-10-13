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

    public synchronized int grade(int profession) {
        return grades.getOrDefault(profession, 0);
    }

    public synchronized void learn(int profession, int grade) {
        grades.merge(profession, grade, Math::max);
    }

    public synchronized boolean unlearn(int profession) {
        return grades.remove(profession) != null;
    }

    public synchronized boolean learnRecipe(long recipe) {
        return recipes.add(recipe);
    }

    public synchronized boolean knowsRecipe(long recipe) {
        return recipes.contains(recipe);
    }

    synchronized void load(Map<String, Integer> savedGrades, List<Long> savedRecipes) {
        grades.clear();
        recipes.clear();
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

    synchronized List<Long> savedRecipes() {
        return List.copyOf(recipes);
    }
}
