package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.profession.ProfessionData;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;

import java.util.List;

/**
 * Professions and recipes (T3 2nd capture; not in the Python reference).
 * <pre>
 * PqLearnProfession   [u32 profession][u8 grade][3 B][u32 npc] -> PdChangeLevel money -learnCost (inventory block)
 *                     + PrLearnProfession [u32 1][u32 profession][u32 grade]               (T3 11/11, grade 1 cost 100)
 * PqUnlearnProfession [u32 profession] -> PrUnlearnProfession [u32 profession]              (T3 5/5)
 * PqLearnRecipe       [u32 recipe][u32 npc] -> PrLearnRecipe [u32 result 1 / 0][u32 recipe] (T3 29: 1 success, 28 failures)
 * </pre>
 * Refusals the client explains itself (level, money, already learned: StringBag_GameMsg learnProfession*) are logged
 * and not answered - the server's refusal form was never captured.
 */
public final class ProfessionHandlers {

    public void register(MessageDispatcher d) {
        d.register("PqLearnProfession", (c, b) -> learn(c.game(), b))
                .register("PqUnlearnProfession", (c, b) -> unlearn(c.game(), b))
                .register("PqLearnRecipe", (c, b) -> learnRecipe(c.game(), b));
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
     * learn a recipe: success when its RecipeTable b7 profession is learned (T3's own rule is UNKNOWN - it refused
     * recipes of learned professions too; the profession-level condition of the client's message is not applied: the
     * level field of RecipeTable is not identified). No cost observed.
     */
    void learnRecipe(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        long recipe = new PacketReader(body, 4).u32();
        Integer prof = s.data().professions().recipeProfession(recipe);
        PlayerCharacter pc = s.player();
        boolean ok = prof != null && pc.professions().grade(prof) > 0 && !pc.professions().knowsRecipe(recipe);
        if (ok) {
            pc.professions().learnRecipe(recipe);
            s.save("recipe learned");
        }
        s.send("PrLearnRecipe", recipeAnswer(ok, recipe), "gen(recipe " + recipe + " profession " + prof + ": " + (ok ? "learned" : "refused") + ")");
    }
}
