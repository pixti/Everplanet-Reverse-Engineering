package dev.everplanet.server.game;

import dev.everplanet.server.character.ActiveBuff;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.BuffData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Buffs and vehicles of the player (Python reference ep_server.Conn: _buff_on, _buff_expire, _buff_next, _buff_off,
 * _ride, _auto_dismount, _resync_ride_buffs, _zone_buff_elems).
 *
 * <pre>
 * group      = BuffTable b1 (food 1111000..1111039 share 1111000) else the id; a buff of the same group replaces the old
 *              one: element OFF then the new one ON (T1 신속 물약 at t 232.9)
 * duration   = b12 ms; expiry -> element OFF (T1 poison 1040006 ON 8018.91 -> OFF 8028.90 = 10 s)
 * next buff  = b18 / b19: attached b19 ms after the start while still on, or at expiry when b19 = 0
 * zone change: T1 re-sent the ride (56 B) and every active buff OFF then ON (84 B) after each zone ack
 * vehicles   : ride skill of an owned vehicle -> ride element (serial = vehicle id) + PdSkillCast(0xff); an attack while
 *              riding -> ride OFF + PdZoneEffect '@smoke' first (T1 3/3)
 * </pre>
 */
public final class Buffs {

    private final GameSession s;

    Buffs(GameSession s) {
        this.s = s;
    }

    private PlayerCharacter pc() {
        return s.player();
    }

    private BuffData table() {
        return s.data().buffs();
    }

    /** the sum of one ratio stat over the active buffs (BuffData.ratioStats) times their stacks (T3 #294), 0 without. */
    public double ratio(int stat) {
        double sum = 0;
        synchronized (pc()) {
            for (ActiveBuff b : pc().buffs().values()) {
                sum += table().ratioStats(b.buff).getOrDefault(stat, 0.0) * b.stacks;
            }
        }
        return sum;
    }

    /**
     * turns a buff on; returns its serial, or the running buff's serial when the family rules keep the old one (T3 #288,
     * BuffTable b2 gid / b3 glevel / nonoverridable): an active buff of the same gid with a higher glevel blocks it, a
     * nonoverridable buff that is still on is not renewed.
     */
    public long on(long buff, String why) {
        return on(buff, why, true);
    }

    /** the same; {@code periodic} false = the caller runs the b21 ticks itself (food, region buffs). */
    public long on(long buff, String why, boolean periodic) {
        PlayerCharacter c = pc();
        long group = table().group(buff);
        long dur = table().durationMs(buff);
        long gid = table().gid(buff);
        synchronized (c) {
            for (ActiveBuff b : c.buffs().values()) {
                boolean higher = gid != 0 && table().gid(b.buff) == gid && table().glevel(b.buff) > table().glevel(buff);
                boolean keep = b.buff == buff && (table().flags(buff) & BuffData.NONOVERRIDABLE) != 0;
                if (higher || keep) {
                    s.log(String.format("buff %d (%s): not attached - %s %d is on", buff, why, higher ? "higher glevel of gid " + gid : "nonoverridable", b.buff));
                    return b.serial;
                }
            }
        }
        long serial = c.nextBuffSerial();
        ActiveBuff old;
        int stacks = 1;
        synchronized (c) {
            old = c.buffs().get(group);
            if (old != null && old.buff == buff && table().maxStack(buff) > 1) {
                stacks = Math.min(table().maxStack(buff), old.stacks + 1);
            }
            ActiveBuff now = new ActiveBuff(group, serial, buff, GameSession.wallNow(), dur, s.ctx().clock().tickMs(), true);
            now.stacks = stacks;
            c.buffs().put(group, now);
        }
        long pid = s.playerId();
        boolean stacked = old != null && old.buff == buff && table().maxStack(buff) > 1;
        if (stacked) {
            // stacking (T3 #294: attached again = stack + 1 up to b11, the duration starts over - LIKELY): the old serial
            // OFF and the new one ON with the count in one message (T1 0x56dbd2 merge), so its timers and b21 ticks end
            s.send("PdStatArchive", StatArchive.buffs(pid, List.of(new StatArchive.BuffElement(old.serial, buff, 0, 0),
                            new StatArchive.BuffElement(serial, buff, stacks, s.ctx().clock().tickMs()))),
                    String.format("gen(buff %d %s serial %d -> %d stack %d / %d, %s, duration %d ms)", buff, table().name(buff), old.serial, serial,
                            stacks, table().maxStack(buff), why, dur));
        } else if (old != null) {
            s.send("PdStatArchive", StatArchive.buff(pid, old.serial, old.buff, false, 0),
                    "gen(buff " + old.buff + " serial " + old.serial + " OFF: replaced)");
            s.guardians().buffOff(old.buff, "buff " + old.buff + " replaced");
        }
        if (!stacked) {
            s.send("PdStatArchive", StatArchive.buff(pid, serial, buff, true, s.ctx().clock().tickMs()),
                    String.format("gen(buff %d %s serial %d ON, %s, duration %d ms)", buff, table().name(buff), serial, why, dur));
            s.guardians().buffOn(buff);
        }
        if (periodic) {
            s.linkedBuffs().onPlayer(buff, serial);
        }
        if (dur > 0) {
            s.after(dur / 1000.0, () -> expire(group, serial));
        }
        BuffData.Next nxt = table().next(buff);
        if (nxt != null && s.options().nextBuff()) {
            if (nxt.afterMs() > 0) {
                s.after(nxt.afterMs() / 1000.0, () -> attachNext(serial, buff, nxt.buff(), "after " + nxt.afterMs() + " ms"));
            } else {
                synchronized (c) {
                    ActiveBuff b = c.buffs().get(group);
                    if (b != null && b.serial == serial) {
                        b.next = nxt.buff();
                    }
                }
            }
        }
        return serial;
    }

