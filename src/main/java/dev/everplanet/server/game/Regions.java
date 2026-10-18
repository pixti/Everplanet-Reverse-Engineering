package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.character.ActiveBuff;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.BuffData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Event regions and reactor areas -> EventSpace scripts (Python reference ep_server: _regions_update, _space_actions,
 * _region_buff_on, _region_ticks; analysis/world/features/region-debuff.md).
 *
 * <pre>
 * the client tests the map file MoRegion circles itself and reports the set it is inside (PuChaEsNotify, T1 72/72)
 * RegionTable b4 = EventSpaceTable id; EventSpaceTable b3 = enter script, b4 = leave script ([1, n, actions])  CONFIRMED
 * PiBuffAttach [.., 2, buff] / PiBuffDetach on the character; scripts with conditions (Pi*Check / Pi*Filter) are not run
 * damage tick = 41 B no-source record (T1 bytes), first tick 0.1 s after the buff (T1 26..100 ms), then BuffTable b13
 * </pre>
 * Reactor areas (a reactor state with an EventSpace) use the same scripts, keyed by the reactor instance.
 */
public final class Regions {

    private static final double FIRST_TICK_S = 0.1;

    /** an event space script: id, name, enter and leave actions. */
    public record Space(long id, String name, List<JsonNode> enter, List<JsonNode> leave) {
    }

    private final GameSession s;
    private Set<Object> inside = new HashSet<>();
    /** an event space a reactor area runs, with its display name. */
    private record SpaceKey(Space space, String name) {
    }

    private final Map<Object, SpaceKey> spaceKeys = new HashMap<>();

    Regions(GameSession s) {
        this.s = s;
    }

    /** EventSpaceTable row -> its scripts, or null. */
    public Space space(long spaceId) {
        JsonNode row = spaceId == 0 ? null : s.data().worldData().eventSpaceRow(spaceId);
        if (row == null) {
            return null;
        }
        return new Space(spaceId, row.has("b0") ? row.get("b0").asText() : null, actions(row.get("b3")), actions(row.get("b4")));
    }

    private static List<JsonNode> actions(JsonNode script) {
        List<JsonNode> out = new ArrayList<>();
        List<JsonNode> v = Json.list(script);
        for (int i = 2; i < v.size(); i++) {
            if (v.get(i).isObject()) {
                out.add(v.get(i));
            }
        }
        return out;
    }

    /** the EventSpace of a region (RegionTable b4), or null. */
    public Space regionSpace(long regionId) {
        JsonNode row = s.data().worldData().regionRow(regionId);
        long sp = row == null ? 0 : Json.intOr(row.get("b4"), 0);
        return sp == 0 ? null : space(sp);
    }

    public String regionName(long regionId) {
        JsonNode row = s.data().worldData().regionRow(regionId);
        return row != null && row.has("b1") ? row.get("b1").asText() : null;
    }

    /** the MoRegion ids the client last reported it is inside, sorted. */
    public List<Long> insideRegions() {
        return sorted(inside, Set.of());
    }

    /** PuChaEsNotify carries the full set the client is inside -> diff with the last set. */
    public void update(List<Long> ids) {
        Set<Object> old = inside;
        Set<Object> now = new HashSet<>(ids);
        old.stream().filter(k -> !(k instanceof Long)).forEach(now::add);      // reactor areas: server-decided, kept
        inside = now;
        for (Long rid : sorted(old, now)) {
            script(rid, false, null);
        }
        for (Long rid : sorted(now, old)) {
            script(rid, true, null);
        }
    }

    private static List<Long> sorted(Set<Object> a, Set<Object> minus) {
        TreeSet<Long> out = new TreeSet<>();
        for (Object k : a) {
            if (k instanceof Long l && !minus.contains(k)) {
                out.add(l);
            }
        }
        return new ArrayList<>(out);
    }

    /** a map change / revive: every region counts as left (the client reports again inside the new map). */
    public void clear(String why) {
        Set<Object> old = inside;
        inside = new HashSet<>();
        for (Long rid : sorted(old, Set.of())) {
            script(rid, false, why);
        }
        for (Object key : old) {
            if (!(key instanceof Long)) {
                SpaceKey sk = spaceKeys.get(key);
                if (sk != null) {
                    actions(key, sk.space(), false, sk.name(), why);
                }
            }
        }
    }

    /** a reactor area was entered (key = the reactor instance). */
    public void spaceEnter(Object key, Space sc, String name) {
        inside.add(key);
        spaceKeys.put(key, new SpaceKey(sc, name));
        actions(key, sc, true, name, null);
    }

    public void spaceLeave(Object key, Space sc, String name, String why) {
        inside.remove(key);
        actions(key, sc, false, name, why);
    }

