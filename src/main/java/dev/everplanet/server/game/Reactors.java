package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.planet.PlanetData;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.reactor.ReactorMachine;
import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.Spawns;
import dev.everplanet.server.world.WorldMessages;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Reactors of the zone: the ReactorTable b7 state machine (Python reference reactor_engine.py;
 * analysis/world/features/reactors.md) and the breakable barrels.
 *
 * <pre>
 * interact  PqReactorTrigger [inst][arg] -> conditions (PiQuestFilter / PiItemCheck / PiItemTake / daily gift) ->
 *           fail: PrReactorTrigger fail [msg]; ok: PrReactorTrigger ok -> PdReactorChangeState [state] -> actions
 *           -> 'Death': PcZoRemove + PdReactorRemovedNotify, back after ReactorTable b1 ms
 * timer     a state's 1280 trigger runs after its ms (autostart for display-only chains: geysers, traps)
 * signal    PiReactorCall [target reactor][signal][radius] -> that reactor's trigger with the same signal
 * T1 orders: cow 5010011 ok, state 1, inventory (take + give), mission; +3.5 s state 0. Brazier 5010014 ok, state 1,
 *           PdZoneEffect; +1.0 s state 2, PcMonsterAppear x2 + PdZoSay + '@smoke'; +4 s state 0.
 * </pre>
 */
public final class Reactors {

    /** regen of a field-map breakable without regenTime (T3 #281, LIKELY). */
    private static final long FIELD_BREAKABLE_REGEN_MS = 30_000;

    private static final Set<String> AUTO_SAFE = Set.of("PiZoneEffect", "PiSay", "PiComment");
    private static final Set<String> CONDITIONS = Set.of("PiQuestFilter", "PiItemCheck", "PiBuffCheck", "PiPlanetCheck", "PiEquipCheck",
            "PiDungeonCheck", "PiRegionCheck", "PiComment");
    private static final double AREA_PERIOD_S = 0.2;
    private static final double AREA_DZ = 3.0;
    static final long SANDBAG_HP = 999999;

    /** a reactor in the zone: its spawn (null for the planet spring), machine state, timer token, area. */
    public static final class Live {
        final long inst;
        final long reactorId;
        final Spawns.Reactor spawn;
        final byte[] appear;
        /** position override in packet units (a broken barrel acting like a reactor), or null. */
        double[] fixedPos;
        int state;
        boolean gone;
        int token;
        Area area;
        List<byte[]> pendingInv = new ArrayList<>();
        String pendingWhy = "";

        Live(long inst, long reactorId, Spawns.Reactor spawn, byte[] appear) {
            this.inst = inst;
            this.reactorId = reactorId;
            this.spawn = spawn;
            this.appear = appear;
        }
    }

    private static final class Area {
        final long space;
        final double radius;
        final Regions.Space scripts;
        final Object key;
        final String name;
        boolean inside;

        Area(long space, double radius, Regions.Space scripts, Object key, String name) {
            this.space = space;
            this.radius = radius;
            this.scripts = scripts;
            this.key = key;
            this.name = name;
        }
    }

    private static final java.util.concurrent.atomic.AtomicLong SPAWNED = new java.util.concurrent.atomic.AtomicLong(0x58000000L);

    private final GameSession s;
    private final Map<Long, Live> live = new LinkedHashMap<>();

    Reactors(GameSession s) {
        this.s = s;
    }

    public Map<Long, Live> all() {
        return live;
    }

    /** NPCs created by scripts in this zone: instance -> {npc id, x, y} (packet units). */
    final Map<Long, long[]> scriptNpcs = new LinkedHashMap<>();
    /** portals created by scripts in this zone: instance -> (destination map, dummy). */
    final Map<Long, Object[]> scriptPortals = new LinkedHashMap<>();

    void reset(Map<Long, Spawns.Reactor> zone) {
        live.clear();
        scriptNpcs.clear();
        scriptPortals.clear();
        zone.forEach((i, r) -> live.put(i, new Live(i, r.reactorId(), r, null)));
    }

    /** a map reactor that becomes live later (the clear reward chest). */
    void putSpawn(Spawns.Reactor r) {
        live.put(r.inst(), new Live(r.inst(), r.reactorId(), r, null));
    }

    void put(long inst, long reactorId, byte[] appear) {
        live.put(inst, new Live(inst, reactorId, null, appear));
    }

    private List<ReactorMachine.State> machine(long rid) {
        return s.services().reactorMachine(rid);
    }

    /** position of a reactor in packet units. */
    double[] pos(Live r) {
        if (r.fixedPos != null) {
            return r.fixedPos.clone();
        }
        if (r.spawn != null) {
            return new double[] {r.spawn.pos()[0] * 4, r.spawn.pos()[1] * 4};
        }
        if (r.appear != null && r.appear.length >= 36) {
            var rd = new PacketReader(r.appear, 24);
            return new double[] {rd.f32() * 4, rd.f32() * 4};
        }
        double[] pp = s.playerPos();
        return pp != null ? pp : new double[2];
    }

    // ---- interaction ----------------------------------------------------------------------------------------------------

    /** PqReactorTrigger. */
    public void trigger(long inst, long arg) {
        Live r = live.get(inst);
        if (s.options().reactorEngine() && r != null && machine(r.reactorId) != null) {
            interact(r, arg);
            return;
        }
        // fallback (no machine): T2 gather form - answer, death / regen by ReactorTable b1, PiItemGive under its filter
        long pid = s.playerId();
        s.send("PrReactorTrigger", GameMessages.reactorTriggerT2(pid, inst), String.format("gen(reactor 0x%08X %s)", inst, r == null ? null : r.reactorId));
        s.mark("REACTOR");
        if (r == null) {
            return;
        }
        JsonNode row = s.data().worldData().reactorTable().row(r.reactorId);
        if (row == null) {
            return;
        }
        List<JsonNode> b7 = Json.list(row.get("b7"));
        boolean dies = b7.stream().anyMatch(x -> x.isTextual() && (x.asText().equals("Death") || x.asText().equals("Dying")));
        long regen = Json.intOr(row.get("b1"), 0);
        if (dies) {
            s.send("PdReactorRemovedNotify", GameMessages.reactorRemoved(inst), String.format("gen(reactor 0x%08X used)", inst));
            if (regen > 0) {
                int gen = s.zoneGen();
                s.after(regen / 1000.0, () -> respawnSimple(r, gen));
            }
        }
        Long filter = null;
        for (JsonNode x : b7) {
            String a = Json.action(x);
            JsonNode v = Json.values(x);
            if ("PiQuestFilter".equals(a) && v.size() > 4) {
                filter = Json.asLong(v.get(4));
            } else if ("PiItemGive".equals(a) && v.size() > 3) {
                long item = Json.asLong(v.get(3));
                if (filter != null && (!s.player().quests().isActive(filter) || s.loot().missionFull(filter, item))) {
                    continue;
                }
                Inventory.AddResult ar = s.player().inventory().add(item, 1);
                if (ar.added() > 0) {
                    s.send("PdItemGet", GameMessages.pdItemGet(item), "gen(reactor give " + item + ")");
                    s.send("PdStatArchive", StatArchive.inventory(pid, ar.entries()), "gen(item " + item + " -> bag)");
                    s.loot().acquired(item);
                }
                MailHandlers.postRest(s, item, 1 - ar.added(), null, null);
            }
        }
    }

