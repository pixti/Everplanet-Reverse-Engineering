package dev.everplanet.server.game;

import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.combat.HitFormula;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.SkillData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pets and decoys - the fighters the server runs for the player (T3: 2030125 황제 독수리 41 appears, 2040004 허수아비 1).
 * <pre>
 * summon   PuCharUseSkill_SimpleHandler (PiMinionSpawn) -> MP, PcMinionAppear [inst 0x2000xxxx], PdSkillCast
 * follow   PcIntelMoveApproach T3 form to the owner, range 8.0, MonsterTable b22 speed (T3 every ~0.54 s)
 * fight    PdIntelChangeState [pet][5][monster] -> approach range 8.4 -> PdSkillCast [pet][b31 skill][ff] + T3 hit record
 * commands PuCharUseSkill_MinionCommand: attack / stop / mode / dismiss (two PdSkillCast seq 0, 1) or a pet cast
 * decoy    PuCharUseSkill_Decoy -> MP, PdDecoyAppear, PdSkillCast; the chasing monsters turn on it (state 4 + approach),
 *          10 s later PcZoRemove and they turn back on the player
 * </pre>
 * GUESSES (EverPlanet docs/java-server/WORK.md 4.24): the pet damage formula (the monster formula of its level), when the
 * pet joins a fight (player hits and monsters turning on the player), mode = passive toggle, the pet's HP, the decoy's
 * taunt radius, and that a pet follows its owner into a new map (T3 re-appears with a new inst after each move).
 */
public final class Minions {

    private static final long FIRST_INST = 0x20000001L;
    private static final double POLL_S = 0.1;
    private static final double FOLLOW_EVERY_S = 0.55;
    private static final double FOLLOW_RANGE = 8.0;
    private static final double FOLLOW_SLACK = 4.0;
    private static final double ATTACK_RANGE = 8.4;
    private static final double REAPPROACH_S = 1.0;
    private static final double LEASH = 80.0;
    private static final double ATTACK_FIRST_DELAY = 0.5;
    private static final double DEFAULT_RUN = 18.0;
    private static final long DECOY_LIFE_MS = 10_000;
    private static final String TAUNT_TEXT = "도발";
    /** MP in the pet's unit block (T3 2/2 sessions: 50). */
    private static final int PET_MP = 50;

    private final GameSession s;
    private long nextInst = FIRST_INST;
    private Pet pet;
    private Decoy decoy;
    private LiveMonster lastHit;

    /** the summoned pet; {@code body} carries its position (homing / segments like a monster). */
    private static final class Pet {
        final long inst;
        final long monster;
        final int level;
        final int skillLevel;
        final double expires;
        final LiveMonster body;
        final CombatData.AttackProfile prof;
        final double run;
        final Map<Long, Double> ready = new HashMap<>();
        double nextAny;
        int hp;
        LiveMonster target;
        boolean passive;
        double lastApproach = -1e9;
        double[] approachedTo;

        Pet(long inst, long monster, int level, int skillLevel, double expires, LiveMonster body, CombatData.AttackProfile prof, double run, int hp) {
            this.inst = inst;
            this.monster = monster;
            this.level = level;
            this.skillLevel = skillLevel;
            this.expires = expires;
            this.body = body;
            this.prof = prof;
            this.run = run;
            this.hp = hp;
        }
    }

    private record Decoy(long inst, int level, int[] hp, double[] pos) {
    }

    Minions(GameSession s) {
        this.s = s;
    }

    private static double now() {
        return GameSession.now();
    }

    /** the inst range shared by pets, decoys and guardians. */
    long nextInst() {
        long i = nextInst++;
        if (nextInst > 0x2000ffffL) {
            nextInst = FIRST_INST;
        }
        return i;
    }

    // ---- summon -------------------------------------------------------------------------------------------------------

