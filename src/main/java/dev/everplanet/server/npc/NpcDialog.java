package dev.everplanet.server.npc;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.protocol.PacketWriter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * NPC dialog state machines from NpcTable b11 (Python reference npc_dialog.py; decoded from the 1,164 rows and the
 * T1 planet-creation dialog).
 *
 * <pre>
 * b11   = [n states, state x n]
 * state = [flags][0x01 name][0x02 text][0x04 int][0x08 n choices, (choice flags, 0x01 next, 0x02 label, 0x04 quest,
 *          0x08, 0x10 item, 0x20 count, 0x40) x n][0x10 1, n actions, action x n][0x20 Lua script][0x40 int]
 * PdNpcInteractResponse [u32 1][u32 npc][i32 -1][u32 0][u8 1][u8 1][wstr query][wstr text][u32 0][u32 n][wstr label x n]
 *                       [u8 0][u8 0][u8 1][state name, 9 B zero padded]
 * </pre>
 */
public final class NpcDialog {

    /** one dialog state. */
    public record State(int flags, String name, String text, List<Choice> choices, List<JsonNode> actions, String script) {
    }

    /** a choice: next state, label, optional quest filter. */
    public record Choice(String next, String label, Long quest) {
    }

    /** a parse failure of one row (the row is then not used). */
    public static final class ParseError extends Exception {
        private static final long serialVersionUID = 1L;

        ParseError(String m) {
            super(m);
        }
    }

    private NpcDialog() {
    }

    /** parses NpcTable b11 into states (empty list for an empty / missing field). */
    public static List<State> parse(JsonNode b11) throws ParseError {
        List<JsonNode> v = Json.list(b11);
        List<State> states = new ArrayList<>();
        if (v.isEmpty()) {
            return states;
        }
        int[] p = {0};
        long n = takeInt(v, p);
        for (long i = 0; i < n; i++) {
            int f = (int) takeInt(v, p);
            String name = null;
            String text = "";
            List<Choice> choices = new ArrayList<>();
            List<JsonNode> actions = new ArrayList<>();
            String script = null;
            if ((f & 0x01) != 0) {
                name = takeName(v, p);
            }
            if ((f & 0x02) != 0) {
                text = takeStr(v, p);
            }
            if ((f & 0x04) != 0) {
                takeInt(v, p);
            }
            if ((f & 0x08) != 0) {
                long nc = takeInt(v, p);
                for (long c = 0; c < nc; c++) {
                    int cf = (int) takeInt(v, p);
                    String next = null;
                    String label = "";
                    Long quest = null;
                    if ((cf & 0x01) != 0) {
                        next = takeName(v, p);
                    }
                    if ((cf & 0x02) != 0) {
                        label = takeStr(v, p);
                    }
                    if ((cf & 0x04) != 0) {
                        quest = takeInt(v, p);
                    }
                    for (int bit : new int[] {0x08, 0x10, 0x20, 0x40}) {
                        if ((cf & bit) != 0) {
                            takeInt(v, p);
                        }
                    }
                    if ((cf & ~0x7f) != 0) {
                        throw new ParseError("choice flags 0x" + Integer.toHexString(cf));
                    }
                    choices.add(new Choice(next, label, quest));
                }
            }
            if ((f & 0x10) != 0) {
                takeInt(v, p);
                long na = takeInt(v, p);
                for (long a = 0; a < na; a++) {
                    JsonNode x = take(v, p);
                    if (!x.isObject()) {
                        throw new ParseError("expected action at " + (p[0] - 1));
                    }
                    actions.add(x);
                }
            }
            if ((f & 0x20) != 0) {
                script = takeStr(v, p);
            }
            if ((f & 0x40) != 0) {
                takeInt(v, p);
            }
            if ((f & ~0x7f) != 0) {
                throw new ParseError("state flags 0x" + Integer.toHexString(f));
            }
            states.add(new State(f, name, text, List.copyOf(choices), List.copyOf(actions), script));
        }
        if (p[0] != v.size()) {
            throw new ParseError((v.size() - p[0]) + " trailing");
        }
        return states;
    }

    private static JsonNode take(List<JsonNode> v, int[] p) throws ParseError {
        if (p[0] >= v.size()) {
            throw new ParseError("end");
        }
        return v.get(p[0]++);
    }

    private static long takeInt(List<JsonNode> v, int[] p) throws ParseError {
        JsonNode x = take(v, p);
        if (!Json.isInt(x)) {
            throw new ParseError("expected int at " + (p[0] - 1));
        }
        return Json.asLong(x);
    }

    private static String takeStr(List<JsonNode> v, int[] p) throws ParseError {
        JsonNode x = take(v, p);
        if (!x.isTextual()) {
            throw new ParseError("expected str at " + (p[0] - 1));
        }
        return x.asText();
    }

    /** numeric state names come out of the extractor as ints. */
    private static String takeName(List<JsonNode> v, int[] p) throws ParseError {
        JsonNode x = take(v, p);
        if (Json.isInt(x)) {
            return Long.toString(Json.asLong(x));
        }
        if (!x.isTextual()) {
            throw new ParseError("expected name at " + (p[0] - 1));
        }
        return x.asText();
    }

    // ---- rendering ---------------------------------------------------------------------------------------------------

    /** a rendered state: text, selections, pending query, unknown script functions. */
    public record Rendered(String text, List<Choice> selections, NpcScript.Query query, Set<String> unknown) {
    }

    /** text and selections of a state after running its script. */
    public static Rendered render(State st, NpcScript.Context ctx) {
        NpcScript.Result r = st.script() != null ? new NpcScript(ctx).run(st.script()) : new NpcScript.Result();
        List<Choice> sels = new ArrayList<>();
        if (!r.cleared()) {
            for (Choice c : st.choices()) {
                sels.add(new Choice(c.next(), c.label(), null));      // the reference drops the quest filter here
            }
        }
        sels.addAll(r.selections());
        String text = r.say() != null ? r.say() : st.text();
        return new Rendered(text, sels, r.query(), r.unknown());
    }

    /** '#sb(key)' label -> the NPC's b12 text (labels arrive resolved on T1, npcResSay texts keep the marker). */
    public static String stringBag(Map<String, String> sb, String text) {
        if (text != null && text.startsWith("#sb(") && text.endsWith(")")) {
            String key = text.substring(4, text.length() - 1);
            if (key.chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '_')) {
                return sb.getOrDefault(key, text);
            }
        }
        return text;
    }

    /** state name field: ASCII, 8 bytes max, zero padded to 9. */
    static byte[] nameField(String name) {
        byte[] b = (name == null ? "" : name).getBytes(StandardCharsets.US_ASCII);
        byte[] out = new byte[9];
        System.arraycopy(b, 0, out, 0, Math.min(8, b.length));
        return out;
    }

    public static byte[] response(long npcInst, String text, List<String> labels, String stateName, String query) {
        PacketWriter w = PacketWriter.message("PdNpcInteractResponse").u32(1).u32(npcInst).i32(-1).u32(0).u8(1).u8(1)
                .wstr(query == null ? "" : query).wstr(text == null ? "" : text).u32(0).u32(labels.size());
        labels.forEach(w::wstr);
        return w.u8(0).u8(0).u8(1).bytes(nameField(stateName)).toBytes();
    }
}