    private void respawnSimple(Live r, int gen) {
        if (s.atZone(gen)) {
            s.send("PdReactorAppear", r.spawn != null ? r.spawn.appear(s.ctx().clock().tickMs()) : r.appear, String.format("reactor respawn 0x%08X", r.inst));
        }
    }

    private void interact(Live r, long arg) {
        List<ReactorMachine.State> states = machine(r.reactorId);
        ReactorMachine.State st = r.state < states.size() ? states.get(r.state) : null;
        ReactorMachine.Trigger trig = st == null ? null
                : st.triggers().stream().filter(t -> t.type() == ReactorMachine.TriggerType.INTERACT).findFirst().orElse(null);
        if (trig == null) {
            s.log(String.format("reactor 0x%08X %d state %s has no interact trigger - not answered", r.inst, r.reactorId, st == null ? null : st.name()));
            return;
        }
        ReactorMachine.Transition tr = pick(trig.transitions());
        if (tr == null) {
            return;
        }
        Refusal why = check(tr.actions());
        if (why != null) {
            long mid = why.message();
            String text = why.text();
            s.send("PrReactorTrigger", GameMessages.reactorTriggerFail(r.inst, r.reactorId, mid),
                    String.format("gen(reactor 0x%08X %d refused: msg %d %s)", r.inst, r.reactorId, mid, text));
            if (!text.isEmpty() && mid == 0) {
                s.send("PdZoneEffect", GameMessages.zoneEffect(0, text, ""), "gen(reactor refusal text, localhost)");
            }
            return;
        }
        s.send("PrReactorTrigger", GameMessages.reactorTriggerOk(r.inst, r.reactorId, arg),
                String.format("gen(reactor 0x%08X %d %s: %s -> %s)", r.inst, r.reactorId, st.name(), trig.text() == null ? "" : trig.text(), tr.next()));
        s.mark("REACTOR");
        apply(r, states, tr);
    }

    private ReactorMachine.Transition pick(List<ReactorMachine.Transition> trs) {
        if (trs.isEmpty()) {
            return null;
        }
        if (trs.stream().allMatch(t -> t.probability() == null)) {
            return trs.get(0);
        }
        double x = s.rng().nextDouble() * 1048576;
        for (ReactorMachine.Transition t : trs) {
            x -= t.probability() == null ? 0 : t.probability();
            if (x < 0) {
                return t;
            }
        }
        return null;                                    // remaining probability: nothing happens
    }

    /** item / count of PiItemGive / Take / Check / Drop: [text, 0, 0, item, n, ..] or [text, 1, msg, '*', 0, item, n, ..]. */
    private static long[] itemCount(JsonNode v) {
        if (v.size() > 6 && v.get(3).isTextual()) {
            return new long[] {Json.asLong(v.get(5)), Json.asLong(v.get(6))};
        }
        long n = v.size() > 4 && Json.isInt(v.get(4)) && Json.asLong(v.get(4)) > 0 ? Json.asLong(v.get(4)) : 1;
        return new long[] {Json.asLong(v.get(3)), n};
    }

    /** a refused trigger: the client message id (0 = none) and the reason text. */
    private record Refusal(long message, String text) {
    }

    /** message id and text of a condition action: [text, flag, msg id, ...]. */
    private static Refusal message(JsonNode v) {
        long mid = v.size() > 2 && Json.isInt(v.get(1)) && Json.asLong(v.get(1)) != 0 && Json.isInt(v.get(2)) ? Json.asLong(v.get(2)) : 0;
        return new Refusal(mid, v.size() > 0 && v.get(0).isTextual() ? v.get(0).asText() : "");
    }

    private Refusal check(List<JsonNode> actions) {
        var pc = s.player();
        for (JsonNode a : actions) {
            String n = Json.action(a);
            JsonNode v = Json.values(a);
            if ("PiQuestFilter".equals(n) && v.size() > 5) {
                long q = Json.asLong(v.get(4));
                int mi = (int) Json.asLong(v.get(5));
                if (!pc.quests().isActive(q)) {
                    return new Refusal(message(v).message(), "quest " + q + " not active");
                }
                var ms = s.services().quests().missions(q);
                int cnt = pc.quests().count(q, mi);
                if (mi < ms.size() && cnt >= 0 && ms.get(mi).count() > 0 && cnt >= ms.get(mi).count()) {
                    return new Refusal(message(v).message(), "quest " + q + " mission " + mi + " already complete");
                }
            } else if ("PiGatherResource".equals(n) && v.size() > 3 && Json.isInt(v.get(3))) {
                int prof = (int) Json.asLong(v.get(3));
                if (pc.professions().grade(prof) == 0) {
                    var p = s.data().professions().profession(prof);
                    return new Refusal(0, (p == null ? "전문 기술" : p.name()) + "을(를) 배워야 채집할 수 있습니다");
                }
            } else if ("PiPlanetDailyGift".equals(n)) {
                if (PlanetData.today().equals(pc.planetWellDay())) {
                    return new Refusal(PlanetData.DAILY_REFUSED, "planet spring already used today");
                }
            } else if ("PiItemCheck".equals(n) || "PiItemTake".equals(n)) {
                long[] ic = itemCount(v);
                if (pc.inventory().countOf(ic[0]) < ic[1]) {
                    Refusal m = message(v);
                    return new Refusal(m.message(), m.text().isEmpty() ? "item " + ic[0] + " x" + ic[1] + " needed" : m.text());
                }
            }
        }
        return null;
    }

