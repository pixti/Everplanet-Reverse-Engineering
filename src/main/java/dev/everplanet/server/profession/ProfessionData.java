package dev.everplanet.server.profession;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Professions (전문 / 생활 기술) and recipes.
 * <pre>
 * ProfessionDb  Grade [id, levelCap, reqPlayerLevel, learnCost]; Profession elements in document order = ids 1..9
 *               (약초학 1, 광물학 2, 무기대장술 3, 제약기술 4, 고대기술 5, 재봉술 6, 금속세공술 7, 요리 8, 경작 9 - LIKELY:
 *               T3 learned 1..5 and 7..9 from the matching NPCs, 6 never observed)
 * RecipeTable   b7 = required profession (T3 1/1 success: 10136012 b7 7 after learning 7)
 * </pre>
 * T3 grade 1 learn: money -100 = learnCost of grade 1 (6/6).
 */
public final class ProfessionData {

    /** one learnable grade. */
    public record Grade(int id, String name, int levelCap, int requiredLevel, long cost) {
    }

    /** one profession; {@code primary} professions count against the client's primary limit; {@code xp} per practice. */
    public record Profession(int id, String type, String name, boolean primary, int xp) {
    }

    /** XpTable rows {from level, xp needed per level}. */
    private record Db(Map<Integer, Grade> grades, Map<Integer, Profession> professions, List<int[]> xpTable) {
    }

    private final Lazy<Db> db;
    private final Lazy<DttbTable> recipes;

    public ProfessionData(DataRoot root) {
        this.db = Lazy.of(() -> load(root.kGameDb("ProfessionDb")));
        this.recipes = Lazy.of(() -> root.kTable("RecipeTable"));
    }

    private static Db load(XmlFile x) {
        Map<Integer, Grade> grades = new HashMap<>();
        for (Element g : x.all("Grade")) {
            int id = Integer.parseInt(g.getAttribute("id"));
            grades.put(id, new Grade(id, g.getAttribute("name"), intAttr(g, "levelCap"), intAttr(g, "reqPlayerLevel"),
                    Long.parseLong(g.getAttribute("learnCost"))));
        }
        Map<Integer, Profession> profs = new HashMap<>();
        List<Element> all = new ArrayList<>(x.all("Profession"));
        for (int i = 0; i < all.size(); i++) {
            Element p = all.get(i);
            profs.put(i + 1, new Profession(i + 1, p.getAttribute("type"), p.getAttribute("name"), "true".equals(p.getAttribute("primary")),
                    intAttr(p, "xp")));
        }
        List<int[]> xp = new ArrayList<>();
        for (Element e : x.all("Xp")) {
            xp.add(new int[] {intAttr(e, "level"), intAttr(e, "xp")});
        }
        return new Db(Map.copyOf(grades), Map.copyOf(profs), List.copyOf(xp));
    }

    private static int intAttr(Element e, String name) {
        String v = e.getAttribute(name);
        return v.isEmpty() ? 0 : Integer.parseInt(v);
    }

    public Grade grade(int id) {
        return db.get().grades().get(id);
    }

    public Profession profession(int id) {
        return db.get().professions().get(id);
    }

    /**
     * XP needed to go from {@code level} to level + 1: the XpTable row with the highest level <= level + 1
     * (rows 2 / 5 / 20 / 40 ... = 100 / 300 / 400 / 500 ...; LIKELY reading of the table, T3: one harvest 1 -> 2 with
     * 100 shown).
     */
    public int xpToNext(int level) {
        int need = 0;
        for (int[] r : db.get().xpTable()) {
            if (r[0] <= level + 1) {
                need = r[1];
            }
        }
        return need;
    }

    /** RecipeTable b7: the profession a recipe needs, or null for an unknown recipe. */
    public Integer recipeProfession(long recipe) {
        JsonNode r = recipes.get().row(recipe);
        return r == null || !r.path("b7").isInt() ? null : r.path("b7").asInt();
    }
}
