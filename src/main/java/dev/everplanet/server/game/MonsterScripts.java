package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.combat.MonsterRecords;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.skill.SkillData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * HP events of a monster (MonsterTable b31 events, {@link MonsterRecords}; 690 events of 286 monsters): the Pi action
 * lists of the reactor scripts run with the monster as the caller, after the event's delay. WORK.md 4.75.
 * <pre>
 * hpPercent 100  combat start (the alert)         greetings '이녀석들!! 여기가 어디라고!', gates 'start', allies awake
 * hpPercent p    HP falls to p % or below (once)  summons '더 이상 참을 수 없다!' (30 %), self buffs, reactor calls
 * hpPercent 0    death                            'clear' / 'end' reactor calls, removes its bombs, drops, death lines
 * hpPercent -1   reset (aggro release)            removes its bombs, reactors back to 'end'
 * skId           the monster casts that skill next (queued for the attack loop)
 * </pre>
 * The trigger meanings are LIKELY (XML name hpPercent + the lines and actions of the rows); thresholds crossed by the
 * killing blow do not run (GUESS). Buffs 103xxxx go on the monster itself (피해 흡수 강화, 회복, 킹과 퀸의 만남), the
 * others on the player (복불복의 고민, 이동 불가, 보름달의 축복) - by their names, LIKELY.
 */
final class MonsterScripts {

    private final GameSession s;

    MonsterScripts(GameSession s) {
        this.s = s;
    }

    private MonsterRecords.Record record(LiveMonster m) {
        return s.data().combat().record(m.monsterId, s.dungeons().difficulty());
    }

    /** the monster turned on the player (state 4 from idle): the 100 % events. */
    void combatStart(LiveMonster m) {
        run(m, e -> e.hpPercent() == 100, "combat start");
    }

    /** the monster's HP went down and it lives: the events of every threshold reached. */
    void hpChanged(LiveMonster m) {
        if (m.hp <= 0 || m.maxHp <= 0) {
            return;
        }
        double pct = 100.0 * m.hp / m.maxHp;
        run(m, e -> e.hpPercent() > 0 && e.hpPercent() < 100 && pct <= e.hpPercent(), String.format("HP %.0f %%", pct));
    }

    /**
     * death: first the HP thresholds a one-hit kill jumped over (T3 #51: 루라바다's NPC change at its HP threshold must run
     * although one hit killed it), then the 0 % events.
     */
    void died(LiveMonster m) {
        run(m, e -> e.hpPercent() > 0 && e.hpPercent() < 100, "HP threshold passed by the killing hit");
        run(m, e -> e.hpPercent() == 0, "death");
    }

    /** aggro release: the -1 events; the combat start may run again on the next engagement. */
    void reset(LiveMonster m) {
        run(m, e -> e.hpPercent() == -1, "reset");
        MonsterRecords.Record rec = record(m);
        if (rec != null) {
            for (int i = 0; i < rec.events().size(); i++) {
                if (rec.events().get(i).hpPercent() == 100 || rec.events().get(i).hpPercent() == -1) {
                    m.hpEventsRun.remove(i);
                }
            }
        }
    }

    private void run(LiveMonster m, java.util.function.Predicate<MonsterRecords.HpEvent> which, String why) {
        MonsterRecords.Record rec = record(m);
        if (rec == null) {
            return;
        }
        for (int i = 0; i < rec.events().size(); i++) {
            MonsterRecords.HpEvent e = rec.events().get(i);
            if (!which.test(e) || !m.hpEventsRun.add(i)) {
                continue;
            }
            int gen = s.zoneGen();
            Runnable fire = () -> {
                if (s.atZone(gen) && s.zoneMonsters().get(m.inst) == m) {
                    fire(m, e, why);
                }
            };
            if (e.delayMs() > 0) {
                s.after(e.delayMs() / 1000.0, fire);
            } else {
                fire.run();
            }
        }
    }

    private void fire(LiveMonster m, MonsterRecords.HpEvent e, String why) {
        s.log(String.format("MONSTER EVENT 0x%08X %d %s (hpPercent %d, delay %d ms): %d actions%s", m.inst, m.monsterId, why, e.hpPercent(),
                e.delayMs(), e.actions().size(), e.skill64() != 0 ? ", casts " + (e.skill64() & 0xffffffffL) : ""));
        actions(m, e.actions(), why);
        if (e.skill64() != 0) {
            m.queuedSkill = e.skill64();
        }
    }

    /** Pi actions with the monster as the caller (its HP events, the SrSimpleHandler of its skills). */
    void actions(LiveMonster m, List<JsonNode> acts, String why) {
        Reactors rx = s.reactors();
        Reactors.Live caller = new Reactors.Live(m.inst, 0, null, null);
        caller.fixedPos = m.position(GameSession.now());
        for (JsonNode a : acts) {
            if (!monsterAction(m, a)) {
                rx.action(caller, a);
            }
        }
    }