    private void apply(Live r, List<ReactorMachine.State> states, ReactorMachine.Transition tr) {
        String fail = ItemScripts.check(s, tr.actions(), false);
        if (fail != null) {
            // the transition's own checks (item / region / map) hold it (GUESS: the refusal text's packet is UNKNOWN)
            s.log(String.format("reactor 0x%08X %d: transition held by %s", r.inst, r.reactorId, fail));
            return;
        }
        String next = tr.next();
        int gen = s.zoneGen();
        boolean[] afterGift = {tr.actions().stream().anyMatch(a -> "PiPlanetDailyGift".equals(Json.action(a)))};
        Runnable changeState = () -> {
            if (next != null && !next.equals("Death")) {
                int idx = ReactorMachine.stateIndex(states, next);
                if (idx >= 0 && idx != r.state) {
                    r.state = idx;
                    s.send("PdReactorChangeState", GameMessages.reactorChangeState(r.inst, idx, s.ctx().clock().tickMs()),
                            String.format("gen(reactor 0x%08X -> state %d %s)", r.inst, idx, next));
                    walls(r);
                    area(r, states);
                }
            }
        };
        if (!afterGift[0]) {
            changeState.run();
        }
        for (JsonNode a : tr.actions()) {
            boolean zoneFx = "PiZoneEffect".equals(Json.action(a));
            if (zoneFx && afterGift[0]) {
                flushPending(r);
                changeState.run();
                afterGift[0] = false;
            } else if (zoneFx && !r.pendingInv.isEmpty()) {
                flushPending(r);
            }
            try {
                action(r, a);
            } catch (RuntimeException e) {
                s.log(String.format("reactor 0x%08X action %s failed: %s", r.inst, Json.action(a), e));
            }
        }
        flushPending(r);
        if (afterGift[0]) {
            changeState.run();
        }
        if ("Death".equals(next)) {
            s.send("PcZoRemove", GameMessages.zoRemove(r.inst), String.format("gen(reactor 0x%08X gone)", r.inst));
            s.send("PdReactorRemovedNotify", GameMessages.reactorRemoved(r.inst), String.format("gen(reactor 0x%08X removed)", r.inst));
            r.state = 0;
            r.gone = true;
            walls(r);
            area(r, states);
            long regen = Json.intOr(s.data().worldData().reactorTable().field(r.reactorId, "b1"), 0);
            if (regen > 0) {
                s.after(regen / 1000.0, () -> back(r, gen));
            }
            return;
        }
        ReactorMachine.State cur = r.state < states.size() ? states.get(r.state) : null;
        ReactorMachine.Trigger tt = cur == null ? null
                : cur.triggers().stream().filter(t -> t.type() == ReactorMachine.TriggerType.TIMER).findFirst().orElse(null);
        if (tt != null && tt.ms() != null) {
            int token = ++r.token;
            s.after(tt.ms() / 1000.0, () -> timer(r, gen, token, tt));
        }
    }

    private void flushPending(Live r) {
        if (!r.pendingInv.isEmpty()) {
            s.send("PdStatArchive", StatArchive.inventory(s.playerId(), r.pendingInv), "gen(reactor " + r.pendingWhy + ")");
            r.pendingInv = new ArrayList<>();
            r.pendingWhy = "";
        }
    }

    private void timer(Live r, int gen, int token, ReactorMachine.Trigger tt) {
        if (live.get(r.inst) != r || !s.atZone(gen) || r.token != token) {
            return;
        }
        ReactorMachine.Transition tr = pick(tt.transitions());
        if (tr != null) {
            apply(r, machine(r.reactorId), tr);
        }
    }

    private void back(Live r, int gen) {
        if (live.get(r.inst) != r || !s.atZone(gen)) {
            return;
        }
        r.gone = false;
        walls(r);
        s.send("PdReactorAppear", r.spawn != null ? r.spawn.appear(s.ctx().clock().tickMs()) : r.appear, String.format("world(reactor back 0x%08X)", r.inst));
        autostart(Map.of(r.inst, r), false);
    }

    // ---- autonomous timers --------------------------------------------------------------------------------------------

    /** action names along the timer-only chain from a state. */
    private static Set<String> autoChain(List<ReactorMachine.State> states, int cur) {
        Set<String> names = new TreeSet<>();
        Set<Integer> seen = new TreeSet<>();
        Integer c = cur;
        while (c != null && c >= 0 && !seen.contains(c) && c < states.size()) {
            seen.add(c);
            ReactorMachine.Trigger tt = states.get(c).triggers().stream().filter(t -> t.type() == ReactorMachine.TriggerType.TIMER).findFirst().orElse(null);
            if (tt == null) {
                break;
            }
            tt.transitions().forEach(t -> t.actions().forEach(a -> names.add(Json.action(a))));
            String nxt = tt.transitions().isEmpty() ? null : tt.transitions().get(0).next();
            c = nxt != null && !nxt.equals("Death") ? ReactorMachine.stateIndex(states, nxt) : null;
        }
        return names;
    }

    /**
     * reactors whose current state has a timer trigger run by themselves (geysers: Birth 8 s -> 3.3 s -> active 7 s ...).
     * First timer + the map file's firstTimeoutBonus ms (staggering, LIKELY). Only display-only chains start unless
     * --reactor-auto all (spawners / quest scripts: their server rules are UNKNOWN).
     */
    void autostart(Map<Long, Live> which, boolean firstBonus) {
        String mode = s.options().reactorAuto();
        if (mode.equals("off")) {
            return;
        }
        int gen = s.zoneGen();
        List<String> started = new ArrayList<>();
        Map<Long, Integer> skipped = new TreeMap<>();
        for (Live r : which.values()) {
            if (r.spawn == null || r.gone) {
                continue;
            }
            List<ReactorMachine.State> states = machine(r.reactorId);
            if (states == null || r.state >= states.size()) {
                continue;
            }
            area(r, states);
            ReactorMachine.Trigger tt = states.get(r.state).triggers().stream()
                    .filter(t -> t.type() == ReactorMachine.TriggerType.TIMER).findFirst().orElse(null);
            if (tt == null || tt.ms() == null) {
                continue;
            }
            Set<String> names = autoChain(states, r.state);
            names.removeAll(AUTO_SAFE);
            if (!names.isEmpty() && !mode.equals("all")) {
                skipped.merge(r.reactorId, 1, Integer::sum);
                continue;
            }
            String bonusText = r.spawn.attrs().get("firstTimeoutBonus");
            double bonus = firstBonus && bonusText != null && !bonusText.isEmpty() ? Double.parseDouble(bonusText) / 1000.0 : 0.0;
            int token = ++r.token;
            s.after(tt.ms() / 1000.0 + bonus, () -> timer(r, gen, token, tt));
            started.add(String.format("%d@%.1fs", r.reactorId, tt.ms() / 1000.0 + bonus));
        }
        if (!started.isEmpty() || !skipped.isEmpty()) {
            s.log("REACTOR auto timers: started " + started.size() + " " + started.subList(0, Math.min(12, started.size()))
                    + (skipped.isEmpty() ? "" : "; not started (chain has world / player actions, --reactor-auto all) " + skipped));
        }
    }

