package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.profession.ProfessionData;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.util.ArrayList;
import java.util.List;

/**
 * Professions and recipes (T3 2nd capture; not in the Python reference).
 * <pre>
 * PqLearnProfession   [u32 profession][u8 grade][3 B][u32 npc] -> PdChangeLevel money -learnCost (inventory block)
 *                     + PrLearnProfession [u32 1][u32 profession][u32 grade]               (T3 11/11, grade 1 cost 100)
 * PqUnlearnProfession [u32 profession] -> PrUnlearnProfession [u32 profession]              (T3 5/5)
 * PqLearnRecipe       [u32 recipe][u32 npc] -> PrLearnRecipe [u32 result 1 / 0][u32 recipe] (T3 29: 1 success, 28 failures)
 * PqProduceFromRecipe [u32 recipe] -> PrProduceFromRecipe [u32 1][u8 great][inventory block]  (NEVER captured: the
 *                     layout is the K reader's (u32 u8 b15 u8), the meanings are GUESSES - WORK.md 4.25)
 * </pre>
 * Refusals the client explains itself (level, money, already learned: StringBag_GameMsg learnProfession*) are logged
 * and not answered - the server's refusal form was never captured.
 */
public final class ProfessionHandlers {

    public void register(MessageDispatcher d) {
        d.register("PqLearnProfession", (c, b) -> learn(c.game(), b))
                .register("PqUnlearnProfession", (c, b) -> unlearn(c.game(), b))
                .register("PqLearnRecipe", (c, b) -> learnRecipe(c.game(), b))
                .register("PqProduceFromRecipe", (c, b) -> produce(c.game(), b))
                .register("PuCharActivity_ProduceItem", (c, b) -> c.game().log("PuCharActivity_ProduceItem (crafting cast bar start, shown to others only) - no answer"));
    }

    static byte[] learnAnswer(int profession, int grade) {
        return PacketWriter.message("PrLearnProfession").u32(1).u32(profession).u32(grade).toBytes();
    }

    static byte[] unlearnAnswer(long profession) {
        return PacketWriter.message("PrUnlearnProfession").u32(profession).toBytes();
    }

    static byte[] recipeAnswer(boolean ok, long recipe) {
        return PacketWriter.message("PrLearnRecipe").u32(ok ? 1 : 0).u32(recipe).toBytes();
    }

    /**
     * learn a profession grade. Already holding the grade: answered as a success without a charge (GUESS - the
     * client's profession list after a relog is not restored by this server, see EverPlanet docs/java-server/WORK.md 4.13, so a second learn
     * resynchronizes it instead of being refused).
     */
    void learn(GameSession s, byte[] body) {
        if (body.length < 9) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int prof = (int) r.u32();
        int gradeId = r.u8();
        ProfessionData data = s.data().professions();
        ProfessionData.Profession p = data.profession(prof);
        ProfessionData.Grade g = data.grade(gradeId);
        if (p == null || g == null) {
            s.log("PqLearnProfession " + prof + " grade " + gradeId + ": not in ProfessionDb - not answered");
            return;
        }
        PlayerCharacter pc = s.player();
        if (pc.professions().grade(prof) >= gradeId) {
            s.send("PrLearnProfession", learnAnswer(prof, gradeId), "gen(" + p.name() + " grade " + gradeId + " already learned - resync, no charge)");
            return;
        }
        if (pc.level() < g.requiredLevel()) {
            s.log("PqLearnProfession " + p.name() + " grade " + gradeId + ": level " + pc.level() + " < " + g.requiredLevel() + " - not answered");
            return;
        }
        if (pc.inventory().money() < g.cost()) {
            s.log("PqLearnProfession " + p.name() + ": money " + pc.inventory().money() + " < " + g.cost() + " - not answered");
            return;
        }
        byte[] money = pc.inventory().moneyDelta(-g.cost());
        pc.professions().learn(prof, gradeId);
        s.send("PdChangeLevel", StatArchive.changeLevelInventory(List.of(money)), "gen(learn " + p.name() + " cost " + g.cost() + ", T3 form)");
        s.send("PrLearnProfession", learnAnswer(prof, gradeId), "gen(learned " + p.name() + " grade " + g.name() + ", T3 form)");
        s.save("profession learned");
    }

    /** forget a profession. The recipes stay known (GUESS: whether the original drops them is UNKNOWN). */
    void unlearn(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        long prof = new PacketReader(body, 4).u32();
        if (!s.player().professions().unlearn((int) prof)) {
            s.log("PqUnlearnProfession " + prof + ": not learned - answered anyway (client list may be stale)");
        }
        s.send("PrUnlearnProfession", unlearnAnswer(prof), "gen(unlearn profession " + prof + ", T3 form)");
        s.save("profession unlearned");
    }

