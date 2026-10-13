package dev.everplanet.server.npc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.function.LongUnaryOperator;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The subset of Lua used by the 43 NPC dialog scripts ({@code function npcScript(param) .. end}): if / elseif / else /
 * end blocks, conditions with and / or / not / comparisons, and the npcRes* statements (Python reference
 * npc_dialog.Script). Functions outside the known API evaluate to false and are reported as unknown.
 */
public final class NpcScript {

    /** what a script may ask about the player. */
    public record Context(boolean planetExists, LongPredicate questActive, int level, LongUnaryOperator itemCount, int job,
                          RandomGenerator rng) {
    }

    /** a query the client opens a window for ({@code $PlanetCreate}); its answer goes to onOk / onFail. */
    public record Query(String cmd, String ok, String fail) {
    }

    /** what the script produced. */
    public static final class Result {
        private final List<NpcDialog.Choice> selections = new ArrayList<>();
        private final Set<String> unknown = new HashSet<>();
        private String say;
        private Query query;
        private boolean cleared;

        public List<NpcDialog.Choice> selections() {
            return selections;
        }

        public String say() {
            return say;
        }

        public Query query() {
            return query;
        }

        public boolean cleared() {
            return cleared;
        }

        public Set<String> unknown() {
            return unknown;
        }
    }

    private static final Pattern CALL = Pattern.compile("^(\\w+)\\s*\\((.*)\\)$", Pattern.DOTALL);
    private static final Pattern STMT = Pattern.compile("^(\\w+)\\s*\\((.*)\\)\\s*;?$", Pattern.DOTALL);
    private static final Pattern ARG = Pattern.compile("\"[^\"]*\"|[^,]+");
    private static final Pattern CMP = Pattern.compile("^(.*?)\\s*(==|~=|>=|<=|>|<)\\s*(.*)$", Pattern.DOTALL);
    private static final Pattern IF = Pattern.compile("^if\\s+(.*)\\s+then$");
    private static final Pattern ELSEIF = Pattern.compile("^elseif\\s+(.*)\\s+then$");

    private final Context ctx;
    private final Result result = new Result();

    public NpcScript(Context ctx) {
        this.ctx = ctx;
    }

    /** a value: Long, Boolean. */
    private Object value(String expr) {
        String e = expr.strip();
        if (e.equals("true") || e.equals("false")) {
            return e.equals("true");
        }
        if (e.matches("^-?\\d+$")) {
            return Long.parseLong(e);
        }
        Matcher m = CALL.matcher(e);
        if (m.matches()) {
            String fn = m.group(1);
            String[] raw = m.group(2).split(",", -1);
            List<String> args = new ArrayList<>();
            for (String a : raw) {
                args.add(a.strip());
            }
            switch (fn) {
                case "isPlanetExists":
                    return ctx.planetExists();
                case "isQuestActive":
                    return ctx.questActive().test(Long.parseLong(args.get(1)));
                case "getLevel":
                    return (long) ctx.level();
                case "getItemCountInBag":
                    return ctx.itemCount().applyAsLong(Long.parseLong(args.get(1)));
                case "getJobClass":
                    return (long) ctx.job();
                case "random": {
                    long lo = args.size() > 1 ? Long.parseLong(args.get(0)) : 1;
                    long hi = args.size() > 1 ? Long.parseLong(args.get(1)) : Long.parseLong(args.get(0));
                    return ctx.rng() == null ? lo : lo + ctx.rng().nextLong(hi - lo + 1);
                }
                default:
                    result.unknown.add(fn);
                    return false;
            }
        }
        return false;
    }

    private static double num(Object o) {
        return o instanceof Boolean b ? (b ? 1 : 0) : ((Long) o).doubleValue();
    }

    private static boolean truthy(Object o) {
        return o instanceof Boolean b ? b : ((Long) o) != 0;
    }