    /**
     * runs the current state's timer of a reactor created by the server (no map spawn, so autostart skips it), whatever
     * its chain does (the monster invasion summoners: Birth 300 s -> PiMonsterSpawn). false = no timer state.
     */
    boolean startTimer(long inst) {
        Live r = live.get(inst);
        List<ReactorMachine.State> states = r == null ? null : machine(r.reactorId);
        if (states == null || r.state >= states.size()) {
            return false;
        }
        ReactorMachine.Trigger tt = states.get(r.state).triggers().stream()
                .filter(t -> t.type() == ReactorMachine.TriggerType.TIMER).findFirst().orElse(null);
        if (tt == null || tt.ms() == null) {
            return false;
        }
        int gen = s.zoneGen();
        int token = ++r.token;
        s.after(tt.ms() / 1000.0, () -> timer(r, gen, token, tt));
        return true;
    }

    // ---- reactor areas ------------------------------------------------------------------------------------------------

    /**
     * EventSpace of a reactor state (b7 v80 = space id, v100 = f32 radius): while the reactor is in that state and the
     * player is within the radius (|dz| <= 3), the space's enter script runs (buff + ticks); leaving runs the leave
     * script. Radius / height rule / period: LIKELY (data), no original reference.
     */
    void area(Live r, List<ReactorMachine.State> states) {
        Area old = r.area;
        r.area = null;
        if (old != null && old.inside) {
            areaLeave(old, "reactor state change");
        }
        ReactorMachine.State st = states != null && r.state < states.size() ? states.get(r.state) : null;
        if (r.gone || st == null || st.spaceId() == null || st.spaceId() == 0 || r.spawn == null) {
            return;
        }
        Regions.Space sc = s.regions().space(st.spaceId());
        if (sc == null) {
            s.log(String.format("reactor 0x%08X state %s: EventSpace %d has no row", r.inst, st.name(), st.spaceId()));
            return;
        }
        double rad = st.radiusBits() != null && st.radiusBits() != 0 ? Numbers.f32Bits(st.radiusBits()) : 2.0;
        Area a = new Area(st.spaceId(), rad, sc, "reactor:" + r.inst,
                String.format("%s (reactor %d %s)", sc.name(), r.reactorId, st.name()));
        r.area = a;
        areaLoop(r, a, s.zoneGen());
    }

    private void areaLoop(Live r, Area a, int gen) {
        s.after(AREA_PERIOD_S, () -> {
            if (r.area != a || !s.atZone(gen)) {
                if (a.inside && s.atZone(gen)) {
                    areaLeave(a, "state ended");
                }
                return;
            }
            double[] p = s.player().savedPos();
            double[] w = r.spawn.pos();
            boolean inside = p != null && !s.player().isDead() && Math.pow(p[0] - w[0], 2) + Math.pow(p[1] - w[1], 2) <= a.radius * a.radius
                    && Math.abs(p[2] - w[2]) <= AREA_DZ;
            if (inside && !a.inside) {
                a.inside = true;
                s.log(String.format("reactor 0x%08X area %d %s: player inside (%.2f from centre, radius %.2f)", r.inst, a.space, a.name,
                        Math.hypot(p[0] - w[0], p[1] - w[1]), a.radius));
                s.regions().spaceEnter(a.key, a.scripts, a.name);
            } else if (!inside && a.inside) {
                areaLeave(a, s.player().isDead() ? "player dead" : "player left");
            }
            areaLoop(r, a, gen);
        });
    }

    private void areaLeave(Area a, String why) {
        a.inside = false;
        s.regions().spaceLeave(a.key, a.scripts, a.name, why);
    }

    /** server collision of a reactor's current state model (gates / bars) for monster moves and sight. */
    int walls(Live r) {
        if (r.spawn == null || s.curMap() == null) {
            return 0;
        }
        List<ReactorMachine.State> states = machine(r.reactorId);
        String model = r.gone || states == null || r.state >= states.size() ? null : states.get(r.state).model();
        s.monsters().collision().setEntity(s.curMap(), r.inst, r.spawn.index(), model, r.spawn.pos(), r.spawn.orient(), r.spawn.scale());
        return model == null ? 0 : 1;
    }

    // ---- signals ------------------------------------------------------------------------------------------------------

    /**
     * a signal to every reactor of an id in the zone; radius (world units, PiReactorCall f32 after the signal) limits it
     * to targets near the caller (K 2026-10-08: Rhodon bee trap 'spawn' radius 4.0 went to all 635). 0 / null = all.
     */
    public void signal(long rid, String signal, long srcInst, Double radius) {
        double[] src = null;
        if (radius != null && radius > 0 && live.containsKey(srcInst)) {
            src = pos(live.get(srcInst));
        } else if (radius != null && radius > 0 && srcInst == 0 && s.playerPos() != null) {
            src = s.playerPos();                      // an item script: around the player
        }
        for (Live r : new ArrayList<>(live.values())) {
            if (r.reactorId != rid || r.gone) {
                continue;
            }
            if (src != null) {
                double[] p = pos(r);
                if (Math.hypot(p[0] - src[0], p[1] - src[1]) > radius * 4) {
                    continue;
                }
            }
            List<ReactorMachine.State> states = machine(rid);
            ReactorMachine.State st = states == null || r.state >= states.size() ? null : states.get(r.state);
            ReactorMachine.Trigger t = st == null ? null : st.triggers().stream()
                    .filter(x -> x.type() == ReactorMachine.TriggerType.SIGNAL && signal.equals(x.signal())).findFirst().orElse(null);
            if (t != null) {
                ReactorMachine.Transition tr = pick(t.transitions());
                if (tr != null) {
                    s.log(String.format("reactor 0x%08X signal '%s' -> 0x%08X", srcInst, signal, r.inst));
                    apply(r, states, tr);
                }
            }
        }
    }

    /** a zone-wide signal (dungeon 'clear'): every reactor id of the map, except the ones another reactor calls. */
    void zoneSignal(String signal, Set<Long> excluded) {
        TreeSet<Long> ids = new TreeSet<>();
        live.values().forEach(r -> ids.add(r.reactorId));
        ids.removeAll(excluded);
        ids.forEach(rid -> signal(rid, signal, 0, null));
    }

    // ---- actions --------------------------------------------------------------------------------------------------------