    /** the actions whose subject is the monster; false = the reactor engine runs it with the monster as the caller. */
    private boolean monsterAction(LiveMonster m, JsonNode a) {
        String n = Json.action(a);
        JsonNode v = Json.values(a);
        int b = Reactors.argBase(v);
        switch (n == null ? "" : n) {
            case "PiChangeToNone" -> {
                // [flag][monster]: 1 = the caller itself, 0 + id = those monsters (the boss's bombs 3050145 / 3050146)
                long flag = v.size() > b ? Json.asLong(v.get(b)) : 1;
                long id = v.size() > b + 1 ? Json.asLong(v.get(b + 1)) : 0;
                for (LiveMonster o : new ArrayList<>(s.zoneMonsters().values())) {
                    if (o.hp > 0 && (flag != 0 ? o == m : o.monsterId == id)) {
                        remove(o, "PiChangeToNone of 0x" + Long.toHexString(m.inst));
                    }
                }
                return true;
            }
            case "PiBuffAttach", "PiBuffDetach" -> {
                if (v.size() <= b + 1) {
                    return true;
                }
                long buff = Json.asLong(v.get(b + 1));
                boolean attach = n.equals("PiBuffAttach");
                if (buff / 10_000 == 103) {
                    if (attach) {
                        SkillHandlers.debuffs(s, m, 0, List.of(new SkillData.HitBuff(buff, 1.0)));
                    } else {
                        SkillHandlers.undebuff(s, m, buff, "HP event BuffDetach");
                    }
                } else if (attach) {
                    s.buffs().on(buff, "monster 0x" + Long.toHexString(m.inst) + " HP event");
                } else {
                    s.buffs().off(buff, "monster 0x" + Long.toHexString(m.inst) + " HP event");
                }
                return true;
            }
            case "PiMonsterBuffChange" -> {
                // [monster][buff][1 on / 0 off] on every monster of that id (고룡 phase check buffs)
                if (v.size() > b + 2) {
                    long id = Json.asLong(v.get(b));
                    long buff = Json.asLong(v.get(b + 1));
                    boolean on = Json.asLong(v.get(b + 2)) != 0;
                    for (LiveMonster o : new ArrayList<>(s.zoneMonsters().values())) {
                        if (o.hp > 0 && o.monsterId == id) {
                            if (on) {
                                SkillHandlers.debuffs(s, o, 0, List.of(new SkillData.HitBuff(buff, 1.0)));
                            } else {
                                SkillHandlers.undebuff(s, o, buff, "PiMonsterBuffChange");
                            }
                        }
                    }
                }
                return true;
            }
            case "PiNotice" -> {
                notice(s, v, b, "PiNotice of 0x" + Long.toHexString(m.inst));
                return true;
            }
            case "PiHpMpChange" -> {
                s.log("monster event PiHpMpChange not generated (argument meaning UNKNOWN) " + v);
                return true;
            }
            case "PiChangeToNpc" -> {
                // [1][npc][life ms][0] (monster rows: 4030046 30 s, 4030040 90 s, 4030078 120 s ..): the monster goes, the NPC
                // stands at its place with ITS life (T3 #48 / #53: the monster's short life was carried over to the NPC there)
                if (v.size() > b + 2) {
                    double[] p = m.position(GameSession.now());
                    long npc = Json.asLong(v.get(b + 1));
                    long life = Json.asLong(v.get(b + 2));
                    if (m.hp > 0) {
                        remove(m, "changes into NPC " + npc);
                        if (m.spawn != null && life > 0 && s.curMap() != null && !dev.everplanet.server.world.MapIds.isDungeon(s.curMap())) {
                            s.monsters().returnAfter(m, life / 1000.0);
                        }
                    }
                    WorldScripts.spawnNpc(s, s.reactors(), npc, new double[] {p[0], p[1], 0}, life, "", "");
                }
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /**
     * PiNotice ["", 0, 0, text, scope 1 / 3, ui type 10 / 12 / 13 / 17, item, ..] -> PdUiMessage of that type (the text's
     * {N} = the player's name, #sb() resolved). Scope (1 server, 3 zone: LIKELY) does not matter with one player.
     */
    static void notice(GameSession s, com.fasterxml.jackson.databind.JsonNode v, int b, String why) {
        String text = v.size() > b && v.get(b).isTextual() ? v.get(b).asText() : "";
        if (text.isEmpty()) {
            return;
        }
        int type = v.size() > b + 2 && dev.everplanet.server.data.Json.isInt(v.get(b + 2)) ? (int) dev.everplanet.server.data.Json.asLong(v.get(b + 2)) : 12;
        String t = s.data().stringBag().resolve(text).replace("{N}", s.player().name());
        s.send("PdUiMessage", GameMessages.uiMessage(type, t, ""), "gen(notice type " + type + " '" + t + "', " + why + ")");
    }

    /**
     * a zone banner: PdZoneEffect with the text (the reactors' PiZoneEffect text form, shown by the K client). GUESS for
     * PiNotice / the Lua uiAlert - their own message (PdUiMessage type) is not known.
     */
    void notice(String text, String why) {
        String t = s.data().stringBag().resolve(text);
        s.send("PdZoneEffect", GameMessages.zoneEffect(0, t, ""), "gen(banner '" + t + "', " + why + ", GUESS form)");
    }

    /** a monster taken out by a script: gone from the zone (PcZoRemove), no death, no reward, no respawn. */
    void remove(LiveMonster o, String why) {
        o.settle(GameSession.now());
        o.hp = 0;
        o.state = LiveMonster.State.DEAD;
        s.zoneMonsters().remove(o.inst);
        s.send("PcZoRemove", GameMessages.zoRemove(o.inst), String.format("gen(monster 0x%08X %d removed: %s)", o.inst, o.monsterId, why));
    }

    /** the zone's live monsters of an id (Lua getMonsterUnit / getMonsterCount). */
    List<LiveMonster> ofId(long id) {
        List<LiveMonster> out = new ArrayList<>();
        for (Map.Entry<Long, LiveMonster> e : s.zoneMonsters().entrySet()) {
            if (e.getValue().monsterId == id && e.getValue().hp > 0) {
                out.add(e.getValue());
            }
        }
        return out;
    }
}
