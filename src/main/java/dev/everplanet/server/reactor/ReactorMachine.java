package dev.everplanet.server.reactor;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ReactorTable b7 = a reactor's state machine (Python reference reactor_machine.py, decoded from 2,861 rows +
 * T1-20261004-013539). State index (PdReactorChangeState) = position in b7 order (CONFIRMED by captured values).
 *
 * <pre>
 * b7         = [n states, state x n]
 * state      = [flags][name][0x02 model][0x04 anim][0x08 int][0x10 int][0x20 fx][0x40 sound][0x80 space id][0x100 radius]
 *              [0x400 n triggers, trigger x n]
 * trigger    = [flags][0x100 1, ms][0x03 int][0x01 shape][0x04 cast ms][0x08 kind, text][0x10 str][0x20 str][0x40 str]
 *              [0x80 radius][0x200 int, signal][0x400 n, transitions][0x800 int][0x1000 int]
 * transition = [flags][0x01 next state][0x02 probability /2^20][0x04 1, n actions, action x n]
 * </pre>
 * Next state 'Death' = the reactor disappears and comes back after ReactorTable b1 ms.
 */
public final class ReactorMachine {

    public enum TriggerType { TIMER, SIGNAL, INTERACT }

    public record Transition(int kind, String next, Long probability, List<JsonNode> actions) {
    }

    public record Trigger(int flags, TriggerType type, Long ms, Long castMs, String text, String signal, List<Transition> transitions) {
    }

    public record State(int flags, String name, String model, Long spaceId, Long radiusBits, List<Trigger> triggers) {
    }

    /** a parse failure (the reactor then has no machine and falls back to the simple gather path). */
    public static final class ParseError extends Exception {
        private static final long serialVersionUID = 1L;

        ParseError(String m) {
            super(m);
        }
    }

    private static final class Cursor {
        final List<JsonNode> v;
        int p;

        Cursor(JsonNode b7) {
            v = Json.list(b7);
        }

        JsonNode take() throws ParseError {
            if (p >= v.size()) {
                throw new ParseError("end of b7");
            }
            return v.get(p++);
        }

        long integer() throws ParseError {
            JsonNode x = take();
            if (!Json.isInt(x)) {
                throw new ParseError("expected int at " + (p - 1) + ", got " + x);
            }
            return Json.asLong(x);
        }

        String text() throws ParseError {
            JsonNode x = take();
            if (!x.isTextual()) {
                throw new ParseError("expected str at " + (p - 1) + ", got " + x);
            }
            return x.asText();
        }

        JsonNode dict() throws ParseError {
            JsonNode x = take();
            if (!x.isObject()) {
                throw new ParseError("expected action at " + (p - 1));
            }
            return x;
        }
    }

    private ReactorMachine() {
    }

    public static List<State> parse(JsonNode b7) throws ParseError {
        Cursor r = new Cursor(b7);
        long n = r.integer();
        List<State> states = new ArrayList<>();
        for (long i = 0; i < n; i++) {
            int f = (int) r.integer();
            String name = r.text();
            String model = null;
            Long space = null;
            Long radius = null;
            if ((f & 0x02) != 0) {
                model = r.text();
            }
            if ((f & 0x04) != 0) {
                r.text();
            }
            if ((f & 0x08) != 0) {
                r.integer();
            }
            if ((f & 0x10) != 0) {
                r.integer();
            }
            if ((f & 0x20) != 0) {
                r.text();
            }
            if ((f & 0x40) != 0) {
                r.text();
            }
            if ((f & 0x80) != 0) {
                space = r.integer();
            }
            if ((f & 0x100) != 0) {
                radius = r.integer();
            }
            List<Trigger> triggers = new ArrayList<>();
            if ((f & 0x400) != 0) {
                long nt = r.integer();
                for (long t = 0; t < nt; t++) {
                    triggers.add(trigger(r));
                }
            }
            if ((f & ~0x5ff) != 0) {
                throw new ParseError("state flags 0x" + Integer.toHexString(f));
            }
            states.add(new State(f, name, model, space, radius, List.copyOf(triggers)));
        }
        if (r.p != r.v.size()) {
            throw new ParseError((r.v.size() - r.p) + " trailing values");
        }
        return states;
    }

    private static Trigger trigger(Cursor r) throws ParseError {
        int f = (int) r.integer();
        TriggerType type = (f & 0x100) != 0 ? TriggerType.TIMER : (f & 0x200) != 0 ? TriggerType.SIGNAL : TriggerType.INTERACT;
        Long ms = null;
        Long cast = null;
        String text = null;
        String signal = null;
        if ((f & 0x100) != 0) {
            r.integer();
            ms = r.integer();
        }
        if ((f & 0x03) != 0) {
            r.integer();
        }
        if ((f & 0x01) != 0) {
            r.integer();
        }
        if ((f & 0x04) != 0) {
            cast = r.integer();
        }
        if ((f & 0x08) != 0) {
            r.integer();
            text = r.text();
        }
        for (int bit : new int[] {0x10, 0x20, 0x40}) {
            if ((f & bit) != 0) {
                r.text();
            }
        }
        if ((f & 0x80) != 0) {
            r.integer();
        }
        if ((f & 0x200) != 0) {
            r.integer();
            signal = r.text();
        }
        List<Transition> trs = new ArrayList<>();
        if ((f & 0x400) != 0) {
            long n = r.integer();
            for (long i = 0; i < n; i++) {
                trs.add(transition(r));
            }
        }
        if ((f & 0x800) != 0) {
            r.integer();
        }
        if ((f & 0x1000) != 0) {
            r.integer();
        }
        if ((f & ~0x1fff) != 0) {
            throw new ParseError("trigger flags 0x" + Integer.toHexString(f));
        }
        return new Trigger(f, type, ms, cast, text, signal, List.copyOf(trs));
    }

    private static Transition transition(Cursor r) throws ParseError {
        int f = (int) r.integer();
        String next = null;
        Long prob = null;
        List<JsonNode> actions = new ArrayList<>();
        if ((f & 0x01) != 0) {
            next = r.text();
        }
        if ((f & 0x02) != 0) {
            prob = r.integer();
        }
        if ((f & 0x04) != 0) {
            r.integer();
            long n = r.integer();
            for (long i = 0; i < n; i++) {
                actions.add(r.dict());
            }
        }
        if ((f & ~0x07) != 0) {
            throw new ParseError("transition flags 0x" + Integer.toHexString(f));
        }
        return new Transition(f, next, prob, List.copyOf(actions));
    }

    /** every reactor's machine (null for rows that do not parse). */
    public static Map<Long, List<State>> parseAll(DttbTable table, int[] failures) {
        Map<Long, List<State>> out = new HashMap<>();
        for (JsonNode row : table.rows()) {
            try {
                out.put(Json.asLong(row.get("id")), parse(row.get("b7")));
            } catch (ParseError | RuntimeException e) {
                failures[0]++;
            }
        }
        return out;
    }

    public static int stateIndex(List<State> states, String name) {
        for (int i = 0; i < states.size(); i++) {
            if (states.get(i).name().equals(name)) {
                return i;
            }
        }
        return -1;
    }
}