    /** one action of a transition (reactors, breakables and NPC dialog states share this). */
    void action(Live r, JsonNode a) {
        var pc = s.player();
        long pid = s.playerId();
        String n = Json.action(a);
        JsonNode v = Json.values(a);
        if (n == null || CONDITIONS.contains(n)) {
            return;
        }
        Inventory inv = pc.inventory();
        switch (n) {
            case "PiItemTake" -> {
                long[] ic = itemCount(v);
                List<byte[]> ents = inv.removeItem(ic[0], (int) ic[1]);
                if (!ents.isEmpty() && r != null) {    // T1 cow: the take and the following give travel in ONE inventory archive
                    r.pendingInv.addAll(ents);
                    r.pendingWhy = "takes " + ic[0] + " x" + ic[1];
                } else if (!ents.isEmpty()) {
                    s.send("PdStatArchive", StatArchive.inventory(pid, ents), "gen(takes " + ic[0] + " x" + ic[1] + ")");
                }
            }
            case "PiPlanetDailyGift" -> s.planets().dailyGift(r, v);
            case "PiGatherResource" -> gather(v);
            case "PiItemGive" -> {
                long[] ic = itemCount(v);
                Inventory.AddResult ar = inv.add(ic[0], (int) ic[1]);
                if (ar.added() > 0) {
                    List<byte[]> pend = new ArrayList<>();
                    String why = "";
                    if (r != null) {
                        pend = r.pendingInv;
                        why = r.pendingWhy;
                        r.pendingInv = new ArrayList<>();
                        r.pendingWhy = "";
                    }
                    pend.addAll(ar.entries());
                    s.send("PdStatArchive", StatArchive.inventory(pid, pend), "gen(reactor " + (why.isEmpty() ? "" : why + ", ") + "gives " + ic[0] + " x" + ar.added() + ")");
                    s.loot().acquired(ic[0]);
                }
                MailHandlers.postRest(s, ic[0], (int) ic[1] - ar.added(), null, null);
            }
            case "PiGiveDungeonReward" -> s.dungeons().giveReward();
            case "PiRandomItemGive" -> {
                for (long[] g : RandomItems.gives(v, s.rng())) {
                    Inventory.AddResult ar = inv.add(g[0], (int) g[1]);
                    if (ar.added() > 0) {
                        s.send("PdStatArchive", StatArchive.inventory(pid, ar.entries()), "gen(reactor random give " + g[0] + " x" + ar.added() + ")");
                        s.loot().acquired(g[0]);
                    }
                    MailHandlers.postRest(s, g[0], (int) g[1] - ar.added(), null, null);
                }
            }
            case "PiItemDrop" -> {
                long[] ic = itemCount(v);
                double[] p = r != null ? pos(r) : (s.playerPos() == null ? new double[2] : s.playerPos());
                for (int i = 0; i < ic[1]; i++) {
                    s.loot().drop(ic[0], 0, (int) p[0] + 2 * i, (int) p[1], 0);
                }
            }
            case "PiQuestAchieve" -> {
                if (v.size() > 5) {
                    long q = Json.asLong(v.get(4));
                    int mi = (int) Json.asLong(v.get(5));
                    int cnt = pc.quests().count(q, mi);
                    var ms = s.services().quests().missions(q);
                    if (cnt >= 0) {
                        int need = mi < ms.size() ? ms.get(mi).count() : 0;
                        if (need == 0 || cnt < need) {
                            pc.quests().setCount(q, mi, cnt + 1);
                            s.send("PdQuestUpdateMission", GameMessages.questUpdateMission(q, mi, cnt, cnt + 1),
                                    "gen(reactor quest " + q + " mission " + mi + " -> " + (cnt + 1) + ")");
                        }
                    }
                }
            }
            case "PiZoneEffect" -> {
                String text = v.size() > 3 && v.get(3).isTextual() ? v.get(3).asText() : "";
                String fx = v.size() > 4 && v.get(4).isTextual() ? v.get(4).asText() : "";
                if (!text.isEmpty() || !fx.isEmpty()) {
                    s.send("PdZoneEffect", GameMessages.zoneEffect(text.isEmpty() ? pid : 0, text, fx), "gen(reactor zone effect " + (fx.isEmpty() ? text : fx) + ")");
                }
            }
            case "PiMonsterSpawn" -> summon(r, v);
            case "PiMonsterAwake" -> {
                double[] p = r != null ? pos(r) : new double[2];
                double rad = v.size() > 4 ? Numbers.f32Bits(Json.asLong(v.get(4))) * 4 : 40.0;
                s.monsters().awake(Json.asLong(v.get(3)), p[0], p[1], rad);
            }
            case "PiReactorCall" -> {
                int b = argBase(v);           // [reactor][signal][?][f32 radius] after the refusal codes
                if (v.size() > b + 1) {
                    Double rad = v.size() > b + 3 && Json.isInt(v.get(b + 3)) ? Numbers.f32Bits(Json.asLong(v.get(b + 3))) : null;
                    signal(Json.asLong(v.get(b)), v.get(b + 1).asText(), r == null ? 0 : r.inst, rad);
                }
            }
            case "PiWarpZone", "PiWarpPos" -> warp(n, v);
            case "PiReactorSpawn" -> spawnReactor(r, v);
            case "PiNotice" -> MonsterScripts.notice(s, v, argBase(v), "reactor " + (r == null ? "-" : r.reactorId));
            case "PiBuffAttach" -> {
                if (v.size() > argBase(v) + 1) {
                    long buff = Json.asLong(v.get(argBase(v) + 1));
                    var bt = s.data().buffs().tick(buff);
                    if (bt != null && bt.perTick() > 0) {
                        s.vitals().startTicks(bt.stat(), bt.perTick(), bt.durationMs() / bt.tickMs(), bt.tickMs() / 1000.0, "buff " + buff, null);
                    }
                    s.log(String.format("reactor 0x%08X buff %d: %s", r == null ? 0 : r.inst, buff, bt != null ? "HP/MP ticks" : "buff icon / stats NOT generated"));
                }
            }
            default -> {
                if (WorldScripts.apply(s, this, r, n, v)) {
                    return;
                }
                String t = String.valueOf(v);
                s.log(String.format("reactor 0x%08X action %s not generated (UNKNOWN packets) %s", r == null ? 0 : r.inst, n, t.substring(0, Math.min(80, t.length()))));
            }
        }
    }

    /**
     * first argument of a Pi action: [text][n][(code, text) x n][m][code x m] then the arguments (ItemTable b32: PiBuffAttach
     * ["", 0, 1, 118, 1, 1117313, 1] = n 0, m 1; PiReactorCall ["", 2, 418, "*", 419, "*", 0, 5060230, ..] = n 2, m 0).
     */
    static int argBase(JsonNode v) {
        int n = v.size() > 1 && Json.isInt(v.get(1)) ? (int) Json.asLong(v.get(1)) : 0;
        int p = 2 + 2 * n;
        int m = v.size() > p && Json.isInt(v.get(p)) ? (int) Json.asLong(v.get(p)) : 0;
        return p + 1 + m;
    }

