package dev.everplanet.server.network;

import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The refusal sent when the handler of a request failed with an exception before it answered (REVIEW 26.6): without any
 * answer the client waits for it for good.
 *
 * <p>Only answers whose form is certain are here: [u32 result][archive], where the archive is empty with 16 zero bytes,
 * and whose K handler tests the result before it does anything (static scan, WORK.md 4.121), or answers for which the
 * server already has a checked refusal form. Every other request stays unanswered as before - its form is not guessed.
 */
final class FailureAnswers {

    /** [u32 result][15 B mask 0][u8 0]. */
    private static final List<String> ARCHIVE_ONLY = List.of(
            "AttendanceReward", "ChaTransport", "DecomposeItem", "DecomposeOverlayItem", "ExchangeItem", "GetSpecialDungeonReward",
            "HatcheryEmpty", "HatcheryFood", "HatcheryGetPet", "InvenDeposit", "InvenItemLock", "InvenMove", "InvenWithdraw",
            "MagicStoneAttach", "MagicStoneMove", "MonsterCardBookOpenDeckSlot", "OverlayExtender", "PetAbilityReset", "PetDelete",
            "PetEggToHatchery", "PetExpandMyPets", "PetFeed", "PetPresentGet", "PetProduce", "PetSummon", "PetUnsummon", "PetWake",
            "PlanetAreaCommand", "PlanetDeployingFurniRecall", "PlanetFurniAdd", "PlanetFurniBatchRecall", "PostSend", "Repair",
            "SchoolSkillLearn", "UnbindItem");

    /** request class -> zero bytes after the result code. */
    private static final Map<String, Integer> ZEROS = new HashMap<>();

    static {
        ARCHIVE_ONLY.forEach(n -> ZEROS.put("Pq" + n, 16));
        ZEROS.put("PqShopBuy", 17);                 // [u32][u8][archive], the refusals of ItemHandlers / ProfessionHandlers
        ZEROS.put("PqProduceFromRecipe", 17);
        ZEROS.put("PqShopRebuy", 22);               // GameMessages.shopRebuyRefused
    }

    private FailureAnswers() {
    }

    /** the answer class of a request with a known refusal form, or null. */
    static String answerOf(String request) {
        return ZEROS.containsKey(request) ? "Pr" + request.substring(2) : null;
    }

    /** the refusal (result 1) of a request {@link #answerOf} knows. */
    static byte[] refusal(String request) {
        return PacketWriter.message(answerOf(request)).u32(ResultCodes.FAIL).zeros(ZEROS.get(request)).toBytes();
    }
}