    private void attachNext(long serial, long prev, long next, String why) {
        if (s.closed() || pc().isDead() || !alive(serial)) {
            s.log("next buff " + next + " of " + prev + " (" + why + "): not attached");
            return;
        }
        on(next, "next buff of " + prev + " (" + why + ")");
    }

    public boolean alive(long serial) {
        PlayerCharacter c = pc();
        synchronized (c) {
            return c.buffs().values().stream().anyMatch(b -> b.serial == serial);
        }
    }

    private void expire(long group, long serial) {
        PlayerCharacter c = pc();
        ActiveBuff b;
        synchronized (c) {
            b = c.buffs().get(group);
            if (b == null || b.serial != serial) {
                return;
            }
            c.buffs().remove(group);
        }
        if (s.closed()) {
            return;
        }
        s.send("PdStatArchive", StatArchive.buff(s.playerId(), serial, b.buff, false, 0),
                String.format("gen(buff %d serial %d OFF: duration %d ms over)", b.buff, serial, b.durationMs));
        s.guardians().buffOff(b.buff, "buff " + b.buff + " over");
        if (b.next != null && !c.isDead()) {
            on(b.next, "next buff of " + b.buff + " (at expiry)");
        }
    }

    /** ends an active buff by buff id or by element serial (PiBuffDetach / right click). */
    public boolean off(long buffOrSerial, String why) {
        PlayerCharacter c = pc();
        ActiveBuff b = null;
        synchronized (c) {
            Long g = null;
            for (Map.Entry<Long, ActiveBuff> e : c.buffs().entrySet()) {
                if (e.getValue().buff == buffOrSerial) {
                    g = e.getKey();
                    break;
                }
            }
            if (g == null) {
                for (Map.Entry<Long, ActiveBuff> e : c.buffs().entrySet()) {
                    if (e.getValue().serial == buffOrSerial) {
                        g = e.getKey();
                        break;
                    }
                }
            }
            if (g != null) {
                b = c.buffs().remove(g);
            }
        }
        if (b == null) {
            s.log("buff " + buffOrSerial + " OFF (" + why + "): not active");
            return false;
        }
        s.send("PdStatArchive", StatArchive.buff(s.playerId(), b.serial, b.buff, false, 0),
                String.format("gen(buff %d serial %d OFF: %s)", b.buff, b.serial, why));
        s.guardians().buffOff(b.buff, "buff " + b.buff + " OFF: " + why);
        return true;
    }

    /**
     * ends every active buff carrying a type flag (BuffData.BROKEN_*) and the ride whose buff carries it (T3 #287:
     * hit by a monster, moving, entering a dungeon / a normal map; the ride ends with its buff).
     */
    public void breakBy(int flag, String why) {
        PlayerCharacter c = pc();
        List<Long> hit = new ArrayList<>();
        synchronized (c) {
            for (ActiveBuff b : c.buffs().values()) {
                if ((table().flags(b.buff) & flag) != 0) {
                    hit.add(b.buff);
                }
            }
        }
        for (long b : hit) {
            off(b, why + " (BuffTable flag " + flag + ")");
        }
        Long riding = c.riding();
        Long rb = riding == null ? null : rideBuff(riding);
        if (rb != null && (table().flags(rb) & flag) != 0) {
            s.send("PdStatArchive", StatArchive.ride(s.playerId(), riding, rb, false), "gen(dismount vehicle " + riding + ": " + why + ", buff " + rb + " flag " + flag + ")");
            c.setRiding(null, 0);
        }
    }