    /**
     * PiReactorSpawn [reactor][life ms, -1 = while the zone lasts][place][region][i64 offset = 2 x f32][fx][?][f32 radius][?]
     * -> PdReactorSpawn (T1: quest item 231005600 -> 5010007 at its region 6010010 for 40 s). Place 0 = the region's
     * circle nearest the player, 1 = the caller, 2 = the player + offset (world units, LIKELY). A refusal code (393 'already one near') = no
     * second one of the id within the radius. z = the region's / the nearest map reactor's (GUESS: no terrain height).
     */
    void spawnReactor(Live caller, JsonNode v) {
        int b = argBase(v);
        if (v.size() <= b + 4) {
            return;
        }
        long rid = Json.asLong(v.get(b));
        long life = Json.asLong(v.get(b + 1));
        int place = (int) Json.asLong(v.get(b + 2));
        long region = Json.asLong(v.get(b + 3));
        long off = Json.isInt(v.get(b + 4)) ? Json.asLong(v.get(b + 4)) : 0;
        double radius = v.size() > b + 7 && Json.isInt(v.get(b + 7)) ? Numbers.f32Bits(Json.asLong(v.get(b + 7))) : 5.0;
        double[] at = place(caller, place, region, off);
        if (at == null) {
            s.log("PiReactorSpawn " + rid + ": no position (region " + region + " not in the map)");
            return;
        }
        double[] p = {at[0], at[1]};
        double z = at[2];
        int codes = v.size() > 1 && Json.isInt(v.get(1)) ? (int) Json.asLong(v.get(1)) : 0;
        double best = Double.MAX_VALUE;
        for (Live r : live.values()) {
            double[] q = pos(r);
            double d = Math.hypot(q[0] - p[0], q[1] - p[1]);
            if (codes > 0 && r.reactorId == rid && !r.gone && d <= radius * 4) {
                s.log("PiReactorSpawn " + rid + ": one already within " + radius + " - refused (code " + v.get(2) + ")");
                return;
            }
            if (z == 0 && r.spawn != null && d < best) {
                best = d;
                z = r.spawn.pos()[2];
            }
        }
        spawnReactorAt(rid, p, z, life);
    }

    /** a reactor created now (PdReactorSpawn), removed after life ms (> 0). */
    long spawnReactorAt(long rid, double[] p, double z, long life) {
        long inst = SPAWNED.incrementAndGet();
        byte[] app = WorldMessages.reactorSpawn(inst, rid, new double[] {p[0] / 4, p[1] / 4, z}, s.ctx().clock().tickMs());
        put(inst, rid, app);
        s.send("PdReactorSpawn", app, String.format("gen(reactor %d spawned 0x%08X at %.0f,%.0f for %d ms, T3 body)", rid, inst, p[0], p[1], life));
        if (life > 0) {
            int gen = s.zoneGen();
            s.after(life / 1000.0, () -> {
                Live r = live.get(inst);
                if (s.atZone(gen) && r != null) {
                    live.remove(inst);
                    s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(spawned reactor 0x%08X expired)", inst));
                }
            });
        }
        return inst;
    }

    /** a reactor taken away by a script (PiReactorRemove / PiChangeTo*): PcZoRemove + PdReactorRemovedNotify, no regen. */
    void removeReactor(Live r, String why) {
        if (r.gone) {
            return;
        }
        r.gone = true;
        s.send("PcZoRemove", GameMessages.zoRemove(r.inst), String.format("gen(reactor 0x%08X %s)", r.inst, why));
        s.send("PdReactorRemovedNotify", GameMessages.reactorRemoved(r.inst), String.format("gen(reactor 0x%08X removed)", r.inst));
        walls(r);
    }

    /**
     * a placement of the spawn scripts in packet units + world z: 0 = the region circle nearest the player, 1 = the
     * caller, 2 = the player + offset (i64 = two f32 world units); null when nothing fits.
     */
    double[] place(Live caller, int place, long region, long off) {
        double[] p = null;
        double z = 0;
        if (place == 0 && region != 0 && s.curMap() != null) {
            // a region is many circles (6010010: 12); the one nearest the player (T1: (359, 404) of Evergreen T2)
            MapState ms = s.services().world().map(s.curMap());
            double[] pp = s.playerPos();
            double near = Double.MAX_VALUE;
            for (var rg : ms == null ? List.<dev.everplanet.server.world.MapFile.Region>of() : ms.regions()) {
                if (rg.region() != region) {
                    continue;
                }
                double d = pp == null ? 0 : Math.hypot(rg.pos()[0] * 4 - pp[0], rg.pos()[1] * 4 - pp[1]);
                if (d < near) {
                    near = d;
                    p = new double[] {rg.pos()[0] * 4, rg.pos()[1] * 4};
                    z = rg.pos()[2];
                }
            }
        }
        if (p == null && place == 1 && caller != null) {
            p = pos(caller);
        }
        if (p == null && s.playerPos() != null) {
            double[] pp = s.playerPos();
            p = new double[] {pp[0] + 4 * Numbers.f32Bits(off & 0xffffffffL), pp[1] + 4 * Numbers.f32Bits(off >>> 32)};
        }
        return p == null ? null : new double[] {p[0], p[1], z};
    }

    /**
     * PiMonsterSpawn [.., monster, 2, level, count, ttl ms, 1, 1, 0, offset, 2, 0, 0, say, effect, ..]: PcMonsterAppear
     * (0x50xxxxxx) + PdZoSay + PdZoneEffect (T1 brazier); summoned monsters chase at once and go after ttl ms (-1 =
     * while the zone lasts; MonsterTable summons 30000 / 60000 - LIKELY by the position).
     */
    private void summon(Live r, JsonNode v) {
        long mid = Json.asLong(v.get(3));
        // [level kind][level]: kind 2 = that level (1,145 rows: 3020008 L22, 3030221 L60); kind 0 / 1 always carry 1
        // there (104 rows) - the calling monster's level, else the summon's own b27 (GUESS)
        int level = (int) Json.asLong(v.get(5));
        if (Json.asLong(v.get(4)) != 2) {
            LiveMonster caller = r == null ? null : s.zoneMonsters().get(r.inst);
            JsonNode row = s.data().combat().monsterRow(mid);
            level = caller != null ? caller.level : (int) Math.max(1, row == null ? level : Json.intOr(row.get("b27"), level));
        }
        int cnt = (int) Math.max(1, Json.intOr(v.get(6), 1));
        long ttl = Json.intOr(v.get(7), -1);
        String say = v.size() > 15 && v.get(15).isTextual() ? v.get(15).asText() : "";
        String fx = v.size() > 16 && v.get(16).isTextual() ? v.get(16).asText() : "";
        double[] p = r != null ? pos(r) : (s.playerPos() == null ? new double[2] : s.playerPos());
        var cat = s.data().monsters();
        for (int k = 0; k < cnt; k++) {
            long mi = s.ctx().newSummonInstance();
            Integer hpMax = s.data().combat().monsterMaxHp(mid, level, 0);
            int hp = hpMax == null ? 10 : hpMax;
            int px = (int) (p[0] + 6 * (k - (cnt - 1) / 2.0));
            int py = (int) (p[1] + 6);
            byte[] app = WorldMessages.monsterAppear(mi, mid, level, hp, px, py, 0);
            LiveMonster mon = new LiveMonster(mi, mid, level, null, hp, null, new double[] {px, py}, new double[] {px, py}, "stand",
                    cat.walk(mid), cat.run(mid), true, true);
            s.zoneMonsters().put(mi, mon);
            s.send("PcMonsterAppear", app, String.format("gen(summon %d L%d 0x%08X by reactor 0x%08X)", mid, level, mi, r == null ? 0 : r.inst));
            if (!say.isEmpty()) {
                s.send("PdZoSay", GameMessages.zoSay(mi, s.data().stringBag().resolve(say)), "gen(summon says)");
            }
            if (!fx.isEmpty()) {
                s.send("PdZoneEffect", GameMessages.zoneEffect(mi, "", fx), "gen(summon effect " + fx + ")");
            }
            if (s.options().monsterMove()) {
                s.monsters().alert(mon);
            }
            if (ttl > 0) {
                int gen = s.zoneGen();
                s.after(ttl / 1000.0, () -> {
                    if (s.atZone(gen) && mon.hp > 0 && s.zoneMonsters().get(mi) == mon) {
                        s.monsterScripts().remove(mon, ttl + " ms life over");
                    }
                });
            }
        }
    }

