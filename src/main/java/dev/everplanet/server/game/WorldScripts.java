package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Numbers;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.world.WorldMessages;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Reactor / NPC / breakable script actions beyond the core ones of {@link Reactors#action} (ReactorTable 39,504 ..
 * 1 uses). Arguments start at {@link Reactors#argBase}; the caller = the reactor running the script (null for items).
 * <pre>
 * PiNpcSpawn    [npc][life ms][?][place][region][i64 offset][fx][say]..  -> PdNpcCreatedNotify [inst][npc][u16 x][u16 y]
 *               + PdNpcAppear (T1 2/2, instances 0x7FF1xxxx), fx PdZoneEffect, say PdZoSay; gone after life: PcZoRemove +
 *               PdNpcRemovedNotify (T1 1/1)
 * PiNpcRemove   [npc][f32 radius]       the script NPCs of that id near the caller
 * PiChangeToNpc [1][npc][life ms]       the reactor goes, the NPC stands at its place
 * PiChangeToMonster [1][monster][level][ttl ms]..  the reactor goes, the monster appears there and attacks
 * PiChangeToNone                         the reactor goes
 * PiReactorRemove [reactor][f32 radius]  reactors of that id near the caller go
 * PiSay [1][text]                        PdZoSay of the caller
 * PiMoneyDrop [amount][..]               money on the ground at the caller (PdItemSpawn item 0)
 * PiMonsterRemove [monster][f32 radius]  monsters of that id near the caller go (PcZoRemove)
 * PiBuffDetach [kind][buff]              the player's buff off
 * PiPortalSpawn [map][dummy][life ms]..  a portal to the map's dummy (see spawnPortal)
 * PiBuffAttachToZone / ToAll [buff], PiBuffDetachToZone [buff]   the player's buff (a single-player zone)
 * PiBookOpen [book]                      PdBookOpen (form GUESS, see bookOpen)
 * </pre>
 * Placement / argument meanings beyond the names are read from the rows - LIKELY.
 */
final class WorldScripts {

    private static final AtomicLong NPC_INST = new AtomicLong(0x7FF17000L);
    private static final AtomicLong PORTAL_INST = new AtomicLong(0x7FF27000L);
    private static final AtomicLong BREAKABLE_INST = new AtomicLong(0x7FF37000L);

    private WorldScripts() {
    }

    /** true when the action was handled here. */
    static boolean apply(GameSession s, Reactors rx, Reactors.Live r, String n, JsonNode v) {
        int b = Reactors.argBase(v);
        switch (n) {
            case "PiTriggerEvent" -> {
                // [event]: 3 = the 시련의 탑 start of the layer 1 NPC 4081004 (WORK.md 4.108); others unknown
                s.towers().trigger(v.size() > b ? Json.asLong(v.get(b)) : -1);
                return true;
            }
            case "PiCheckPartyLeader" -> {
                // single player = always the party leader: nothing to check
                return true;
            }
            case "PiNpcSpawn" -> {
                if (v.size() > b + 4) {
                    long npc = Json.asLong(v.get(b));
                    long life = Json.asLong(v.get(b + 1));
                    int place = (int) Json.asLong(v.get(b + 3));
                    long region = Json.asLong(v.get(b + 4));
                    long off = v.size() > b + 5 && Json.isInt(v.get(b + 5)) ? Json.asLong(v.get(b + 5)) : 0;
                    String fx = v.size() > b + 6 && v.get(b + 6).isTextual() ? v.get(b + 6).asText() : "";
                    String say = v.size() > b + 7 && v.get(b + 7).isTextual() ? v.get(b + 7).asText() : "";
                    double[] at = rx.place(r, place, region, off);
                    if (at != null) {
                        spawnNpc(s, rx, npc, at, life, fx, say);
                    }
                }
                return true;
            }
            case "PiNpcRemove" -> {
                if (v.size() > b + 1) {
                    long npc = Json.asLong(v.get(b));
                    double rad = Numbers.f32Bits(Json.asLong(v.get(b + 1))) * 4;
                    double[] c = center(s, rx, r);
                    for (Map.Entry<Long, long[]> e : new ArrayList<>(rx.scriptNpcs.entrySet())) {
                        long[] x = e.getValue();
                        if (x[0] == npc && (c == null || Math.hypot(x[1] - c[0], x[2] - c[1]) <= rad)) {
                            removeNpc(s, rx, e.getKey(), "PiNpcRemove");
                        }
                    }
                }
                return true;
            }
            case "PiChangeToNpc" -> {
                if (r != null && v.size() > b + 2) {
                    double[] p = rx.pos(r);
                    rx.removeReactor(r, "changes into NPC " + v.get(b + 1));
                    spawnNpc(s, rx, Json.asLong(v.get(b + 1)), new double[] {p[0], p[1], 0}, Json.asLong(v.get(b + 2)), "", "");
                }
                return true;
            }
            case "PiChangeToMonster" -> {
                if (r != null && v.size() > b + 2) {
                    double[] p = rx.pos(r);
                    rx.removeReactor(r, "changes into monster " + v.get(b + 1));
                    spawnMonster(s, Json.asLong(v.get(b + 1)), (int) Math.max(1, Json.asLong(v.get(b + 2))), p, r.inst);
                }
                return true;
            }
            case "PiChangeToNone" -> {
                // [flag][monster]: 0 + a monster id = those monsters go (5 reactor rows, 70 monster HP events), else the caller
                long id = v.size() > b + 1 && Json.asLong(v.get(b)) == 0 ? Json.asLong(v.get(b + 1)) : 0;
                if (id != 0) {
                    for (LiveMonster m : new ArrayList<>(s.zoneMonsters().values())) {
                        if (m.monsterId == id && m.hp > 0) {
                            s.monsterScripts().remove(m, "PiChangeToNone");
                        }
                    }
                } else if (r != null) {
                    rx.removeReactor(r, "changes into nothing");
                }
                return true;
            }
            case "PiReactorRemove" -> {
                if (v.size() > b + 1) {
                    long rid = Json.asLong(v.get(b));
                    double rad = Numbers.f32Bits(Json.asLong(v.get(b + 1))) * 4;
                    double[] c = center(s, rx, r);
                    for (Reactors.Live x : new ArrayList<>(rx.all().values())) {
                        double[] q = rx.pos(x);
                        if (x.reactorId == rid && !x.gone && (c == null || Math.hypot(q[0] - c[0], q[1] - c[1]) <= rad)) {
                            rx.removeReactor(x, "removed by PiReactorRemove");
                        }
                    }
                }
                return true;
            }
            case "PiSay" -> {
                if (r != null && v.size() > b + 1 && v.get(b + 1).isTextual()) {
                    s.send("PdZoSay", GameMessages.zoSay(r.inst, s.data().stringBag().resolve(v.get(b + 1).asText())), String.format("gen(reactor 0x%08X says)", r.inst));
                }
                return true;
            }
            case "PiMoneyDrop" -> {
                double[] c = center(s, rx, r);
                if (c != null && v.size() > b && Json.asLong(v.get(b)) > 0) {
                    s.loot().drop(0, Json.asLong(v.get(b)), (int) c[0], (int) c[1], 330);
                }
                return true;
            }
            case "PiMonsterRemove" -> {
                if (v.size() > b + 1) {
                    long mid = Json.asLong(v.get(b));
                    double rad = Numbers.f32Bits(Json.asLong(v.get(b + 1))) * 4;
                    double[] c = center(s, rx, r);
                    for (Map.Entry<Long, LiveMonster> e : new ArrayList<>(s.zoneMonsters().entrySet())) {
                        LiveMonster m = e.getValue();
                        double[] q = m.position(GameSession.now());
                        if (m.monsterId == mid && m.hp > 0 && (c == null || Math.hypot(q[0] - c[0], q[1] - c[1]) <= rad)) {
                            s.zoneMonsters().remove(e.getKey());
                            m.hp = 0;
                            s.send("PcZoRemove", GameMessages.zoRemove(e.getKey()), String.format("gen(monster 0x%08X %d removed by script)", e.getKey(), mid));
                        }
                    }
                }
                return true;
            }
            case "PiPortalSpawn" -> {
                if (v.size() > b + 4 && v.get(b + 1).isTextual()) {
                    long dest = Json.asLong(v.get(b));
                    String dummy = v.get(b + 1).asText();
                    long life = Json.asLong(v.get(b + 2));
                    long region = Json.asLong(v.get(b + 4));
                    double[] at = rx.place(r, region != 0 ? 0 : 1, region, 0);
                    if (at != null) {
                        spawnPortal(s, rx, dest, dummy, at, life);
                    }
                }
                return true;
            }
            case "PiBuffAttachToZone", "PiBuffAttachToAll" -> {
                // everyone in the zone / world = the one player here; the notice text is not sent (its form is UNKNOWN)
                if (v.size() > b) {
                    s.buffs().on(Json.asLong(v.get(b)), "script " + n);
                }
                return true;
            }
            case "PiBuffDetachToZone" -> {
                if (v.size() > b) {
                    s.buffs().off(Json.asLong(v.get(b)), "script " + n);
                }
                return true;
            }
            case "PiBreakableSpawn" -> {
                // [breakable][place 2][spread 24][life -1][count 1][..] (ReactorTable 23): around the caller, no regen - GUESS
                if (v.size() > b + 4) {
                    long id = Json.asLong(v.get(b));
                    double spread = Json.asLong(v.get(b + 2));
                    int cnt = (int) Math.max(1, Json.asLong(v.get(b + 4)));
                    double[] c = rx.place(r, 1, 0, 0);
                    for (int k = 0; c != null && k < cnt; k++) {
                        double a = s.rng().nextDouble() * Math.PI * 2;
                        double d = s.rng().nextDouble() * spread;
                        long inst = BREAKABLE_INST.incrementAndGet();
                        var sp = new dev.everplanet.server.world.Spawns.Breakable(inst, -1, id,
                                new double[] {(c[0] + Math.cos(a) * d) / 4, (c[1] + Math.sin(a) * d) / 4, c[2]}, null, null, 1f);
                        s.breakables().put(inst, new GameSession.Breakable(sp));
                        s.send("PdBreakableAppear", sp.appear(), String.format("gen(script breakable %d 0x%08X)", id, inst));
                    }
                }
                return true;
            }
            case "PiUiOpen" -> {
                if (v.size() > b && v.get(b).isTextual()) {
                    String arg = v.size() > b + 1 && v.get(b + 1).isTextual() ? v.get(b + 1).asText() : "";
                    s.send("PdUiOpen", uiOpen(v.get(b).asText(), arg), "gen(UI " + v.get(b).asText() + " " + arg + ", T3 form)");
                }
                return true;
            }
            case "PiBookOpen" -> {
                if (v.size() > b) {
                    s.send("PdBookOpen", bookOpen(s.playerId(), Json.asLong(v.get(b))), "gen(book " + v.get(b) + " open - GUESS form)");
                }
                return true;
            }
            case "PiBuffDetach" -> {
                if (v.size() > b + 1) {
                    s.buffs().off(Json.asLong(v.get(b + 1)), "script PiBuffDetach");
                }
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** the caller's position, else the player's (packet units). */
    private static double[] center(GameSession s, Reactors rx, Reactors.Live r) {
        return r != null ? rx.pos(r) : s.playerPos();
    }

    /**
     * PdBookOpen [u64] (catalog skeleton; no capture): book << 32 | player, the layout of PdChaEmotion (emotion << 32 |
     * player, T1 CONFIRMED) - GUESS.
     */
    static byte[] bookOpen(long player, long book) {
        return PacketWriter.message("PdBookOpen").u64(book << 32 | (player & 0xffffffffL)).toBytes();
    }

    /** PdUiOpen [wstr window][wstr argument] (T3 3/3: 'couple' / '', 'roomLobby' / 'zombie'; T2 'monsterCardBook'). */
    static byte[] uiOpen(String ui, String arg) {
        return PacketWriter.message("PdUiOpen").wstr(ui).wstr(arg).toBytes();
    }

    static byte[] npcCreated(long inst, long npc, int x, int y) {
        return PacketWriter.message("PdNpcCreatedNotify").u32(inst).u32(npc).u16(x).u16(y).toBytes();
    }

    static void spawnNpc(GameSession s, Reactors rx, long npc, double[] at, long life, String fx, String say) {
        long inst = NPC_INST.incrementAndGet();
        int x = (int) Math.round(at[0]);
        int y = (int) Math.round(at[1]);
        s.services().npcs().registerInstance(inst, npc);
        rx.scriptNpcs.put(inst, new long[] {npc, x, y});
        s.send("PdNpcCreatedNotify", npcCreated(inst, npc, x, y), String.format("gen(NPC %d created 0x%08X at %d,%d, T1 form)", npc, inst, x, y));
        s.send("PdNpcAppear", WorldMessages.npcAppear(inst, npc, x, y, null), "gen(script NPC appear)");
        if (!fx.isEmpty()) {
            s.send("PdZoneEffect", GameMessages.zoneEffect(inst, "", fx), "gen(script NPC effect " + fx + ")");
        }
        if (!say.isEmpty()) {
            s.send("PdZoSay", GameMessages.zoSay(inst, s.data().stringBag().resolve(say)), "gen(script NPC says)");
        }
        if (life > 0) {
            int gen = s.zoneGen();
            s.after(life / 1000.0, () -> {
                if (s.atZone(gen) && rx.scriptNpcs.containsKey(inst)) {
                    removeNpc(s, rx, inst, "life " + life + " ms over");
                }
            });
        }
    }

    static void removeNpc(GameSession s, Reactors rx, long inst, String why) {
        rx.scriptNpcs.remove(inst);
        s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(script NPC 0x%08X gone: %s)", inst, why));
        s.send("PdNpcRemovedNotify", PacketWriter.message("PdNpcRemovedNotify").u32(inst).toBytes(), "gen(NPC removed, T1 form)");
    }

    /**
     * PiPortalSpawn [map][dummy][life ms, -1 = while the zone lasts][?][region][?] -> PdPortalAppear like a field portal
     * (target code 0, no model) at the region's circle / the caller; PuEnterPortal on it -> the map's dummy.
     * Instances 0x7FF27000+ (GUESS: no spawned portal was captured).
     */
    static void spawnPortal(GameSession s, Reactors rx, long dest, String dummy, double[] at, long life) {
        long inst = PORTAL_INST.incrementAndGet();
        rx.scriptPortals.put(inst, new Object[] {dest, dummy});
        s.send("PdPortalAppear", WorldMessages.portalAppear(inst, new double[] {at[0] / 4, at[1] / 4, at[2]}, null, 0, 0, ""),
                String.format("gen(script portal 0x%08X -> map %d %s for %d ms)", inst, dest, dummy, life));
        if (life > 0) {
            int gen = s.zoneGen();
            s.after(life / 1000.0, () -> {
                if (s.atZone(gen) && rx.scriptPortals.remove(inst) != null) {
                    s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(script portal 0x%08X expired)", inst));
                }
            });
        }
    }

    /** a monster appearing where a reactor was (PiChangeToMonster): appears and attacks like a summon. */
    static void spawnMonster(GameSession s, long mid, int level, double[] p, long reactorInst) {
        long mi = s.ctx().newSummonInstance();
        Integer hpMax = s.data().combat().monsterMaxHp(mid, level, 0);
        int hp = hpMax == null ? 10 : hpMax;
        int px = (int) p[0];
        int py = (int) p[1];
        var cat = s.data().monsters();
        LiveMonster mon = new LiveMonster(mi, mid, level, null, hp, null, new double[] {px, py}, new double[] {px, py}, "stand",
                cat.walk(mid), cat.run(mid), true, true);
        s.zoneMonsters().put(mi, mon);
        s.send("PcMonsterAppear", WorldMessages.monsterAppear(mi, mid, level, hp, px, py, 0),
                String.format("gen(reactor 0x%08X became monster %d L%d 0x%08X)", reactorInst, mid, level, mi));
        if (s.options().monsterMove()) {
            s.monsters().alert(mon);
        }
    }
}
