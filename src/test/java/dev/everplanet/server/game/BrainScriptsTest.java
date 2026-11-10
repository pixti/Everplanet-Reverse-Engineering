package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.combat.MonsterRecords;
import dev.everplanet.server.data.DataRoot;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The boss AI Lua runtime without a session: per-script environments and the call context (REVIEW 26.5). */
class BrainScriptsTest {

    static final String A = "function pick() return 1 end\n"
            + "function makeDecision(p) n = (n or 0) + 10; return setSkill(p.context, pick() + n) end";
    static final String B = "function pick() return 2 end\n"
            + "function makeDecision(p) n = (n or 0) + 20; return setSkill(p.context, pick() + n) end";
    static final String C = "getSkillIdx = nil\nsetSkill = nil\nfunction makeDecision(p) error('boom') end";

    private final List<Object> picks = new ArrayList<>();

    private static void def(Globals g, String name, Function<Varargs, Varargs> f) {
        g.set(name, new BrainScripts.Fn(f));
    }

    private static LuaTable param(Object ctx) {
        LuaTable p = new LuaTable();
        p.set("context", LuaValue.userdataOf(ctx));
        p.set("self", LuaValue.userdataOf("self"));
        p.set("combatTarget", LuaValue.userdataOf("player"));
        p.set("tick", LuaValue.valueOf(0));
        return p;
    }

    /** setSkill records the index, or "stale:idx" when the context is not the running call's (MonsterBrains.ctx). */
    private BrainScripts recording(Consumer<Globals> more) {
        BrainScripts[] bs = new BrainScripts[1];
        bs[0] = new BrainScripts(g -> {
            def(g, "getSkillIdx", a -> LuaValue.valueOf(-1));
            def(g, "setSkill", a -> {
                Object c = a.arg(1).isuserdata() ? a.arg(1).touserdata() : null;
                picks.add(c != null && c == bs[0].current() ? a.arg(2).toint() : "stale:" + a.arg(2).toint());
                return LuaValue.TRUE;
            });
            more.accept(g);
        });
        return bs[0];
    }

    private static void run(BrainScripts bs, LuaValue f, Object ctx) {
        bs.call(ctx, () -> f.call(param(ctx)));
    }

    @Test
    void scriptsDefiningTheSameGlobalsDoNotSeeEachOther() {
        BrainScripts bs = recording(g -> { });
        LuaValue fa = bs.function(A, "a");
        LuaValue fb = bs.function(B, "b");
        run(bs, fa, "ctxA");
        run(bs, fb, "ctxB");
        run(bs, fa, "ctxA");
        // one shared Globals gives [12, 32, 42]: B's pick and n replace A's
        assertEquals(List.of(11, 22, 21), picks);
        assertTrue(bs.base().rawget("pick").isnil(), "a script helper does not reach the base");
        assertTrue(bs.base().rawget("n").isnil());
        assertTrue(bs.base().rawget("makeDecision").isnil());
        assertSame(fa, bs.function(A, "a again"), "one load per script text");
    }