    private void script(long rid, boolean enter, String why) {
        Space sc = regionSpace(rid);
        if (sc == null) {
            s.log("region " + rid + " " + (enter ? "enter" : "leave") + ": no EventSpace (RegionTable b4) - nothing to run");
            return;
        }
        actions(rid, sc, enter, regionName(rid), why);
    }

    private Set<Long> regionBuffs(Object key) {
        Space sc = key instanceof Long rid ? regionSpace(rid) : (spaceKeys.containsKey(key) ? spaceKeys.get(key).space() : null);
        Set<Long> out = new HashSet<>();
        if (sc != null) {
            for (JsonNode a : sc.enter()) {
                JsonNode v = Json.values(a);
                if ("PiBuffAttach".equals(Json.action(a)) && v.size() > 4) {
                    out.add(Json.asLong(v.get(4)));
                }
            }
        }
        return out;
    }

    private void actions(Object key, Space sc, boolean enter, String name, String why) {
        List<JsonNode> acts = enter ? sc.enter() : sc.leave();
        List<String> cond = acts.stream().map(Json::action).filter(n -> n.endsWith("Check") || n.endsWith("Filter")).toList();
        String which = enter ? "enter" : "leave";
        if (!cond.isEmpty()) {
            s.log("region " + key + " " + which + ": EventSpace " + sc.id() + " script has conditions " + cond + " - NOT run (rules UNKNOWN)");
            return;
        }
        for (JsonNode a : acts) {
            String n = Json.action(a);
            JsonNode v = Json.values(a);
            if ("PiBuffAttach".equals(n) && v.size() > 4 && Json.intOr(v.get(3), -1) == 2) {
                buffOn(key, Json.asLong(v.get(4)), name);
            } else if ("PiBuffDetach".equals(n) && v.size() > 4 && Json.intOr(v.get(3), -1) == 2) {
                long buff = Json.asLong(v.get(4));
                List<Object> still = inside.stream().filter(r -> regionBuffs(r).contains(buff)).toList();
                if (!still.isEmpty()) {
                    s.log("region " + key + " " + which + ": buff " + buff + " kept (still inside region " + still + ")");
                    continue;
                }
                s.buffs().off(buff, "region " + key + " " + (why != null ? why : which) + " (" + name + ")");
            } else {
                String t = String.valueOf(v);
                s.log("region " + key + " " + which + ": EventSpace " + sc.id() + " action " + n + " " + t.substring(0, Math.min(60, t.length())) + " not generated");
            }
        }
    }

    private void buffOn(Object key, long buff, String name) {
        BuffData bd = s.data().buffs();
        long group = bd.group(buff);
        ActiveBuff cur = s.buffs().ofGroup(group);
        if (cur != null && cur.buff == buff && cur.region != null && inside.contains(cur.region) && !cur.region.equals(key)) {
            s.log("region " + key + ": buff " + buff + " already on from region " + cur.region + " - not attached again");
            return;
        }
        long serial = s.buffs().on(buff, "region " + key + " enter (" + name + ")", false);
        ActiveBuff b = s.buffs().ofGroup(group);
        if (b != null && b.serial == serial) {
            b.region = key;
        }
        BuffData.Tick bt = bd.tick(buff);
        if (bt == null) {
            s.log("region " + key + " buff " + buff + ": no flat HP/MP tick (BuffTable b21) - icon only");
            return;
        }
        s.mark("REGION_BUFF");
        s.log(String.format("region %s buff %d: %s %+d every %.1f s while inside", key, buff, bt.stat().toUpperCase(), bt.perTick(), bt.tickMs() / 1000.0));
        ticks(key, buff, serial, bt, FIRST_TICK_S);
    }

    private void ticks(Object key, long buff, long serial, BuffData.Tick bt, double delay) {
        s.after(delay, () -> {
            if (s.closed() || !s.buffs().alive(serial)) {
                return;
            }
            if (!s.player().isDead()) {
                int amt = bt.perTick();
                String why = "region " + key + " buff " + buff + " tick";
                if (bt.stat().equals("hp") && amt < 0) {
                    long pid = s.playerId();
                    s.vitals().damage(-amt, why, s.options().regionDotRecord() ? hp -> StatArchive.dotTick(pid, hp, -amt) : null);
                } else {
                    int[] r = s.vitals().restore(bt.stat().equals("hp") ? amt : 0, bt.stat().equals("mp") ? amt : 0);
                    s.quiet("PdStatArchive", StatArchive.hpMp(s.playerId(), bt.stat().equals("hp") ? r[0] : null, bt.stat().equals("mp") ? r[1] : null, null));
                }
            }
            ticks(key, buff, serial, bt, bt.tickMs() / 1000.0);
        });
    }
}