    /**
     * PiGatherResource [text, 0, 0, profession, n, chance, (k, (item, count, weight) x k) x ..]: gathering ore / herbs.
     * GUESSES (never captured): the first list always gives one item picked by weight, every further list gives one more
     * with v[5] / 2^20; the profession gains its ProfessionDb xp per gather and the practice is shown with
     * PdPracticeProfession [profession][level][xp][xp to next] (T3 form of the farming harvest).
     */
    private void gather(JsonNode v) {
        if (v.size() < 7 || !Json.isInt(v.get(3))) {
            return;
        }
        int prof = (int) Json.asLong(v.get(3));
        double bonus = Json.isInt(v.get(5)) ? Json.asLong(v.get(5)) / 1048576.0 : 0;
        Inventory inv = s.player().inventory();
        List<byte[]> ents = new ArrayList<>();
        List<String> got = new ArrayList<>();
        int p = 6;
        boolean first = true;
        while (p < v.size() && Json.isInt(v.get(p))) {
            int k = (int) Json.asLong(v.get(p++));
            List<long[]> items = new ArrayList<>();
            for (int i = 0; i < k && p + 2 < v.size(); i++, p += 3) {
                items.add(new long[] {Json.asLong(v.get(p)), Json.asLong(v.get(p + 1)), Json.asLong(v.get(p + 2))});
            }
            boolean roll = first || s.rng().nextDouble() < bonus;
            first = false;
            long total = items.stream().mapToLong(x -> x[2]).sum();
            if (!roll || total <= 0) {
                continue;
            }
            double x = s.rng().nextDouble() * total;
            for (long[] it : items) {
                x -= it[2];
                if (x < 0) {
                    var ar = inv.add(it[0], (int) Math.max(1, it[1]));
                    ents.addAll(ar.entries());
                    if (ar.added() > 0) {
                        got.add(it[0] + " x" + ar.added());
                        s.loot().acquired(it[0]);
                    }
                    MailHandlers.postRest(s, it[0], (int) Math.max(1, it[1]) - ar.added(), null, null);
                    break;
                }
            }
        }
        if (!ents.isEmpty()) {
            s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), "gen(gathered " + got + ", GUESS rule)");
        }
        practice(prof);
        s.save("gathering");
    }

    /** one practice of a profession: its ProfessionDb xp, level ups by the XpTable, PdPracticeProfession (T3 harvest form). */
    void practice(int prof) {
        var pd = s.data().professions();
        var info = pd.profession(prof);
        int[] lx = s.player().professions().practice(prof);
        int level = lx[0];
        int xp = lx[1] + (info == null || info.xp() <= 0 ? 100 : info.xp());
        while (pd.xpToNext(level) > 0 && xp >= pd.xpToNext(level)) {
            xp -= pd.xpToNext(level);
            level++;
        }
        s.player().professions().setPractice(prof, level, xp);
        s.send("PdPracticeProfession", PacketWriter.message("PdPracticeProfession").u32(prof).u32(level).u32(xp).u32(pd.xpToNext(level)).toBytes(),
                "gen(profession " + prof + " practice L" + level + " xp " + xp + "/" + pd.xpToNext(level) + ", T3 form)");
    }

    /**
     * PiWarpZone [.., map, '#dummy'] / PiWarpPos [.., '#dummy'] -> PdChaMoveZone to the map file dummy. PiWarpPos with a
     * model [.., '#dummy', 0, model, path, direction, f32 speed] is a ride inside the map (Rhodon monorail, boats,
     * flumes): PdChaMoveScene, the client follows the path and reports its progress, at 1.0 PdChaMoveSceneEnd at the
     * dummy (T3 monorail: the end = the map file dummy EasternMonoSouth exactly). PiWarpZone rides with models (the
     * unicorn quests) stay teleports: their scene + zone change order was never captured.
     */
    private void warp(String n, JsonNode v) {
        Long dest;
        String dummy;
        if (n.equals("PiWarpZone")) {
            dest = Json.asLong(v.get(3));
            dummy = v.size() > 4 ? v.get(4).asText() : "#start";
        } else {
            dest = s.curMap();
            dummy = v.get(3).asText();
        }
        MapState ms = dest == null ? null : s.services().world().map(dest);
        double[] pos = ms == null ? null : ms.dummyPos(dummy);
        String model = n.equals("PiWarpPos") && v.size() > 8 && v.get(5).isTextual() ? v.get(5).asText() : "";
        if (!model.isEmpty() && pos != null) {
            String path = v.get(6).asText();
            int dir = (int) Json.asLong(v.get(7));
            float speed = Float.intBitsToFloat((int) Json.asLong(v.get(8)));
            s.setSceneRide(new GameSession.SceneRide(path, pos));
            s.send("PdChaMoveScene", GameMessages.sceneRide(s.playerId(), model, path, dir, speed), "gen(scene ride " + path + " dir " + dir + " -> " + dummy + ", T3 form)");
            AchievementHandlers.count(s, AchievementHandlers.SCENE_MOVE, 0, 1, false);
            return;
        }
        if (pos == null || !s.services().navigation().enterable(dest)) {
            s.log("reactor warp " + n + " " + dest + " " + dummy + ": no target / not enterable - not done");
            return;
        }
        Integer minLevel = ms == null || ms.key() == null ? null : eieldMinLevel(ms.key());
        if (minLevel != null && s.player().level() < minLevel) {
            // event fields eN (EieldDataTable minLevel 10, e16 1 - T3 data audit M3): the message of LeieldEnterNotAllowedLevel (348)
            String t = s.data().stringBag().text("eieldEnterNotAllowedLevel");
            s.send("PdUiMessage", GameMessages.uiMessage(10, t != null ? t : "현재 레벨로는 입장할 수 없습니다.", ""),
                    "gen(event field " + ms.key() + " refused: level " + s.player().level() + " < " + minLevel + ")");
            return;
        }
        var mv = s.services().navigation().buildMoveZone(dest, null, false, pos, s.playerId(), 0);
        if (mv.moveZone() != null) {
            s.sendMoveZone(mv.moveZone(), true, "gen(reactor warp -> map " + dest + " " + dummy + ")");
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<Integer, Integer> EIELD_LEVELS = new java.util.concurrent.ConcurrentHashMap<>();

    /** EieldDataTable minLevel of an event field map key 'eN:..', or null. */
    private Integer eieldMinLevel(String key) {
        if (!key.startsWith("e")) {
            return null;
        }
        int c = key.indexOf(':');
        String num = key.substring(1, c > 0 ? c : key.length());
        if (num.isEmpty() || !num.chars().allMatch(Character::isDigit)) {
            return null;
        }
        if (EIELD_LEVELS.isEmpty() && s.data().root().exists(dev.everplanet.server.data.DataRoot.GAMEDB_K + "EieldDataTable.bml.xml")) {
            for (org.w3c.dom.Element e : s.data().root().kGameDb("EieldDataTable").all("EieldData")) {
                EIELD_LEVELS.put(Integer.parseInt(e.getAttribute("id")), Integer.parseInt(e.getAttribute("minLevel")));
            }
        }
        return EIELD_LEVELS.get(Integer.parseInt(num));
    }

    // ---- breakables -----------------------------------------------------------------------------------------------------

    /**
     * a Dd hit on a breakable. b2 'breakable' = one hit; 'hardBreakable' with b3 (damage-measuring sandbags) never breaks
     * and shows the damage; other hardBreakables (rock gates) do not break by attacks (opening rule UNKNOWN).
     */
    void breakableHit(long inst, byte[] archive) {
        GameSession.Breakable b = s.breakables().get(inst);
        if (b == null || !b.alive) {
            return;
        }
        JsonNode row = s.data().worldData().breakableRow(b.spawn.breakableId());
        if (row != null && "hardBreakable".equals(row.path("b2").asText())) {
            if (Json.truthy(row.get("b3"))) {
                s.send("PdStatArchive", StatArchive.ddHit(archive, (int) SANDBAG_HP), String.format("gen(sandbag 0x%08X %d, never breaks)", inst, b.spawn.breakableId()));
            } else {
                s.log(String.format("hardBreakable 0x%08X %d: not broken by attacks", inst, b.spawn.breakableId()));
            }
            return;
        }
        // GUESS (WORK.md 4.27): the K client plays the hit effect / sound on the server's hit record (T3 answers every
        // breakable hit with one, 172 / 172 on the sandbags); T1 sent none for barrels. HP 0 = broken.
        s.send("PdStatArchive", StatArchive.ddHit(archive, 0), String.format("gen(breakable 0x%08X %d hit -> 0, then broken)", inst, b.spawn.breakableId()));
        breakBarrel(inst);
    }

    /** one hit breaks a barrel: PcZoRemove ~0.2 s later + the BreakableTable b9 result; back after its regenTime. */
    void breakBarrel(long inst) {
        GameSession.Breakable b = s.breakables().get(inst);
        if (b == null || !b.alive) {
            return;
        }
        b.alive = false;
        int gen = s.zoneGen();
        s.after(0.2, () -> breakDone(inst, b, gen));
    }

    private List<List<JsonNode>> outcomes(long id, List<Long> pbs) {
        JsonNode v = s.data().worldData().breakableRow(id) == null ? null : s.data().worldData().breakableRow(id).get("b9");
        List<List<JsonNode>> out = new ArrayList<>();
        try {
            int p = 1;
            long n = Json.asLong(v.get(0));
            for (int i = 0; i < n; i++) {
                long f = Json.asLong(v.get(p));
                long pb = Json.asLong(v.get(p + 1));
                p += 2;
                List<JsonNode> acts = new ArrayList<>();
                if ((f & 1) != 0) {
                    int k = (int) Json.asLong(v.get(p + 1));
                    p += 2;
                    for (int j = 0; j < k; j++) {
                        acts.add(v.get(p + j));
                    }
                    p += k;
                }
                pbs.add(pb);
                out.add(acts);
            }
        } catch (RuntimeException e) {
            // a row the layout does not cover: the outcomes read so far are used (reference behaviour)
        }
        return out;
    }

    private void breakDone(long inst, GameSession.Breakable b, int gen) {
        if (!s.atZone(gen)) {
            return;
        }
        Spawns.Breakable st = b.spawn;
        s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(breakable 0x%08X %d broken)", inst, st.breakableId()));
        List<Long> pbs = new ArrayList<>();
        List<List<JsonNode>> outs = outcomes(st.breakableId(), pbs);
        double x = s.rng().nextDouble() * 1048576;
        List<JsonNode> acts = List.of();
        for (int i = 0; i < outs.size(); i++) {
            x -= pbs.get(i);
            if (x < 0) {
                acts = outs.get(i);
                break;
            }
        }
        Live fake = new Live(inst, st.breakableId(), null, null);
        fake.fixedPos = new double[] {st.pos()[0] * 4, st.pos()[1] * 4};
        for (JsonNode a : acts) {
            if ("PiZoMoneyDrop".equals(Json.action(a))) {
                long money = (long) (s.data().progression().moneyAmount(1) * 0.5);
                s.loot().drop(0, money, (int) (st.pos()[0] * 4), (int) (st.pos()[1] * 4), 0);
            } else {
                try {
                    action(fake, a);
                } catch (RuntimeException e) {
                    s.log("breakable action " + Json.action(a) + " failed: " + e);
                }
            }
        }
        flushPending(fake);
        s.log(String.format("breakable 0x%08X %d: %s", inst, st.breakableId(), acts.isEmpty() ? "nothing" : acts.stream().map(Json::action).toList()));
        // no regenTime: back after 30 s on field maps (T3 #281: 56 field breakables incl. quests 3195 / 3026), never in dungeons
        Long regen = st.regenMs() != null ? st.regenMs()
                : (s.curMap() != null && !dev.everplanet.server.world.MapIds.isDungeon(s.curMap()) ? FIELD_BREAKABLE_REGEN_MS : null);
        if (regen != null) {
            s.after(regen / 1000.0, () -> {
                GameSession.Breakable cur = s.breakables().get(inst);
                if (cur == b && s.atZone(gen)) {
                    b.alive = true;
                    s.send("PdBreakableAppear", st.appear(), String.format("world(breakable 0x%08X back)", inst));
                }
            });
        }
    }
}
