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

    /**
     * one profession; {@code primary} professions count against the client's primary limit; {@code xp} per practice;
     * {@code gapMax} = the second number of levelGap ("-9 5" everywhere): a recipe at most this many levels above the
     * practice level can be learned and crafted (K 0x742e70: recipe +0x28 - practice > limit -> error 0x185; T3 #322).
     */
    public record Profession(int id, String type, String name, boolean primary, int xp, int gapMax) {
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
            String[] gap = p.getAttribute("levelGap").trim().split("\\s+");
            int gapMax = gap.length == 2 ? Integer.parseInt(gap[1]) : 5;
            profs.put(i + 1, new Profession(i + 1, p.getAttribute("type"), p.getAttribute("name"), "true".equals(p.getAttribute("primary")),
                    intAttr(p, "xp"), gapMax));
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

    /** whether a recipe of {@code recipeLevel} is within reach of a practice level (levelGap maximum, default 5). */
    public boolean withinGap(int profession, int recipeLevel, int practiceLevel) {
        Profession p = profession(profession);
        return recipeLevel - practiceLevel <= (p == null ? 5 : p.gapMax());
    }

    /**
     * XP needed to go from {@code level} to level + 1 = vec[level - 1] of the client's table: the K loader 0x5243f0 grows
     * a vector to each row's level filling it with the row's xp (0x525420), so vec[i] = the xp of the first row whose
     * level > i, i.e. the first row with level >= {@code level} (rows 2 / 5 / 20 / 40 ... = 100 / 300 / 400 / 500 ...:
     * L1 / L2 100, L3..5 300, L6..20 400). T3 #324 fixed the same off-by-one ('vec[ℓ−1]'); the T3 capture (L2 -> 100) agrees.
     */
    public int xpToNext(int level) {
        List<int[]> t = db.get().xpTable();
        for (int[] r : t) {
            if (r[0] >= level) {
                return r[1];
            }
        }
        return t.isEmpty() ? 0 : t.get(t.size() - 1)[1];
    }

    /** a recipe: profession and its level, product (count), great success (chance, item, count), materials {item, count}. */
    public record Recipe(long id, int profession, int level, long product, int count, double greatChance, long greatItem, int greatCount,
                         List<long[]> materials) {
    }

    /**
     * RecipeTable: b7 profession, b8 [profession level, item list], b9 [chance /2^20, item list] = great success, b10
     * [n, item list x n]; an item list entry is [flags, item, (count if flags & 2)] (LIKELY: 10152001 힘 증가 보약 I =
     * b8 [5, 1, 203030001], b9 [52428, 3, 203030001, 2] = 5 % for 2, b10 [2, 3, 204321001, 2, 1, 204710001]; 10136012 five
     * single materials [5, 1, a, 1, b, ..]). b2 5000 = the client's cast bar, b4 (85 / 4000 / 35000) UNKNOWN - not charged.
     */
    public Recipe recipe(long id) {
        JsonNode r = recipes.get().row(id);
        if (r == null || !r.path("b7").isInt()) {
            return null;
        }
        JsonNode b8 = r.path("b8");
        if (!b8.isArray() || b8.size() < 3) {
            return null;
        }
        long[] product = entry(b8, 1);
        long[] great = r.path("b9").isArray() && r.path("b9").size() >= 3 ? entry(r.path("b9"), 1) : null;
        List<long[]> mats = new ArrayList<>();
        JsonNode b10 = r.path("b10");
        if (b10.isArray() && b10.size() > 0) {
            int p = 1;
            for (int k = 0; k < b10.get(0).asInt() && p < b10.size(); k++) {
                long[] e = entry(b10, p);
                mats.add(new long[] {e[0], e[1]});
                p = (int) e[2];
            }
        }
        return new Recipe(id, r.path("b7").asInt(), b8.get(0).asInt(), product[0], (int) product[1],
                great == null ? 0 : r.path("b9").get(0).asLong() / 1048576.0, great == null ? 0 : great[0], great == null ? 0 : (int) great[1],
                List.copyOf(mats));
    }

    /** item list entry at p: {item, count, next index}. */
    private static long[] entry(JsonNode a, int p) {
        long flags = a.path(p).asLong();
        JsonNode it = a.path(p + 1);
        long item = it.isObject() ? it.path("id").asLong() : it.asLong();
        if ((flags & 2) != 0) {
            return new long[] {item, a.path(p + 2).asLong(1), p + 3};
        }
        return new long[] {item, 1, p + 2};
    }

    /** RecipeTable b7: the profession a recipe needs, or null for an unknown recipe. */
    public Integer recipeProfession(long recipe) {
        JsonNode r = recipes.get().row(recipe);
        return r == null || !r.path("b7").isInt() ? null : r.path("b7").asInt();
    }
}