    @Test
    void stateIsPerScriptTextAndPerMonsterThroughTheHost() {
        // the same text under two monsters: one environment (n accumulates)
        BrainScripts bs = recording(g -> { });
        LuaValue f1 = bs.function(A, "monster1");
        LuaValue f2 = bs.function(A, "monster2");
        assertSame(f1, f2);
        run(bs, f1, "ctx1");
        run(bs, f2, "ctx2");
        assertEquals(List.of(11, 21), picks);

        // per-monster state lives in the host's iParam: the bomb (3050145) script aggroes once per monster
        ReferenceData.require("analysis/dttb-json/MonsterTable.json");
        String bomb = null;
        for (JsonNode r : new DataRoot(ReferenceData.root()).kTable("MonsterTable").rows()) {
            if (r.path("id").asLong() == 3050145 && r.get("b31") != null) {
                bomb = MonsterRecords.parse(r.get("b31")).get(0).lua();
            }
        }
        assertNotNull(bomb, "3050145 has a script");
        assertTrue(bomb.contains("2062145"), "the bomb's aggro skill");
        Map<Object, Map<Integer, Long>> iParam = new HashMap<>();
        List<String> trace = new ArrayList<>();
        BrainScripts[] ref = new BrainScripts[1];
        ref[0] = new BrainScripts(g -> {
            def(g, "getIParam", a -> LuaValue.valueOf(iParam.computeIfAbsent(a.arg(1).touserdata(), k -> new HashMap<>())
                    .getOrDefault(a.arg(2).toint(), 0L)));
            def(g, "setIParam", a -> {
                iParam.computeIfAbsent(a.arg(1).touserdata(), k -> new HashMap<>()).put(a.arg(2).toint(), (long) a.arg(3).todouble());
                return LuaValue.NONE;
            });
            def(g, "getSkillIdx", a -> LuaValue.valueOf((int) a.arg(2).todouble()));
            def(g, "getUnitDis", a -> LuaValue.valueOf(10));
            for (String n : List.of("setSkill", "setMoveApproach", "setStay")) {
                def(g, n, a -> {
                    trace.add(ref[0].current() + " " + n + "(" + a.arg(2).tojstring() + ")");
                    return LuaValue.TRUE;
                });
            }
        });
        LuaValue fb = ref[0].function(bomb, "bomb");
        run(ref[0], fb, "ctx1");
        run(ref[0], fb, "ctx1");
        run(ref[0], fb, "ctx2");
        assertEquals(List.of("ctx1 setSkill(2062145)", "ctx1 setMoveApproach(1.5)", "ctx2 setSkill(2062145)"), trace);
    }

    @Test
    void aNestedCallRestoresTheOuterContext() {
        BrainScripts[] ref = new BrainScripts[1];
        LuaValue[] inner = new LuaValue[2];
        BrainScripts bs = recording(g -> {
            def(g, "nested", a -> {
                ref[0].call("ctxB", () -> inner[0].call(param("ctxB")));
                return LuaValue.NONE;
            });
            def(g, "nestedError", a -> {
                ref[0].call("ctxC", () -> inner[1].call(param("ctxC")));
                return LuaValue.NONE;
            });
        });
        ref[0] = bs;
        inner[0] = bs.function("function makeDecision(p) return setSkill(p.context, 8) end", "inner");
        inner[1] = bs.function("function makeDecision(p) setSkill(p.context, 5); error('inner boom') end", "innerError");
        LuaValue outer = bs.function("function makeDecision(p) nested(); pcall(nestedError); return setSkill(p.context, 7) end", "outer");
        run(bs, outer, "ctxA");
        assertEquals(List.of(8, 5, 7), picks, "the outer setSkill after both inner calls still counts for ctxA");
        assertNull(bs.current());

        // the exception path out of the outermost call
        picks.clear();
        LuaValue failing = bs.function("function makeDecision(p) nested(); error('outer boom') end", "failing");
        assertThrows(LuaError.class, () -> run(bs, failing, "ctxA"));
        assertNull(bs.current());
        assertEquals(List.of(8), picks);
        Object back = bs.call("ctxD", () -> bs.call("ctxE", () -> "x") + bs.current());
        assertEquals("xctxD", back);
    }

    @Test
    void aFailingScriptDoesNotPoisonTheBaseOrTheOthers() {
        BrainScripts bs = recording(g -> { });
        LuaValue fc = bs.function(C, "c");
        assertThrows(LuaError.class, () -> run(bs, fc, "ctxC"));
        assertNull(bs.current());
        run(bs, bs.function(A, "a"), "ctxA");
        assertEquals(List.of(11), picks, "A still finds setSkill");
        assertTrue(bs.base().get("getSkillIdx").isfunction());
        assertTrue(bs.base().get("setSkill").isfunction());

        // a script that fails while loading: broken, its partial assignments dropped with its environment
        String bad = "setSkill = nil\nleftover = 1\nerror('load boom')\nfunction makeDecision(p) end";
        assertThrows(LuaError.class, () -> bs.function(bad, "bad"));
        assertTrue(bs.broken(bad));
        assertNull(bs.function(bad, "bad again"), "not loaded twice");
        String none = "x = 1";
        assertThrows(LuaError.class, () -> bs.function(none, "none"));
        assertTrue(bs.broken(none));
        assertTrue(bs.base().rawget("leftover").isnil());
        assertTrue(bs.base().get("setSkill").isfunction());
        run(bs, bs.function(B, "b"), "ctxB");
        assertEquals(List.of(11, 22), picks);
    }