    /**
     * learn a recipe: success when its RecipeTable b7 profession is learned and the recipe level (b8[0]) is at most the
     * profession's levelGap maximum (5) above the practice level - the client's own check 0x742e70 (T3 #322 fixed the
     * same rule after refusing every recipe past the first). No cost observed.
     */
    void learnRecipe(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        long recipe = new PacketReader(body, 4).u32();
        Integer prof = s.data().professions().recipeProfession(recipe);
        PlayerCharacter pc = s.player();
        ProfessionData.Recipe rr = s.data().professions().recipe(recipe);
        boolean ok = prof != null && pc.professions().grade(prof) > 0 && !pc.professions().knowsRecipe(recipe)
                && (rr == null || s.data().professions().withinGap(prof, rr.level(), pc.professions().practice(prof)[0]));
        if (ok) {
            pc.professions().learnRecipe(recipe);
            s.save("recipe learned");
        }
        s.send("PrLearnRecipe", recipeAnswer(ok, recipe), "gen(recipe " + recipe + " profession " + prof + ": " + (ok ? "learned" : "refused") + ")");
    }

    /**
     * crafting: the recipe must be known, its profession learned at the recipe level (practice level), the materials in
     * the bags. Materials go, the product (great success by the b9 chance) comes, the profession gains practice XP. A
     * refusal answers its recipe_Produce* code. K 0x7afbf0: code 0 = success (archive applied, 'AcquireItem' sound), any
     * other code only shows its message - before 4.119 the success carried 1, so the client never showed the product.
     */
    void produce(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        long id = new PacketReader(body, 4).u32();
        ProfessionData data = s.data().professions();
        ProfessionData.Recipe r = data.recipe(id);
        PlayerCharacter pc = s.player();
        String refusal = null;
        int code = 0;
        if (r == null) {
            code = ResultCodes.PRODUCE_INVALID_RECIPE;
            refusal = "not in RecipeTable";
        } else if (!pc.professions().knowsRecipe(id)) {
            code = ResultCodes.PRODUCE_NOT_LEARNED_RECIPE;
            refusal = "recipe not learned";
        } else if (pc.professions().grade(r.profession()) == 0) {
            code = ResultCodes.PRODUCE_NOT_LEARNED_PROFESSION;
            refusal = "profession " + r.profession() + " not learned";
        } else if (!data.withinGap(r.profession(), r.level(), pc.professions().practice(r.profession())[0])) {
            code = ResultCodes.PRODUCE_NOT_LEARNED_PROFESSION;
            refusal = "recipe level " + r.level() + " more than levelGap above the practice level " + pc.professions().practice(r.profession())[0];
        } else {
            for (long[] m : r.materials()) {
                if (pc.inventory().countOf(m[0]) < m[1]) {
                    code = ResultCodes.PRODUCE_INGREDIENT_INSUFFICIENT;
                    refusal = "material " + m[0] + " x" + m[1] + " missing (have " + pc.inventory().countOf(m[0]) + ")";
                    break;
                }
            }
        }
        boolean great = refusal == null && r.greatItem() != 0 && s.rng().nextDouble() < r.greatChance();
        long item = refusal != null ? 0 : great ? r.greatItem() : r.product();
        int count = refusal != null ? 0 : great ? r.greatCount() : r.count();
        if (refusal == null) {
            dev.everplanet.server.item.Inventory t = pc.inventory().trial();
            r.materials().forEach(m -> t.removeItem(m[0], (int) m[1]));
            if (t.addAll(List.of(new long[] {item, count})) != null) {
                code = ResultCodes.PRODUCE_BAG_FULL;
                refusal = "no bag room for " + item + " x" + count;
            }
        }
        if (refusal != null) {
            s.send("PrProduceFromRecipe", PacketWriter.message("PrProduceFromRecipe").u32(code).u8(0).zeros(16).toBytes(),
                    "gen(produce " + id + " refused " + code + ": " + refusal + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>();
        for (long[] m : r.materials()) {
            ents.addAll(pc.inventory().removeItem(m[0], (int) m[1]));
        }
        var ar = pc.inventory().add(item, count);
        ents.addAll(ar.entries());
        PacketWriter w = PacketWriter.message("PrProduceFromRecipe").u32(0).u8(great ? 1 : 0);
        s.send("PrProduceFromRecipe", StatArchive.inventoryBlock(w, ents, null).toBytes(),
                "gen(produced " + item + " x" + ar.added() + (great ? " GREAT" : "") + " from recipe " + id + ")");
        s.loot().acquired(item);
        s.reactors().practice(r.profession());
        AchievementHandlers.count(s, AchievementHandlers.PRODUCE_FROM_RECIPE, r.profession(), 1, false);
        s.save("crafting");
    }
}