    boolean cond(String expr) {
        String s = expr.strip();
        if (s.startsWith("(") && s.endsWith(")") && count(s, '(') == count(s, ')')) {
            String inner = s.substring(1, s.length() - 1);
            if (count(inner, '(') == count(inner, ')')) {
                s = inner;
            }
        }
        for (String op : new String[] {" and ", " or "}) {
            if (s.contains(op)) {
                boolean and = op.equals(" and ");
                boolean acc = and;
                for (String part : s.split(Pattern.quote(op), -1)) {
                    boolean v = cond(part);
                    acc = and ? acc && v : acc || v;
                }
                return acc;
            }
        }
        if (s.startsWith("not ")) {
            return !cond(s.substring(4));
        }
        Matcher m = CMP.matcher(s);
        if (m.matches()) {
            Object a = value(m.group(1));
            Object b = value(m.group(3));
            double x = num(a);
            double y = num(b);
            return switch (m.group(2)) {
                case "==" -> x == y;
                case "~=" -> x != y;
                case ">=" -> x >= y;
                case "<=" -> x <= y;
                case ">" -> x > y;
                default -> x < y;
            };
        }
        return truthy(value(s));
    }

    private static int count(String s, char c) {
        return (int) s.chars().filter(x -> x == c).count();
    }

    private void statement(String line) {
        Matcher m = STMT.matcher(line.strip());
        if (!m.matches()) {
            return;
        }
        String fn = m.group(1);
        List<String> args = new ArrayList<>();
        Matcher am = ARG.matcher(m.group(2));
        while (am.find()) {
            String a = am.group().strip();
            if (a.startsWith("\"")) {
                a = a.substring(1);
            }
            if (a.endsWith("\"")) {
                a = a.substring(0, a.length() - 1);
            }
            args.add(a);
        }
        switch (fn) {
            case "npcResAddSelection" -> {
                if (args.size() >= 3) {
                    result.selections.add(new NpcDialog.Choice(args.get(1), args.get(2), null));
                }
            }
            case "npcResSay" -> {
                if (args.size() >= 2) {
                    result.say = args.get(1);
                }
            }
            case "npcResSetQuery" -> {
                if (args.size() >= 4) {
                    result.query = new Query(args.get(1), args.get(2), args.get(3));
                }
            }
            case "npcResClearSelection" -> {
                result.selections.clear();
                result.cleared = true;
            }
            case "npcResHideServiceSelection" -> {
                // service list hidden: nothing to send on localhost (the client hides it itself)
            }
            default -> result.unknown.add(fn);
        }
    }

    /** runs a script body. */
    public Result run(String src) {
        List<String> lines = new ArrayList<>();
        for (String l : src.replace("\r", "").split("\n")) {
            String t = l.strip();
            if (!t.isEmpty() && !t.startsWith("function") && !t.startsWith("--")) {
                lines.add(t);
            }
        }
        if (!lines.isEmpty() && lines.get(lines.size() - 1).equals("end")) {
            lines.remove(lines.size() - 1);
        }
        List<boolean[]> stack = new ArrayList<>();          // {taking, done}
        for (String l : lines) {
            Matcher m = IF.matcher(l);
            if (m.matches()) {
                boolean ok = active(stack) && cond(m.group(1));
                stack.add(new boolean[] {ok, ok});
                continue;
            }
            m = ELSEIF.matcher(l);
            if (m.matches() && !stack.isEmpty()) {
                boolean[] top = stack.remove(stack.size() - 1);
                boolean ok = !top[1] && active(stack) && cond(m.group(1));
                stack.add(new boolean[] {ok, top[1] || ok});
                continue;
            }
            if (l.equals("else") && !stack.isEmpty()) {
                boolean[] top = stack.remove(stack.size() - 1);
                stack.add(new boolean[] {!top[1], true});
                continue;
            }
            if (l.equals("end") && !stack.isEmpty()) {
                stack.remove(stack.size() - 1);
                continue;
            }
            if (active(stack)) {
                statement(l);
            }
        }
        return result;
    }

    private static boolean active(List<boolean[]> stack) {
        for (boolean[] s : stack) {
            if (!s[0]) {
                return false;
            }
        }
        return true;
    }
}