    // ---- the 38 real scripts: per-script environments decide exactly like the shared Globals did ----------------------

    /** deterministic stub of the MonsterBrains host API ('tick' drives some variation); one per run. */
    private static final class StubHost {
        final List<String> trace = new ArrayList<>();
        final Map<Object, Map<Integer, Long>> iParam = new HashMap<>();
        final Map<Object, Map<Integer, Long>> uParam = new HashMap<>();
        long tick;

        private Map<Integer, Long> slots(Map<Object, Map<Integer, Long>> m, LuaValue ctx) {
            return m.computeIfAbsent(ctx.isuserdata() ? ctx.touserdata() : "?", k -> new HashMap<>());
        }

        private static Varargs found(Varargs a) {
            if (a.arg(3).istable()) {
                a.arg(3).set("unit", LuaValue.userdataOf("player"));
            }
            return LuaValue.TRUE;
        }

        void define(Globals g) {
            Map<String, Function<Varargs, Varargs>> h = new LinkedHashMap<>();
            h.put("getSkillIdx", a -> LuaValue.valueOf((int) (a.arg(2).todouble() % 7)));
            h.put("checkSkillUsable", a -> LuaValue.valueOf(((int) a.arg(2).todouble() + tick / 1000) % 3 == 0));
            h.put("checkTargetInReach", a -> LuaValue.valueOf(((int) a.arg(2).todouble()) % 2 == 0));
            h.put("getSkillRangeFar", a -> LuaValue.valueOf(2.0));
            for (String n : List.of("setSkill", "setMoveApproach", "setStay", "setMoveToUnit")) {
                h.put(n, a -> {
                    trace.add(n + "(" + a.arg(2).tojstring() + "," + a.arg(3).tojstring() + ")");
                    return LuaValue.TRUE;
                });
            }
            h.put("getIParam", a -> LuaValue.valueOf(slots(iParam, a.arg(1)).getOrDefault(a.arg(2).toint(), 0L)));
            h.put("getUParam", a -> LuaValue.valueOf(slots(uParam, a.arg(1)).getOrDefault(a.arg(2).toint(), 0L)));
            h.put("setIParam", a -> {
                slots(iParam, a.arg(1)).put(a.arg(2).toint(), (long) a.arg(3).todouble());
                return LuaValue.NONE;
            });
            h.put("setUParam", a -> {
                slots(uParam, a.arg(1)).put(a.arg(2).toint(), (long) a.arg(3).todouble());
                return LuaValue.NONE;
            });
            h.put("setIParamToUnit", a -> LuaValue.NONE);
            h.put("getDeltaTick", a -> LuaValue.valueOf((int) ((long) a.arg(2).todouble() - (long) a.arg(1).todouble())));
            h.put("getUnitDis", a -> LuaValue.valueOf(3.0 + (tick / 500) % 3));
            h.put("getUnitCurHp", a -> LuaValue.valueOf(100));
            h.put("getUnitMaxHp", a -> LuaValue.valueOf(200));
            h.put("getMonsterUnit", a -> tick % 2000 == 0 ? LuaValue.NIL : LuaValue.userdataOf("partner"));
            h.put("getMonsterCount", a -> LuaValue.valueOf(1));
            h.put("getMonsterCountInCircle", a -> LuaValue.valueOf((tick / 1000) % 2));
            h.put("fillSzUnitVector", a -> LuaValue.NONE);
            h.put("getHostileUnitCount", a -> LuaValue.valueOf(1));
            h.put("getUnitCountInRange", a -> LuaValue.valueOf(1));
            h.put("getRandomHostileTarget", StubHost::found);
            h.put("getUnitWhoMaximizeSubTargetCount", StubHost::found);
            h.put("getBuffAttachedUnit", a -> tick % 3000 == 0 ? LuaValue.userdataOf("player") : LuaValue.NIL);
            for (String n : List.of("addThreatToPartyMember", "setBuffAttachToUnit", "setBuffDetachToUnit", "say", "sendUiMessageToZone")) {
                h.put(n, a -> LuaValue.NONE);
            }
            h.forEach((n, f) -> def(g, n, f));
        }
    }

