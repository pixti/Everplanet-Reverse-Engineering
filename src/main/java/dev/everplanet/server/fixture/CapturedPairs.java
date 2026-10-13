package dev.everplanet.server.fixture;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Captured request -> answer pairs of every T1 session (fixtures/T1-pairs.json; Python reference profile_t1.pair_answer),
 * used for requests the server has no generator for (channel info, room list, party board, cash shop balance, card book,
 * some skill buffs). Nothing is generalized:
 * <ul>
 *   <li>the request bytes must equal a captured request of that kind (a client tick range may differ);</li>
 *   <li>'state' kinds only with the capture's own character (899), 'free' kinds only when the answer does not carry the
 *       capture character's id;</li>
 *   <li>NPC-dialog kinds: the open dialog NPC must be the capture's.</li>
 * </ul>
 * Identical requests captured several times are answered with the next capture in time order, the last one repeating.
 */
public final class CapturedPairs {

    /** one captured answer packet. */
    public record Answer(String cls, byte[] body, long dtMs) {
    }

    /** a pair chosen for a request: the answer ('response'), every answer packet ('responses'), session, occurrence. */
    public record Match(Answer response, List<Answer> answers, String session, int occurrence, int occurrences) {
    }

    private record Pair(String kind, byte[] request, int[] ignore, String binding, long playerId, boolean npcContext, Long dialogNpc,
                        boolean answerCarriesPlayer, Answer response, List<Answer> answers, String session, int order, long t) {
    }

    private final List<Pair> pairs;
    private final Map<String, Integer> used = new HashMap<>();

    private CapturedPairs(List<Pair> pairs) {
        this.pairs = pairs;
    }

    public static CapturedPairs load(DataRoot root) {
        Path f = root.resolve(DataRoot.FIXTURES + "T1-pairs.json");
        List<Pair> out = new ArrayList<>();
        if (Files.isRegularFile(f)) {
            HexFormat hex = HexFormat.of();
            for (JsonNode p : Json.read(f).path("pairs")) {
                if (!p.path("response").isObject()) {
                    continue;
                }
                List<Answer> answers = new ArrayList<>();
                JsonNode rs = p.path("responses").isArray() && p.path("responses").size() > 0 ? p.path("responses")
                        : Json.MAPPER.createArrayNode().add(p.path("response"));
                for (JsonNode r : rs) {
                    answers.add(new Answer(r.path("cls").asText(), hex.parseHex(r.path("hex").asText()), r.path("dt_ms").asLong()));
                }
                int[] ig = p.path("request_ignore").isArray() ? new int[] {p.get("request_ignore").get(0).asInt(), p.get("request_ignore").get(1).asInt()} : null;
                out.add(new Pair(p.path("kind").asText(), hex.parseHex(p.path("request_hex").asText()), ig, p.path("binding").asText(),
                        p.path("player_id").asLong(), p.path("npc_context").asBoolean(), p.hasNonNull("dialog_npc") ? p.get("dialog_npc").asLong() : null,
                        Json.truthy(p.get("response_player_id_at")),
                        new Answer(p.path("response").path("cls").asText(), hex.parseHex(p.path("response").path("hex").asText()),
                                p.path("response").path("dt_ms").asLong()),
                        List.copyOf(answers), p.path("session").asText(), p.path("order").asInt(),
                        p.path("t").asLong()));
            }
        }
        return new CapturedPairs(out);
    }

    private static boolean sameRequest(Pair p, byte[] request) {
        if (p.ignore() != null) {
            int a = p.ignore()[0];
            int b = p.ignore()[1];
            return p.request().length == request.length && Arrays.equals(p.request(), 0, a, request, 0, a)
                    && Arrays.equals(p.request(), b, p.request().length, request, b, request.length);
        }
        return Arrays.equals(p.request(), request);
    }

    /** the answer for a request, or null with {@code why[0]} = the reason. */
    public synchronized Match answer(String kind, byte[] request, Long dialogNpc, long playerId, String[] why) {
        List<Pair> same = pairs.stream().filter(p -> p.kind().equals(kind) && sameRequest(p, request)).toList();
        if (same.isEmpty()) {
            why[0] = "request bytes not observed on the T1 server";
            return null;
        }
        List<Pair> ok = new ArrayList<>();
        TreeSet<String> reasons = new TreeSet<>();
        for (Pair p : same) {
            if (p.binding().equals("state") && p.playerId() != playerId) {
                reasons.add("captured only with character " + p.playerId() + " (state-bound)");
                continue;
            }
            if (p.binding().equals("free") && p.answerCarriesPlayer()) {
                reasons.add("captured answer carries character " + p.playerId());
                continue;
            }
            if (p.npcContext() && !Objects.equals(p.dialogNpc(), dialogNpc)) {
                reasons.add(String.format("dialog NPC %s != captured 0x%08X", dialogNpc == null ? "none" : String.format("0x%08X", dialogNpc),
                        p.dialogNpc() == null ? 0 : p.dialogNpc()));
                continue;
            }
            ok.add(p);
        }
        if (ok.isEmpty()) {
            why[0] = String.join("; ", reasons);
            return null;
        }
        ok.sort(Comparator.comparingInt(Pair::order).thenComparingLong(Pair::t));
        String key = kind + ":" + HexFormat.of().formatHex(request);
        int n = used.merge(key, 1, Integer::sum) - 1;
        Pair p = ok.get(Math.min(n, ok.size() - 1));
        return new Match(p.response(), p.answers(), p.session(), Math.min(n, ok.size() - 1) + 1, ok.size());
    }
}