    /** PuCharUseSkill_SimpleHandler [skill64][tick][-1][target][x][y][0]: a PiMinionSpawn summons, anything else is acknowledged. */
    void summon(byte[] body) {
        if (body.length < 12 || s.player().isDead()) {
            return;
        }
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        SkillData.MinionSpawn sp = s.data().skills().minionSpawn(sk, lvl);
        if (sp == null || s.playerPos() == null) {
            SkillHandlers.acknowledge(s, body, "SimpleHandler");
            return;
        }
        s.buffs().autoDismount("summon skill");
        long cd = s.data().skills().levelCooldownMs(sk, lvl);
        if (cd > 0) {
            s.send("PdStatArchive", StatArchive.cooldown(s.playerId(), sk, cd), "gen(skill " + sk + " cooldown " + cd + " ms)");
        }
        SkillHandlers.skillMp(s, body, "summon");
        dismiss("re-summoned");
        double expires = sp.lifeMs() > 0 ? now() + sp.lifeMs() / 1000.0 : 0;
        appear(sp.monster(), sp.level(), lvl, expires, null, "summon skill " + sk + " L" + lvl);
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, s.nextHealSeq(), s.buffs().castPos()), "gen(summon " + sk + " cast, T3 form)");
    }

    private void appear(long monster, int level, int skillLevel, double expires, Integer hp, String why) {
        double[] pp = s.playerPos();
        CombatData cd = s.data().combat();
        long inst = nextInst();
        int x = (int) Math.rint(pp[0]);
        int y = (int) Math.rint(pp[1]);
        Integer max = cd.monsterMaxHp(monster, level, 0);
        int maxHp = max == null || max <= 0 ? 1 : max;
        double run = cd.runSpeed(monster, DEFAULT_RUN);
        LiveMonster b = new LiveMonster(inst, monster, level, null, maxHp, null, new double[] {x, y}, new double[] {x, y}, null, run, run, false, true);
        pet = new Pet(inst, monster, level, skillLevel, expires, b, cd.attackProfile(monster, level, 0), run, hp == null ? maxHp : hp);
        s.send("PcMinionAppear", GameMessages.minionAppear(inst, monster, level, pet.hp, PET_MP, cd.innateBuffs(monster), x, y, s.playerId(),
                        s.ctx().clock().tickMs()),
                String.format("gen(pet 0x%08X monster %d L%d HP %d/%d at %d,%d: %s, T3 form)", inst, monster, level, pet.hp, maxHp, x, y, why));
        loop(pet, s.zoneGen());
    }

    /** removes the pet (PcZoRemove) and frees its monsters. */
    private void dismiss(String why) {
        Pet p = pet;
        if (p == null) {
            return;
        }
        pet = null;
        s.send("PcZoRemove", GameMessages.zoRemove(p.inst), String.format("gen(pet 0x%08X removed: %s)", p.inst, why));
        s.monsters().untaunt(p.inst);
    }

    /** a new map: the pet comes along with a new inst (T3 PcZoRemove + PcMinionAppear after each move), the decoy does not. */
    void zoneEntered(int gen) {
        decoy = null;
        lastHit = null;
        Pet p = pet;
        if (p == null || s.playerPos() == null) {
            return;
        }
        if (p.expires > 0 && now() >= p.expires) {
            pet = null;
            return;
        }
        pet = null;
        appear(p.monster, p.level, p.skillLevel, p.expires, p.hp, "followed the owner into map " + s.curMap());
        pet.passive = p.passive;
    }

    // ---- the pet's loop ---------------------------------------------------------------------------------------------------

    private void loop(Pet p, int gen) {
        s.after(POLL_S, () -> {
            if (!s.atZone(gen) || pet != p) {
                return;
            }
            double now = now();
            if (p.expires > 0 && now >= p.expires) {
                dismiss("life over");
                return;
            }
            if (p.target != null && !fightable(p, p.target)) {
                p.target = null;
                p.approachedTo = null;
            }
            if (p.target != null) {
                fight(p, now);
            } else {
                follow(p, now);
            }
            loop(p, gen);
        });
    }

    private boolean fightable(Pet p, LiveMonster m) {
        if (m.hp <= 0 || s.zoneMonsters().get(m.inst) != m || s.playerPos() == null) {
            return false;
        }
        double[] mp = m.position(now());
        double[] pp = s.playerPos();
        return Math.hypot(mp[0] - pp[0], mp[1] - pp[1]) <= LEASH;
    }

    private void approach(Pet p, long target, double[] to, double range, double now, LiveMonster.Homing.Target live) {
        double[] p0 = p.body.settle(now);
        p.body.homing = new LiveMonster.Homing(p0[0], p0[1], now, p.run, range, live, null);
        p.lastApproach = now;
        p.approachedTo = to.clone();
        s.quiet("PcIntelMoveApproach", GameMessages.moveApproachT3(p.inst, (int) p0[0], (int) p0[1], target, (int) Math.rint(to[0]), (int) Math.rint(to[1]),
                range, p.run));
    }

    private void follow(Pet p, double now) {
        double[] pp = s.playerPos();
        if (pp == null) {
            return;
        }
        double[] at = p.body.position(now);
        boolean far = Math.hypot(pp[0] - at[0], pp[1] - at[1]) > FOLLOW_RANGE + FOLLOW_SLACK;
        boolean moved = p.approachedTo == null || Math.hypot(pp[0] - p.approachedTo[0], pp[1] - p.approachedTo[1]) > 1.0;
        if (far && moved && now - p.lastApproach >= FOLLOW_EVERY_S) {
            approach(p, s.playerId(), pp, FOLLOW_RANGE, now, s::playerPos);
        }
    }

    private void fight(Pet p, double now) {
        LiveMonster m = p.target;
        double[] mp = m.position(now);
        double[] at = p.body.position(now);
        double d = Math.hypot(mp[0] - at[0], mp[1] - at[1]);
        if (d > ATTACK_RANGE + 1.0) {
            if (now - p.lastApproach >= REAPPROACH_S) {
                approach(p, m.inst, mp, ATTACK_RANGE, now, () -> m.position(now()));
            }
            return;
        }
        if (p.prof == null || now < p.nextAny) {
            return;
        }
        CombatData.AttackSkill basic = p.prof.skills().stream().min(Comparator.comparingLong(CombatData.AttackSkill::cooldownMs)).orElseThrow();
        CombatData.AttackSkill sk = p.prof.skills().stream().sorted(Comparator.comparingLong(CombatData.AttackSkill::cooldownMs).reversed())
                .filter(k -> k != basic && p.ready.getOrDefault(k.skill(), 0.0) <= now).findFirst().orElse(basic);
        p.ready.put(sk.skill(), now + sk.cooldownMs() / 1000.0);
        p.nextAny = now + basic.cooldownMs() / 1000.0;
        s.quiet("PdSkillCast", GameMessages.skillCast(p.inst, sk.skill64(), 0xff, new double[] {at[0] / 4, at[1] / 4, 0}));
        int lvl = (int) (sk.skill64() >>> 32);
        int gen = s.zoneGen();
        s.after(sk.hitMs() / 1000.0, () -> {
            if (s.atZone(gen) && pet == p && m.hp > 0) {
                strike(p, m, sk.skill(), lvl, sk.mult());
            }
        });
    }

    /** one pet hit on a monster: the monster formula of the pet's level against the monster's preset defence (GUESS). */
    private void strike(Pet p, LiveMonster m, long skill, int lvl, Double mult) {
        double attack = p.prof == null ? 1 : p.prof.attack();
        int pdef = (int) s.data().combat().monsterDefense(m.level)[0];
        HitFormula.Hit h = HitFormula.monsterHit(attack, mult, p.level, pdef, s.rng(), m.level, p.prof == null ? null : p.prof.dps(), false);
        boolean miss = h.kind() == StatArchive.HIT_DODGE;
        boolean fresh = !m.engaged();
        int dmg = miss ? 0 : Math.min(m.hp, h.damage());
        m.hp -= dmg;
        s.send("PdStatArchive", StatArchive.hitT3(m.inst, m.hp, dmg, miss, p.inst, skill, lvl),
                String.format("gen(pet 0x%08X skill %d %s 0x%08X -%d -> HP %d/%d, T3 form)", p.inst, skill, miss ? "missed" : "hit", m.inst, dmg, m.hp, m.maxHp));
        if (!miss) {
            if (m.hp > 0) {
                SkillHandlers.hitBuffs(s, m, skill, lvl);
            }
            s.monsters().afterDamage(m);
            if (m.hp > 0 && m.tauntInst == 0 && fresh) {
                // T3: a monster the pet hits first turns on the pet (PdIntelChangeState 4 / 5 [pet])
                s.monsters().taunt(m, p.inst, () -> p.body.position(now()));
            }
        }
    }

    // ---- joining fights -----------------------------------------------------------------------------------------------

    /** the player hit a monster or a monster turned on the player: an idle, non-passive pet joins (GUESS: T3 pets fought those). */
    void assist(LiveMonster m) {
        if (m.hp > 0 && m.tauntInst == 0) {
            lastHit = m;
        }
        Pet p = pet;
        if (p == null || p.passive || (p.target != null && p.target.hp > 0)) {
            return;
        }
        engage(p, m);
    }

    private void engage(Pet p, LiveMonster m) {
        if (!fightable(p, m) || p.target == m) {
            return;
        }
        p.target = m;
        p.lastApproach = -1e9;
        p.nextAny = Math.max(p.nextAny, now() + ATTACK_FIRST_DELAY);
        s.send("PdIntelChangeState", GameMessages.intelChangeState(p.inst, 5, m.inst), String.format("gen(pet 0x%08X fights 0x%08X, T3 form)", p.inst, m.inst));
    }

    // ---- commands -----------------------------------------------------------------------------------------------------

    /** PuCharUseSkill_MinionCommand [skill64][tick][target][0][f32]. */
    void command(byte[] body) {
        if (body.length < 12 || s.player().isDead()) {
            return;
        }
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        SkillData.MinionCommand c = s.data().skills().minionCommand(sk, lvl);
        Pet p = pet;
        if (c == null || p == null) {
            SkillHandlers.acknowledge(s, body, "MinionCommand");
            return;
        }
        if (c.order() == 5) {
            petCast(p, body, skill64, c.cast64());
            return;
        }
        String what = switch (c.order()) {
            case 1 -> {
                p.passive = false;
                if (lastHit != null) {
                    p.target = null;
                    engage(p, lastHit);
                }
                yield "attack the player's target";
            }
            case 2 -> {
                p.target = null;
                p.approachedTo = null;
                yield "stop and come back";
            }
            case 3 -> {
                p.passive = !p.passive;
                yield p.passive ? "passive (attacks on order only)" : "defends the owner";
            }
            case 4 -> {
                dismiss("dismissed by the owner");
                yield "dismissed";
            }
            default -> "order " + c.order() + " UNKNOWN";
        };
        // T3 2050005 (43/43): two casts of the owner, seq 0 and 1
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, 0, s.buffs().castPos()), "gen(pet order " + sk + ": " + what + ", T3 form)");
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, 1, s.buffs().castPos()), "gen(pet order " + sk + " second cast, T3 form)");
    }

    /**
     * the pet casts a skill on the monsters around it (T3 2030103 L3 -> 2072001 L3 taunt buffs on 4 monsters, 2030141 ->
     * 2072002 damage): direct SrBuff = buff element on each target (a '도발' skill also turns them on the pet),
     * SrDamage = a hit.
     */
    private void petCast(Pet p, byte[] body, long skill64, long cast64) {
        long cast = cast64 & 0xffffffffL;
        int clvl = (int) Math.max(1, cast64 >>> 32);
        SkillData sd = s.data().skills();
        SkillHandlers.skillMp(s, body, "pet order");
        double now = now();
        double[] at = p.body.position(now);
        s.send("PdSkillCast", GameMessages.skillCast(p.inst, cast64, 0xff, new double[] {at[0] / 4, at[1] / 4, 0}),
                String.format("gen(pet 0x%08X casts %d L%d, T3 form)", p.inst, cast, clvl));
        double radius = sd.castRadius(cast, clvl);
        int max = sd.maxTargets(cast);
        List<LiveMonster> near = new ArrayList<>();
        for (LiveMonster m : s.zoneMonsters().values()) {
            double[] mp = m.position(now);
            if (m.hp > 0 && Math.hypot(mp[0] - at[0], mp[1] - at[1]) <= radius) {
                near.add(m);
            }
        }
        near.sort(Comparator.comparingDouble(m -> Math.hypot(m.position(now)[0] - at[0], m.position(now)[1] - at[1])));
        Long buff = sd.srBuff(cast, clvl);
        boolean taunt = buff != null && sd.text(cast).contains(TAUNT_TEXT);
        SkillData.DamageCoef dc = sd.damageCoef(cast, clvl);
        for (LiveMonster m : near.subList(0, Math.min(max, near.size()))) {
            if (buff != null) {
                s.send("PdStatArchive", StatArchive.buff(m.inst, s.player().nextBuffSerial(), buff, true, s.ctx().clock().tickMs()),
                        String.format("gen(pet skill %d buff %d on 0x%08X)", cast, buff, m.inst));
                s.monsters().debuff(m, buff, s.data().buffs().durationMs(buff));
                if (taunt) {
                    s.monsters().alert(m);
                    s.monsters().taunt(m, p.inst, () -> p.body.position(now()));
                }
            }
            if (dc != null) {
                strike(p, m, cast, clvl, dc.d());
            }
        }
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), new PacketReader(body, 4).u64(), s.nextHealSeq(), s.buffs().castPos()),
                "gen(pet order cast of the owner, T3 form)");
    }

    // ---- decoy --------------------------------------------------------------------------------------------------------

    /** PuCharUseSkill_Decoy [skill64][tick][-1][0][0]. */
    void decoy(byte[] body) {
        if (body.length < 12 || s.player().isDead()) {
            return;
        }
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        int lvl = (int) Math.max(1, skill64 >>> 32);
        Integer level = s.data().skills().decoyLevel(sk, lvl);
        double[] pp = s.playerPos();
        if (level == null || pp == null) {
            SkillHandlers.acknowledge(s, body, "Decoy");
            return;
        }
        long cd = s.data().skills().levelCooldownMs(sk, lvl);
        if (cd > 0) {
            s.send("PdStatArchive", StatArchive.cooldown(s.playerId(), sk, cd), "gen(skill " + sk + " cooldown " + cd + " ms)");
        }
        SkillHandlers.skillMp(s, body, "decoy");
        removeDecoy("replaced");
        long inst = nextInst();
        int hp = (int) Double.parseDouble(s.data().combat().presetRow(level).getOrDefault("maxHp", "1"));
        Decoy d = new Decoy(inst, level, new int[] {hp}, new double[] {Math.rint(pp[0]), Math.rint(pp[1])});
        decoy = d;
        s.send("PdDecoyAppear", GameMessages.decoyAppear(inst, level, hp, (int) d.pos()[0], (int) d.pos()[1]),
                String.format("gen(decoy 0x%08X L%d HP %d = preset maxHp, T3 form)", inst, level, hp));
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, s.nextHealSeq(), s.buffs().castPos()), "gen(decoy " + sk + " cast, T3 form)");
        for (LiveMonster m : new ArrayList<>(s.zoneMonsters().values())) {
            if (m.hp > 0 && m.engaged() && m.tauntInst == 0) {
                s.monsters().taunt(m, inst, d::pos);
            }
        }
        int gen = s.zoneGen();
        s.after(DECOY_LIFE_MS / 1000.0, () -> {
            if (s.atZone(gen) && decoy == d) {
                removeDecoy("10 s over");
            }
        });
    }

    private void removeDecoy(String why) {
        Decoy d = decoy;
        if (d == null) {
            return;
        }
        decoy = null;
        s.send("PcZoRemove", GameMessages.zoRemove(d.inst()), String.format("gen(decoy 0x%08X removed: %s, T3 form)", d.inst(), why));
        s.monsters().untaunt(d.inst());
    }

    // ---- monsters hitting a decoy / pet -------------------------------------------------------------------------------------

    /** level of a decoy / pet (the defender level of a monster hit), else the player's. */
    int levelOf(long inst) {
        if (decoy != null && decoy.inst() == inst) {
            return decoy.level();
        }
        if (pet != null && pet.inst == inst) {
            return pet.level;
        }
        return s.player().level();
    }

    /** a monster hit a decoy / pet: T3 hit record, removed at HP 0 (GUESS for the pet). */
    void damaged(long inst, int dmg, boolean miss, long attacker, long skill, int lvl) {
        int hp;
        if (decoy != null && decoy.inst() == inst) {
            decoy.hp()[0] = Math.max(0, decoy.hp()[0] - dmg);
            hp = decoy.hp()[0];
        } else if (pet != null && pet.inst == inst) {
            pet.hp = Math.max(0, pet.hp - dmg);
            hp = pet.hp;
        } else {
            s.monsters().untaunt(inst);
            return;
        }
        s.send("PdStatArchive", StatArchive.hitT3(inst, hp, dmg, miss, attacker, skill, lvl),
                String.format("gen(monster 0x%08X %s 0x%08X -%d -> HP %d, T3 form)", attacker, miss ? "missed" : "hit", inst, dmg, hp));
        if (hp == 0) {
            if (decoy != null && decoy.inst() == inst) {
                removeDecoy("HP 0");
            } else {
                dismiss("HP 0");
            }
        }
    }
}