    private static final int ROUNDS = 20;

    /** the decision trace of ROUNDS calls of every script; shared = the former loader (one Globals for all scripts). */
    private static List<String> traces(List<String> scripts, boolean shared) {
        StubHost host = new StubHost();
        Globals g;
        BrainScripts bs = null;
        if (shared) {
            g = JsePlatform.standardGlobals();
            host.define(g);
        } else {
            bs = new BrainScripts(host::define);
            g = bs.base();
        }
        g.get("math").get("randomseed").call(LuaValue.valueOf(42));
        Map<String, LuaValue> compiled = new HashMap<>();
        List<String> out = new ArrayList<>();
        for (int r = 0; r < ROUNDS; r++) {
            for (int i = 0; i < scripts.size(); i++) {
                String s = scripts.get(i);
                LuaValue fn = compiled.get(s);
                if (fn == null) {
                    if (shared) {
                        g.set("makeDecision", LuaValue.NIL);
                        g.load(s, "monster" + i).call();
                        fn = g.get("makeDecision");
                    } else {
                        fn = bs.function(s, "monster" + i);
                    }
                    assertTrue(fn.isfunction(), "script " + i);
                    compiled.put(s, fn);
                }
                host.tick = 500L * (r * scripts.size() + i);
                host.trace.clear();
                String ctx = "ctx" + i;
                LuaTable p = new LuaTable();
                p.set("context", LuaValue.userdataOf(ctx));
                p.set("self", LuaValue.userdataOf("self" + i));
                p.set("combatTarget", LuaValue.userdataOf("player"));
                p.set("tick", LuaValue.valueOf((double) host.tick));
                LuaValue f = fn;
                if (shared) {
                    f.call(p);
                } else {
                    bs.call(ctx, () -> f.call(p));
                }
                out.add("s" + i + " r" + r + " " + host.trace);
            }
        }
        if (!shared) {
            assertTrue(g.rawget("makeDecision").isnil(), "no makeDecision in the base");
            assertTrue(g.rawget("dis").isnil(), "scratch globals stay in the script environments");
        }
        return out;
    }

    @Test
    void theRealScriptsDecideAsWithTheSharedGlobals() {
        ReferenceData.require("analysis/dttb-json/MonsterTable.json");
        Set<String> distinct = new LinkedHashSet<>();
        for (JsonNode r : new DataRoot(ReferenceData.root()).kTable("MonsterTable").rows()) {
            JsonNode b31 = r.get("b31");
            if (b31 != null) {
                for (MonsterRecords.Record x : MonsterRecords.parse(b31)) {
                    if (x.lua() != null) {
                        distinct.add(x.lua());
                    }
                }
            }
        }
        List<String> scripts = List.copyOf(distinct);
        assertEquals(38, scripts.size(), "distinct scripts");
        List<String> before = traces(scripts, true);
        List<String> after = traces(scripts, false);
        assertEquals(38 * ROUNDS, after.size());
        assertEquals(before, after);
        assertTrue(before.stream().map(x -> x.substring(x.indexOf('['))).distinct().count() > 10,
                "the stub host drives varied decisions");
    }
}