    /** a new login: buffs flagged brokenByLogout are dropped before the first zone (no packet: the client has none yet). */
    public void dropLogoutBuffs() {
        PlayerCharacter c = pc();
        synchronized (c) {
            c.buffs().values().removeIf(b -> {
                boolean gone = (table().flags(b.buff) & BuffData.BROKEN_BY_LOGOUT) != 0;
                if (gone) {
                    s.log("buff " + b.buff + " dropped at login (brokenByLogout)");
                }
                return gone;
            });
        }
        Long riding = c.riding();
        Long rb = riding == null ? null : rideBuff(riding);
        if (rb != null && (table().flags(rb) & BuffData.BROKEN_BY_LOGOUT) != 0) {
            c.setRiding(null, 0);
        }
    }

    /** the active buff of a group, or null. */
    public ActiveBuff ofGroup(long group) {
        PlayerCharacter c = pc();
        synchronized (c) {
            return c.buffs().get(group);
        }
    }

    // ---- vehicles -------------------------------------------------------------------------------------------------------

    private Long rideBuff(long vehicle) {
        Long skill = s.data().items().vehicles().get(vehicle);
        if (skill == null) {
            return null;
        }
        List<Long> b = s.data().items().skillBuffs(skill & 0xffffffffL);
        return b.isEmpty() ? null : b.get(0);
    }

    /**
     * ride / dismount by a vehicle's ride skill. Riding A, B's ride key sends BuffDetach(B) on the K client (key =
     * toggle): treated as a swap (A OFF, B ON) - answering 'dismount B' left A's ride on (K 2026-10-08). Returns false
     * when the skill is no ride skill of an owned vehicle.
     */
    public boolean ride(byte[] body, boolean on) {
        if (body.length < 12) {
            return false;
        }
        long skill64 = new PacketReader(body, 4).u64();
        PlayerCharacter c = pc();
        Long veh = null;
        List<Long> other = new ArrayList<>();
        for (Map.Entry<Long, Long> e : s.data().items().vehicles().entrySet()) {
            if (e.getValue() == skill64) {
                if (c.ownsVehicle(e.getKey())) {
                    if (veh == null) {
                        veh = e.getKey();
                    }
                } else {
                    other.add(e.getKey());
                }
            }
        }
        if (veh == null) {
            if (!other.isEmpty()) {
                s.log("ride skill " + (skill64 & 0xffffffffL) + " = vehicle " + other + ", not owned on the server - not answered");
            }
            return false;
        }
        List<Long> buffs = s.data().items().skillBuffs(skill64 & 0xffffffffL);
        if (buffs.isEmpty()) {
            s.log("ride skill " + (skill64 & 0xffffffffL) + ": no SrBuff in the skill catalog - not answered");
            return true;
        }
        long pid = s.playerId();
        Long riding = c.riding();
        if (!on && riding != null && !riding.equals(veh)) {
            s.log("BuffDetach skill " + (skill64 & 0xffffffffL) + " = vehicle " + veh + " while riding " + riding + " -> swap");
            on = true;
        }
        if (on && riding != null && !riding.equals(veh)) {
            Long ob = rideBuff(riding);
            if (ob != null) {
                s.send("PdStatArchive", StatArchive.ride(pid, riding, ob, false), "gen(swap: dismount vehicle " + riding + " first)");
            }
        }
        s.send("PdStatArchive", StatArchive.ride(pid, veh, buffs.get(0), on), "gen(" + (on ? "ride" : "dismount") + " vehicle " + veh + " buff " + buffs.get(0) + ")");
        s.send("PdSkillCast", GameMessages.skillCast(pid, skill64, 0xff, castPos()), "gen(ride skill " + (skill64 & 0xffffffffL) + ")");
        c.setRiding(on ? veh : null, on ? GameSession.wallNow() : 0);
        s.mark("VEHICLE_RIDE");
        return true;
    }

    /** T1 (self 3/3): an attack while riding -> ride OFF + PdZoneEffect [player][''][@smoke] before the skill's answer. */
    public void autoDismount(String why) {
        PlayerCharacter c = pc();
        Long riding = c.riding();
        if (riding == null) {
            return;
        }
        Long rb = rideBuff(riding);
        if (rb != null) {
            s.send("PdStatArchive", StatArchive.ride(s.playerId(), riding, rb, false), "gen(auto dismount vehicle " + riding + ": " + why + ", T1 form)");
            s.send("PdZoneEffect", GameMessages.zoneEffect(s.playerId(), "", "@smoke"), "gen(dismount smoke, T1 form)");
        }
        c.setRiding(null, 0);
    }

