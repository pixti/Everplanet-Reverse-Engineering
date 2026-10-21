package dev.everplanet.server.game;

import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.combat.MonsterRecords;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.skill.SkillData;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Boss AI scripts: the makeDecision(param) Lua of a MonsterTable b31 record (38 scripts, 46 monsters - 선장 크로우,
 * 트럼프 킹 / 퀸, 샤로크, 상어 통조림 ...) run with LuaJ, the server functions they call answered from the session.
 * The script picks one decision per call; the attack loop carries it out (WORK.md 4.76).
 * <pre>
 * param          context (this monster's AI state), self, combatTarget (the player), tick (server ms)
 * decisions      setSkill(ctx, idx, unit) / setMoveApproach(ctx, grid units, ?) / setStay(ctx, ms) / setMoveToUnit(ctx, unit, m, ?)
 * state          get/setIParam, get/setUParam (per monster), setIParamToUnit (the partner's), getDeltaTick(a, b) = b - a
 * skills         getSkillIdx (index in the record), checkSkillUsable (cooldown), checkTargetInReach, getSkillRangeFar (m)
 * units          getUnitDis (m), getUnitCurHp / MaxHp, getMonsterUnit / getMonsterCount / getMonsterCountInCircle (zone),
 *                fillSzUnitVector / getHostileUnitCount / getUnitCountInRange / getRandomHostileTarget /
 *                getBuffAttachedUnit / getUnitWhoMaximizeSubTargetCount (single player: the player when in range)
 * effects        setBuffAttachToUnit / setBuffDetachToUnit, say (StringBag key, '|' = alternatives), sendUiMessageToZone
 *                (StringBag key as a zone banner), addThreatToPartyMember (no party: nothing)
 * </pre>
 * Units: distances in metres (world units) except setMoveApproach (packet units = 0.25 m; '((rangeFar + 0.5) * 4) - 1'
 * in the 트럼프 킹 script, T3 #263 '격자 0.25'). Meanings beyond the names are LIKELY / GUESS; a script error falls back
 * to the plain attack rotation for that monster.
 */
final class MonsterBrains {

    enum Kind { SKILL, APPROACH, STAY, MOVE_TO, NONE }

    record Decision(Kind kind, CombatData.AttackSkill skill, double range, double ms, LiveMonster unit) {
    }

    /** a Lua unit: a monster, or the player (mon null). */
    private record Unit(LiveMonster mon) {
    }

    private static final Unit PLAYER = new Unit(null);
    private static final double MELEE_RANGE = 16.0;          // packet units: MonsterAi.ATTACK_RANGE

    /** one makeDecision call. */
    private static final class Ctx {
        final LiveMonster m;
        final CombatData.AttackProfile prof;
        final MonsterRecords.Record rec;
        final Map<Long, Double> ready;
        final double now;
        double szRadius = -1;
        Decision out;

        Ctx(LiveMonster m, CombatData.AttackProfile prof, MonsterRecords.Record rec, Map<Long, Double> ready, double now) {
            this.m = m;
            this.prof = prof;
            this.rec = rec;
            this.ready = ready;
            this.now = now;
        }
    }

    private static final class Fn extends VarArgFunction {
        private final Function<Varargs, Varargs> f;

        Fn(Function<Varargs, Varargs> f) {
            this.f = f;
        }

        @Override
        public Varargs invoke(Varargs a) {
            return f.apply(a);
        }
    }

    private final GameSession s;
    private Globals globals;
    private final Map<String, LuaValue> compiled = new HashMap<>();
    private final Set<String> broken = new HashSet<>();
    private final Set<Long> failed = new HashSet<>();
    private Ctx cur;
    private final Map<String, Integer> counts = new HashMap<>();
    private final Set<Long> decided = new HashSet<>();

    MonsterBrains(GameSession s) {
        this.s = s;
    }

    /** monster ids whose script failed in this session (GameConsole status). */
    List<Long> failedMonsters() {
        return failed.stream().sorted().toList();
    }

    /** makeDecision calls by decision kind (GameConsole status). */
    Map<String, Integer> decisions() {
        return Map.copyOf(counts);
    }

    /** monster ids whose script made a decision in this session. */
    List<Long> decidedMonsters() {
        return decided.stream().sorted().toList();
    }

    /** the monster has a Lua AI (and it has not failed in this session). */
    boolean scripted(LiveMonster m) {
        if (!s.options().luaAi() || failed.contains(m.monsterId)) {
            return false;
        }
        MonsterRecords.Record rec = s.data().combat().record(m.monsterId, s.dungeons().difficulty());
        return rec != null && rec.lua() != null && !broken.contains(rec.lua());
    }

    /** runs the monster's makeDecision; null when the script failed (the caller uses the plain rotation). */
    Decision decide(LiveMonster m, CombatData.AttackProfile prof, Map<Long, Double> ready, double now) {
        MonsterRecords.Record rec = s.data().combat().record(m.monsterId, s.dungeons().difficulty());
        LuaValue fn = function(rec.lua(), m.monsterId);
        if (fn == null) {
            return null;
        }
        Ctx c = new Ctx(m, prof, rec, ready, now);
        LuaTable param = new LuaTable();
        param.set("context", LuaValue.userdataOf(c));
        param.set("self", LuaValue.userdataOf(new Unit(m)));
        param.set("combatTarget", LuaValue.userdataOf(PLAYER));
        param.set("tick", LuaValue.valueOf((double) (s.ctx().clock().tickMs() & 0xffffffffL)));
        cur = c;
        try {
            fn.call(param);
        } catch (LuaError | IllegalArgumentException | IllegalStateException e) {
            failed.add(m.monsterId);
            s.log(String.format("AI LUA 0x%08X monster %d: script error - plain attacks from now on (%s)", m.inst, m.monsterId, e.getMessage()));
            return null;
        } finally {
            cur = null;
        }
        counts.merge(c.out == null ? "NONE" : c.out.kind().name(), 1, Integer::sum);
        decided.add(m.monsterId);
        if (c.out != null && c.out.kind() == Kind.SKILL) {
            s.log(String.format("AI LUA 0x%08X monster %d: makeDecision -> skill %d", m.inst, m.monsterId, c.out.skill().skill()));
        }
        return c.out != null ? c.out : new Decision(Kind.NONE, null, 0, 0, null);
    }

    private LuaValue function(String script, long monster) {
        if (broken.contains(script)) {
            return null;
        }
        LuaValue f = compiled.get(script);
        if (f != null) {
            return f;
        }
        try {
            Globals g = globals();
            g.set("makeDecision", LuaValue.NIL);
            g.load(script, "monster" + monster).call();
            f = g.get("makeDecision");
            if (!f.isfunction()) {
                throw new LuaError("no makeDecision");
            }
            compiled.put(script, f);
            return f;
        } catch (LuaError e) {
            broken.add(script);
            s.log(String.format("AI LUA monster %d: script does not load (%s)", monster, e.getMessage()));
            return null;
        }
    }

    // ---- the server functions ---------------------------------------------------------------------------------------

    private Globals globals() {
        if (globals != null) {
            return globals;
        }
        Globals g = JsePlatform.standardGlobals();
        def(g, "getSkillIdx", a -> {
            Ctx c = ctx(a.arg(1));
            long id = (long) a.arg(2).todouble();
            if (c != null) {
                for (int i = 0; i < c.rec.skills().size(); i++) {
                    if (c.rec.skills().get(i).skill() == id) {
                        return LuaValue.valueOf(i);
                    }
                }
            }
            return LuaValue.valueOf(-1);
        });
        def(g, "checkSkillUsable", a -> {
            Ctx c = ctx(a.arg(1));
            CombatData.AttackSkill k = skill(c, a.arg(2));
            return LuaValue.valueOf(k != null && c.ready.getOrDefault(k.skill(), 0.0) <= c.now && !c.m.stunned(c.now));
        });
        def(g, "checkTargetInReach", a -> {
            Ctx c = ctx(a.arg(1));
            CombatData.AttackSkill k = skill(c, a.arg(2));
            Unit u = unit(a.arg(3));
            return LuaValue.valueOf(k != null && u != null && alive(u) && MonsterAi.inRange(k, dist(c, new Unit(c.m), u)));
        });
        def(g, "getSkillRangeFar", a -> {
            CombatData.AttackSkill k = skill(ctx(a.arg(1)), a.arg(2));
            return LuaValue.valueOf(k == null ? MELEE_RANGE / 4 : (k.maxRange() > 0 ? k.maxRange() : MELEE_RANGE) / 4);
        });
        def(g, "setSkill", a -> {
            Ctx c = ctx(a.arg(1));
            CombatData.AttackSkill k = skill(c, a.arg(2));
            if (c != null && k != null) {
                c.out = new Decision(Kind.SKILL, k, 0, 0, null);
            }
            return LuaValue.TRUE;
        });
        def(g, "setMoveApproach", a -> {
            Ctx c = ctx(a.arg(1));
            if (c != null) {
                c.out = new Decision(Kind.APPROACH, null, Math.max(1, a.arg(2).todouble()), 0, null);
            }
            return LuaValue.TRUE;
        });
        def(g, "setStay", a -> {
            Ctx c = ctx(a.arg(1));
            if (c != null) {
                c.out = new Decision(Kind.STAY, null, 0, Math.max(0, a.arg(2).todouble()), null);
            }
            return LuaValue.TRUE;
        });
        def(g, "setMoveToUnit", a -> {
            Ctx c = ctx(a.arg(1));
            Unit u = unit(a.arg(2));
            if (c != null && u != null && u.mon() != null) {
                c.out = new Decision(Kind.MOVE_TO, null, 4 * Math.max(0.25, a.arg(3).todouble()), 0, u.mon());
            }
            return LuaValue.TRUE;
        });
        def(g, "getIParam", a -> param(ctx(a.arg(1)), true, a.arg(2)));
        def(g, "getUParam", a -> param(ctx(a.arg(1)), false, a.arg(2)));
        def(g, "setIParam", a -> setParam(ctx(a.arg(1)) == null ? null : cur.m, true, a.arg(2), a.arg(3)));
        def(g, "setUParam", a -> setParam(ctx(a.arg(1)) == null ? null : cur.m, false, a.arg(2), a.arg(3)));
        def(g, "setIParamToUnit", a -> {
            Unit u = unit(a.arg(1));
            return setParam(u == null ? null : u.mon(), true, a.arg(2), a.arg(3));
        });
        def(g, "getDeltaTick", a -> LuaValue.valueOf((int) ((long) a.arg(2).todouble() - (long) a.arg(1).todouble())));
        def(g, "getUnitDis", a -> {
            Unit u1 = unit(a.arg(1));
            Unit u2 = unit(a.arg(2));
            return LuaValue.valueOf(u1 == null || u2 == null ? 1e9 : dist(cur, u1, u2) / 4);
        });
        def(g, "getUnitCurHp", a -> {
            Unit u = unit(a.arg(1));
            return LuaValue.valueOf(u == null ? 0 : u.mon() != null ? u.mon().hp : s.player().hp());
        });
        def(g, "getUnitMaxHp", a -> {
            Unit u = unit(a.arg(1));
            return LuaValue.valueOf(u == null ? 1 : u.mon() != null ? u.mon().maxHp : s.vitals().statMax().hp());
        });
        def(g, "getMonsterUnit", a -> {
            Ctx c = ctx(a.arg(1));
            LiveMonster best = null;
            if (c != null) {
                double[] p = c.m.position(c.now);
                double bd = Double.MAX_VALUE;
                for (LiveMonster o : s.monsterScripts().ofId((long) a.arg(2).todouble())) {
                    double[] q = o.position(c.now);
                    double d = Math.hypot(q[0] - p[0], q[1] - p[1]);
                    if (o != c.m && d < bd) {
                        bd = d;
                        best = o;
                    }
                }
            }
            return best == null ? LuaValue.NIL : LuaValue.userdataOf(new Unit(best));
        });
        def(g, "getMonsterCount", a -> LuaValue.valueOf(ctx(a.arg(1)) == null ? 0 : s.monsterScripts().ofId((long) a.arg(2).todouble()).size()));
        def(g, "getMonsterCountInCircle", a -> {
            Ctx c = ctx(a.arg(1));
            int n = 0;
            if (c != null) {
                double r = 4 * a.arg(3).todouble();
                for (LiveMonster o : s.monsterScripts().ofId((long) a.arg(2).todouble())) {
                    if (dist(c, new Unit(c.m), new Unit(o)) <= r) {
                        n++;
                    }
                }
            }
            return LuaValue.valueOf(n);
        });
        def(g, "fillSzUnitVector", a -> {
            Ctx c = ctx(a.arg(1));
            if (c != null) {
                c.szRadius = a.arg(2).todouble();
            }
            return LuaValue.NONE;
        });
        def(g, "getHostileUnitCount", a -> LuaValue.valueOf(hostiles(ctx(a.arg(1)), -1).size()));
        def(g, "getUnitCountInRange", a -> LuaValue.valueOf(hostiles(ctx(a.arg(1)), a.arg(2).todouble()).size()));
        def(g, "getRandomHostileTarget", a -> found(hostiles(ctx(a.arg(1)), a.arg(2).todouble()), a.arg(3)));
        def(g, "getUnitWhoMaximizeSubTargetCount", a -> {
            Ctx c = ctx(a.arg(1));
            CombatData.AttackSkill k = skill(c, a.arg(2));
            List<Unit> in = new ArrayList<>();
            for (Unit u : hostiles(c, -1)) {
                if (k != null && MonsterAi.inRange(k, dist(c, new Unit(c.m), u))) {
                    in.add(u);
                }
            }
            return found(in, a.arg(3));
        });
        def(g, "getBuffAttachedUnit", a -> {
            Ctx c = ctx(a.arg(1));
            long buff = (long) a.arg(2).todouble();
            for (Unit u : hostiles(c, -1)) {
                var ab = s.buffs().ofGroup(s.data().buffs().group(buff));
                if (u.mon() == null && ab != null && ab.buff == buff) {
                    return LuaValue.userdataOf(u);
                }
            }
            return LuaValue.NIL;
        });
        def(g, "addThreatToPartyMember", a -> LuaValue.NONE);
        def(g, "setBuffAttachToUnit", a -> buff(unit(a.arg(1)), (long) a.arg(2).todouble(), true));
        def(g, "setBuffDetachToUnit", a -> buff(unit(a.arg(1)), (long) a.arg(2).todouble(), false));
        def(g, "say", a -> {
            Unit u = unit(a.arg(1));
            if (u != null && u.mon() != null && a.arg(2).isstring()) {
                String t = line(a.arg(2).tojstring());
                s.send("PdZoSay", GameMessages.zoSay(u.mon().inst, t), String.format("gen(monster 0x%08X AI says '%s')", u.mon().inst, t));
            }
            return LuaValue.NONE;
        });
        def(g, "sendUiMessageToZone", a -> {
            // 선장 크로우 has one call with the context inside the string ("param.context, uiAlert"): no context, nothing shown
            if (ctx(a.arg(1)) != null && a.arg(3).isstring()) {
                String key = a.arg(3).tojstring();
                String t = s.data().stringBag().text(key);
                int type = GameMessages.uiMessageType(a.arg(2).tojstring());
                if (type < 0) {
                    s.monsterScripts().notice(t != null ? t : key, "AI " + a.arg(2).tojstring() + " " + key);
                } else {
                    String text = s.data().stringBag().resolve(t != null ? t : key);
                    s.send("PdUiMessage", GameMessages.uiMessage(type, text, ""), "gen(AI " + a.arg(2).tojstring() + " (" + type + ") '" + text + "')");
                }
            }
            return LuaValue.NONE;
        });
        globals = g;
        return g;
    }

    private static void def(Globals g, String name, Function<Varargs, Varargs> f) {
        g.set(name, new Fn(f));
    }

    private Ctx ctx(LuaValue v) {
        Object o = v.isuserdata() ? v.touserdata() : null;
        return o instanceof Ctx c && c == cur ? c : null;
    }

    private static Unit unit(LuaValue v) {
        Object o = v.isuserdata() ? v.touserdata() : null;
        return o instanceof Unit u ? u : null;
    }

    private static CombatData.AttackSkill skill(Ctx c, LuaValue idx) {
        if (c == null || !idx.isnumber()) {
            return null;
        }
        int i = idx.toint();
        if (i < 0 || i >= c.rec.skills().size()) {
            return null;
        }
        return c.prof.skill(c.rec.skills().get(i).skill());
    }

    private double[] pos(Ctx c, Unit u) {
        double now = c == null ? GameSession.now() : c.now;
        return u.mon() != null ? u.mon().position(now) : s.playerPos();
    }

    private boolean alive(Unit u) {
        return u.mon() != null ? u.mon().hp > 0 : !s.player().isDead() && s.playerPos() != null;
    }

    /** packet units. */
    private double dist(Ctx c, Unit a, Unit b) {
        double[] p = pos(c, a);
        double[] q = pos(c, b);
        return p == null || q == null ? 1e9 : Math.hypot(p[0] - q[0], p[1] - q[1]);
    }

    /** the hostile units around the monster: the player when alive and within the radius (m; < 0 = the filled vector's). */
    private List<Unit> hostiles(Ctx c, double radius) {
        List<Unit> out = new ArrayList<>();
        if (c == null || !alive(PLAYER)) {
            return out;
        }
        double r = radius >= 0 ? radius : c.szRadius;
        if (r < 0 || dist(c, new Unit(c.m), PLAYER) <= 4 * r) {
            out.add(PLAYER);
        }
        return out;
    }

    private static Varargs found(List<Unit> units, LuaValue table) {
        if (units.isEmpty()) {
            return LuaValue.FALSE;
        }
        if (table.istable()) {
            table.set("unit", LuaValue.userdataOf(units.get(0)));
        }
        return LuaValue.TRUE;
    }

    private LuaValue param(Ctx c, boolean i, LuaValue slot) {
        if (c == null) {
            return LuaValue.valueOf(0);
        }
        Long v = (i ? c.m.iParam : c.m.uParam).get(slot.toint());
        return LuaValue.valueOf(v == null ? 0 : (double) v);
    }

    private static Varargs setParam(LiveMonster m, boolean i, LuaValue slot, LuaValue value) {
        if (m != null) {
            (i ? m.iParam : m.uParam).put(slot.toint(), (long) value.todouble());
        }
        return LuaValue.NONE;
    }

    private Varargs buff(Unit u, long buff, boolean on) {
        if (u == null) {
            return LuaValue.NONE;
        }
        if (u.mon() != null) {
            if (on) {
                SkillHandlers.debuffs(s, u.mon(), 0, List.of(new SkillData.HitBuff(buff, 1.0)));
            } else {
                SkillHandlers.undebuff(s, u.mon(), buff, "AI script");
            }
        } else if (on) {
            s.buffs().on(buff, "monster AI script");
        } else {
            s.buffs().off(buff, "monster AI script");
        }
        return LuaValue.NONE;
    }

    /** a StringBag line; 'a|b' = one of the alternatives (GUESS). */
    private String line(String key) {
        String t = s.data().stringBag().text(key);
        if (t == null) {
            return key;
        }
        String[] alt = t.split("\\|");
        return alt[s.rng().nextInt(alt.length)];
    }
}
