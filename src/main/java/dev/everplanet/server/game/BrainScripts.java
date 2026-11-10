package dev.everplanet.server.game;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The Lua runtime of the boss AI scripts (MonsterBrains), without the session: one shared base (standard libraries +
 * the host functions, created on first use) and one environment table per script text whose metatable is
 * {@code {__index = base}}. A global a script assigns (helpers, scratch variables, even a host name) stays in that
 * script's environment; the base and the other scripts never see it (REVIEW 26.5). A script that fails to load is
 * remembered as broken and its environment dropped. Not thread-safe: one per session, used on the session's thread.
 */
final class BrainScripts {

    /** a host function. */
    static final class Fn extends VarArgFunction {
        private final Function<Varargs, Varargs> f;

        Fn(Function<Varargs, Varargs> f) {
            this.f = f;
        }

        @Override
        public Varargs invoke(Varargs a) {
            return f.apply(a);
        }
    }

    private final Consumer<Globals> hostApi;
    private Globals base;
    private LuaTable envMeta;
    private final Map<String, LuaValue> compiled = new HashMap<>();
    private final Set<String> broken = new HashSet<>();
    private Object cur;

    /** hostApi defines the host functions in the base (called once, when the base is created). */
    BrainScripts(Consumer<Globals> hostApi) {
        this.hostApi = hostApi;
    }

    /** the shared base: standard libraries + host functions. */
    Globals base() {
        if (base == null) {
            Globals g = JsePlatform.standardGlobals();
            hostApi.accept(g);
            base = g;
        }
        return base;
    }

    /** the script text failed to load before. */
    boolean broken(String script) {
        return broken.contains(script);
    }

    /**
     * the makeDecision of a script text, loaded once per text into its own environment; null when the text failed
     * before. Throws the LuaError of a failed load (the text is then broken).
     */
    LuaValue function(String script, String name) {
        if (broken.contains(script)) {
            return null;
        }
        LuaValue f = compiled.get(script);
        if (f != null) {
            return f;
        }
        try {
            Globals g = base();
            if (envMeta == null) {
                envMeta = new LuaTable();
                envMeta.rawset(LuaValue.INDEX, g);
            }
            LuaTable env = new LuaTable();
            env.setmetatable(envMeta);                  // no __newindex: a global assignment is a rawset into env
            g.load(script, name, env).call();
            f = env.rawget("makeDecision");             // the script's own, never one inherited from the base
            if (!f.isfunction()) {
                throw new LuaError("no makeDecision");
            }
            compiled.put(script, f);                    // the closure holds env (its _ENV upvalue)
            return f;
        } catch (LuaError e) {
            broken.add(script);
            throw e;
        }
    }

    /**
     * runs body with ctx as the current context (current()); the previous one is restored afterwards, also on an
     * exception, so a nested call does not clear the outer call's context.
     */
    <T> T call(Object ctx, Supplier<T> body) {
        Object outer = cur;
        cur = ctx;
        try {
            return body.get();
        } finally {
            cur = outer;
        }
    }

    /** the context of the innermost running call; null outside one. */
    Object current() {
        return cur;
    }
}