    /** PuCharDetachBuff [id]: the riding vehicle -> dismount; an owned vehicle id -> its ride OFF; else a buff / serial. */
    public void detachRequest(long id) {
        PlayerCharacter c = pc();
        long pid = s.playerId();
        if (c.riding() != null && c.riding() == id) {
            Long ob = rideBuff(id);
            if (ob != null) {
                s.send("PdStatArchive", StatArchive.ride(pid, id, ob, false), "gen(dismount vehicle " + id + ": buff icon right click)");
            }
            c.setRiding(null, 0);
            return;
        }
        if (c.ownsVehicle(id) && s.data().items().vehicles().containsKey(id)) {
            Long ob = rideBuff(id);
            if (ob != null) {
                s.send("PdStatArchive", StatArchive.ride(pid, id, ob, false), "gen(dismount vehicle " + id + ": right click, not the tracked ride)");
                return;
            }
        }
        if (!off(id, "right click (PuCharDetachBuff)")) {
            s.log("PuCharDetachBuff " + id + ": not an active buff / riding vehicle - not answered");
        }
    }

    // ---- zone changes ---------------------------------------------------------------------------------------------------

    /** {serial, buff, elapsed ms, stacks} to carry into the next zone: the ride and the non-region buffs still running. */
    public List<long[]> zoneElements() {
        PlayerCharacter c = pc();
        double now = GameSession.wallNow();
        List<long[]> out = new ArrayList<>();
        Long riding = c.riding();
        if (riding != null && !c.isDead()) {
            Long rb = rideBuff(riding);
            if (rb != null) {
                double since = c.rideStart() > 0 ? c.rideStart() : now;
                out.add(new long[] {riding, rb, Math.max(0, (long) ((now - since) * 1000)), 1});
            }
        }
        synchronized (c) {
            for (ActiveBuff b : c.buffs().values()) {
                if (b.region != null) {
                    continue;
                }
                if (b.durationMs > 0 && (long) (b.durationMs - (now - b.startTime) * 1000) <= 500) {
                    continue;
                }
                out.add(new long[] {b.serial, b.buff, Math.max(0, (long) ((now - b.startTime) * 1000)), b.stacks});
            }
        }
        return out;
    }

    /**
     * T1 after every zone ack: the ride element ON again and every active buff OFF then ON with its start tick (the
     * client drops them on a zone change otherwise). Buffs restored after a relog get their expiry timers here; their
     * tick = now - elapsed (LIKELY). When the buffs already travelled inside the PdChaMoveZone, only the timers start.
     */
    public void resyncAfterZone(String why) {
        PlayerCharacter c = pc();
        if (c.isDead()) {
            return;
        }
        boolean inMz = s.zoneBuffsInMoveZone();
        long pid = s.playerId();
        Long riding = c.riding();
        if (riding != null && !inMz) {
            Long rb = rideBuff(riding);
            if (rb != null) {
                s.send("PdStatArchive", StatArchive.ride(pid, riding, rb, true), "gen(ride vehicle " + riding + " again after " + why + ", T1 form)");
            }
        }
        double now = GameSession.wallNow();
        long tickNow = s.ctx().clock().tickMs();
        List<StatArchive.BuffElement> elems = new ArrayList<>();
        List<double[]> start = new ArrayList<>();
        synchronized (c) {
            for (ActiveBuff b : c.buffs().values()) {
                if (b.region != null) {
                    continue;
                }
                Double left = b.remainingSeconds(now);
                if (left != null && left <= 0.5) {
                    continue;
                }
                if (b.tick == null) {
                    b.tick = (tickNow - (long) ((now - b.startTime) * 1000)) & 0xffffffffL;
                }
                elems.add(new StatArchive.BuffElement(b.serial, b.buff, false, 0));
                elems.add(new StatArchive.BuffElement(b.serial, b.buff, b.stacks, b.tick));
                if (!b.timerStarted && left != null) {
                    b.timerStarted = true;
                    start.add(new double[] {left, b.group, b.serial});
                }
            }
        }
        for (double[] st : start) {
            s.after(st[0], () -> expire((long) st[1], (long) st[2]));
        }
        // the b21 ticks stop with the old zone: restart them for the buffs still on (not food / region flat ticks)
        List<long[]> running = new ArrayList<>();
        synchronized (c) {
            for (ActiveBuff b : c.buffs().values()) {
                if (b.region == null && table().tick(b.buff) == null) {
                    running.add(new long[] {b.buff, b.serial});
                }
            }
        }
        running.forEach(r -> s.linkedBuffs().onPlayer(r[0], r[1]));
        if (!elems.isEmpty() && !inMz) {
            s.send("PdStatArchive", StatArchive.buffs(pid, elems), "gen(" + elems.size() / 2 + " active buffs again after " + why + ", T1 OFF+ON form)");
        }
    }

    /** PdSkillCast position of the player's own casts: --skillcast-pos caster = last position (T2 form), else zero (T1). */
    public double[] castPos() {
        return s.options().skillCastAtCaster() ? pc().savedPos() : null;
    }
}
