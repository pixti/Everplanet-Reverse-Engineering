package dev.everplanet.server.game;

import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.StatArchive;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The player's HP / MP: damage, field death, revive amounts, natural recovery, periodic ticks, level-up refill and the
 * client's own stat report (Python reference ep_server.Conn: _player_damage, _player_death, _regen_loop, _start_ticks,
 * on_PuLeaveLog_LevelInfo; analysis/world/features/field-death.md).
 *
 * <pre>
 * death (T1 2/2, this order): durability event [3][-20] -> HP 0 archive -> PdOpenRebirthDlg [0]; 0.5 s later every
 *       engaged monster leashes home. Field deaths cost no EXP (T1 2/2). The client takes the 20 % durability itself;
 *       the server mirrors the same arithmetic in its records.
 * recovery (T1 40 ticks): every 30 s out of combat, HP + round(max x 0.035), MP + round(max x 0.025), capped.
 * </pre>
 */
public final class Vitals {

    public static final double REGEN_S = 30.0;
    public static final double HP_RECOVER = 0.035;
    public static final double MP_RECOVER = 0.025;
    private static final double REVIVE_LEASH_DELAY = 0.5;
    private static final Pattern LNFO = Pattern.compile("<LNFO ([^/]*)/>");
    private static final Pattern ATTR = Pattern.compile("(\\w+)='([^']*)'");

    private final GameSession s;

    Vitals(GameSession s) {
        this.s = s;
    }

    private PlayerCharacter pc() {
        return s.player();
    }

    public Progression.MaxHpMp statMax() {
        return pc().statMax(s.data().progression());
    }

    /** adds HP / MP up to the maximum; returns {hp, mp}. */
    public int[] restore(int hp, int mp) {
        Progression.MaxHpMp m = statMax();
        PlayerCharacter c = pc();
        synchronized (c) {
            if (hp != 0) {
                int cap = m.hp() != null ? m.hp() : c.hp() + hp;
                c.setHp(Math.max(0, Math.min(cap, c.hp() + hp)));
            }
            if (mp != 0) {
                int cap = m.mp() != null ? m.mp() : c.mp() + mp;
                c.setMp(Math.max(0, Math.min(cap, c.mp() + mp)));
            }
            return new int[] {c.hp(), c.mp()};
        }
    }

    /** HP / MP after a revive and where they come from. */
    public record Revive(int hp, int mp, String how) {
    }

    /** the last client-reported maximum (T1 revive = 100 %), else the login values. */
    public Revive reviveHpMp() {
        Progression.MaxHpMp m = statMax();
        if (m.hp() != null && m.mp() != null && m.hp() > 0 && m.mp() > 0) {
            return new Revive(m.hp(), m.mp(), "max = " + m.how());
        }
        PlayerCharacter c = pc();
        return new Revive(Math.max(c.loginHp(), c.hp()), Math.max(c.loginMp(), c.mp()), "max UNKNOWN (" + m.how() + ") -> login HP / MP");
    }

    /**
     * the one place the player's HP goes down (monster hits, area debuffs, tests). {@code archive} builds the
     * PdStatArchive for the new HP (monster hit: HP + damage record), default the HP-only form. HP 0 -> field death.
     */
    public boolean damage(int amount, String cause, IntFunction<byte[]> archive) {
        PlayerCharacter c = pc();
        int before;
        int now;
        synchronized (c) {
            if (c.isDead()) {
                s.log("damage " + amount + " (" + cause + ") ignored: player is dead");
                return false;
            }
            before = c.hp();
            now = Math.max(0, before - Math.max(0, amount));
            c.setHp(now);
        }
        IntFunction<byte[]> build = archive != null ? archive : hp -> StatArchive.hpMp(s.playerId(), hp, null, null);
        if (now > 0) {
            s.send("PdStatArchive", build.apply(now), "gen(player HP " + before + " -> " + now + ", " + cause + ")");
            return true;
        }
        death(cause, before, archive != null ? archive.apply(0) : null);
        return true;
    }

    private void death(String cause, int hpBefore, byte[] hp0Archive) {
        PlayerCharacter c = pc();
        long pid = s.playerId();
        Long m = s.curMap() != null ? s.curMap() : (c.savedMap() == null ? null : c.savedMap().longValue());
        double[] pos = c.savedPos();
        int pct = (int) s.data().items().durabilityConst("durabilityLossDeathPenalty");
        if (pct == 0) {
            pct = 20;
        }
        boolean tower = s.towers().inTower();         // 'noPenaltyInTowerDungeon' (WORK.md 4.108)
        if (tower) {
            pct = 0;
            s.towers().onDeath();
        }
        List<Inventory.DurabilityChange> changes = c.inventory().deathPenalty(pct);
        CharacterSave.Death d = new CharacterSave.Death();
        d.map = m == null ? null : m.intValue();
        d.pos = pos == null ? null : Arrays.stream(pos).boxed().toList();
        d.cause = cause;
        d.t = GameSession.wallNow();
        c.setDeath(d);
        if (!tower) {
            s.send("PdStatArchive", StatArchive.durabilityEvent(pid, StatArchive.DUR_EVENT_DEATH, -pct),
                    "gen(death durability event [3][-" + pct + "]: the client takes " + pct + " % itself)");
        }
        s.send("PdStatArchive", hp0Archive != null ? hp0Archive : StatArchive.hpMp(pid, 0, null, null),
                "gen(player HP " + hpBefore + " -> 0, " + cause + ")");
        if (hp0Archive != null) {        // a hit record may be queued by the client: make HP 0 immediate
            s.send("PdStatArchive", StatArchive.hpMp(pid, 0, null, null), "gen(HP 0 sync, localhost addition)");
        }
        s.send("PdOpenRebirthDlg", GameMessages.openRebirthDialog(0), "gen(revive window, field death: EXP lost 0)");
        s.guardians().ownerDied();
        List<String> ch = new ArrayList<>();
        changes.forEach(x -> ch.add(String.format("slot %d %d %d->%d/%d", x.slot(), x.item(), x.before(), x.after(), x.max())));
        s.log(String.format("[DEATH] kind=field cause=%s map=%s position=%s hp_before=%d mp=%d exp=L%d %d (no EXP penalty, T1 2/2) durability_changes=%s",
                cause, m, pos == null ? "UNKNOWN" : String.format("(%.2f, %.2f, %.2f)", pos[0], pos[1], pos[2]), hpBefore, c.mp(),
                c.level(), c.exp(), ch.isEmpty() ? "none" : String.join(", ", ch)));
        List<LiveMonster> engaged = s.zoneMonsters().values().stream().filter(LiveMonster::engaged).toList();
        if (!engaged.isEmpty()) {
            int gen = s.zoneGen();
            s.after(REVIVE_LEASH_DELAY, () -> {
                if (s.atZone(gen)) {
                    engaged.stream().filter(mon -> mon.engaged() && mon.alive()).forEach(mon -> s.monsters().leash(mon));
                }
            });
        }
        s.mark("PLAYER_DEATH");
        s.save("player death");
    }

    /**
     * the server holds the player dead but the client still acts (a dead T1 client sends only PuLeaveLog_Position): tell
     * it again (HP 0 + revive window), at most every 5 s.
     */
    public void deadDesync(String what) {
        double now = GameSession.now();
        if (now - s.desyncAt() < 5.0) {
            return;
        }
        s.setDesyncAt(now);
        s.log("[DEATH] DESYNC: server dead, client sent " + what + " -> HP 0 + revive window again");
        s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), 0, null, null), "gen(death resync HP 0)");
        s.send("PdOpenRebirthDlg", GameMessages.openRebirthDialog(0), "gen(death resync revive window)");
    }

    /** a level-up fills HP / MP to the new maximum (T1 L9 t 6365.4). */
    public void levelUpRefill(String why) {
        Progression.MaxHpMp m = statMax();
        if (m.hp() == null || pc().isDead()) {
            return;
        }
        pc().setHpMp(m.hp(), m.mp());
        s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), m.hp(), m.mp(), null),
                String.format("gen(level-up refill L%d HP %d MP %d, %s; %s)", pc().level(), m.hp(), m.mp(), m.how(), why));
        freeSkills();
    }

    /** JobClassDb skills that cost 0 points and the new level reaches (T3 form; see JobSkills). */
    void freeSkills() {
        var pc = pc();
        for (long sk : s.data().jobSkills().freeUpTo(pc.job(), pc.level())) {
            if (pc.skillLevel(sk) == 0) {
                pc.setSkillLevel(sk, 1);
                s.send("PdChangeLevel", GameMessages.skillLearned(sk, 1), "gen(free skill " + sk + " at L" + pc.level() + ", T3 form)");
                s.send("PdHaveLearnedSkill", GameMessages.haveLearnedSkill(sk), "gen(skill learned notice)");
            }
        }
    }

    /** sends the server HP again (the K client applies a hit record only when it plays the monster's attack). */
    public void hpSync(String why) {
        if (s.closed() || pc().isDead()) {
            return;
        }
        s.quiet("PdStatArchive", StatArchive.hpMp(s.playerId(), pc().hp(), null, null));
    }

    /**
     * 'revive nearby' uses: stat archive bit 97 (mask byte 12 0x02) u8 (T1 reader 0x975d29, K apply 0x5760b1).
     * GameConstDb baseMaxRebirthCount 5, + refilledRebirthCount 2 a local day (PlayerCharacter.refreshRebirthUses). Without
     * it the K client had 0 and refused the 'here' button. A day's refill of the travel receiver uses goes too (byte 11 0x80, T1 form).
     */
    public void sendRebirthUses(String why) {
        PlayerCharacter c = pc();
        boolean warp = c.refreshRebirthUses(java.time.LocalDate.now().toString());
        s.send("PdChangeLevel", StatArchive.changeLevelField(12, 0x02, new byte[] {(byte) Math.max(0, c.rebirthUses())}),
                "gen(revive-nearby uses " + c.rebirthUses() + ", bit 97, " + why + ")");
        if (warp) {
            s.send("PdChangeLevel", StatArchive.changeLevelField(11, 0x80, new byte[] {(byte) Math.max(0, c.waypointUses())}),
                    "gen(travel receiver uses refilled -> " + c.waypointUses() + ", T1 form)");
        }
    }

    /** natural recovery every 30 s out of combat (T1 40 ticks). */
    public void startRegen() {
        s.every(REGEN_S, () -> {
            PlayerCharacter c = pc();
            if (c.isDead() || s.monsters().combatOn()) {
                return;
            }
            Progression.MaxHpMp m = statMax();
            if (m.hp() == null || (c.hp() >= m.hp() && c.mp() >= (m.mp() == null ? 0 : m.mp()))) {
                return;
            }
            int hp0 = c.hp();
            int mp0 = c.mp();
            synchronized (c) {
                c.setHp(Math.min(m.hp(), c.hp() + (int) Math.rint(m.hp() * HP_RECOVER)));
                if (m.mp() != null) {
                    c.setMp(Math.min(m.mp(), c.mp() + (int) Math.rint(m.mp() * MP_RECOVER)));
                }
            }
            s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), c.hp(), c.mp(), null),
                    String.format("gen(recovery tick HP %d->%d/%d MP %d->%d/%s)", hp0, c.hp(), m.hp(), mp0, c.mp(), m.mp()));
        });
    }

    /**
     * periodic HP / MP change (heal over time, food 3 s ticks). Stops on death or when {@code alive} turns false;
     * a map change does NOT stop it (buffs stay). A negative HP tick goes through {@link #damage}.
     */
    public void startTicks(String stat, int perTick, long ticks, double interval, String why, BooleanSupplier alive) {
        startTicks(stat, perTick, ticks, interval, why, alive, null);
    }

    /**
     * ... with the skill of the food / potion: each healing tick also sends the T3 heal result record with the amount
     * actually gained after the maximum (T3 #28 '음식·음료 회복 수치 미표기': the K '+N' needs it, the potion path already had it).
     */
    public void startTicks(String stat, int perTick, long ticks, double interval, String why, BooleanSupplier alive, Long skill64) {
        tick(stat, perTick, 1, ticks, interval, why, alive, skill64);
    }

    private void tick(String stat, int perTick, long k, long ticks, double interval, String why, BooleanSupplier alive, Long skill64) {
        if (k > ticks) {
            return;
        }
        s.after(interval, () -> {
            if (s.closed() || pc().isDead() || (alive != null && !alive.getAsBoolean())) {
                return;
            }
            if (stat.equals("hp") && perTick < 0) {
                damage(-perTick, why, null);
            } else {
                boolean hp = stat.equals("hp");
                int before = hp ? pc().hp() : pc().mp();
                int[] r = restore(hp ? perTick : 0, hp ? 0 : perTick);
                int gained = (hp ? r[0] : r[1]) - before;
                if (skill64 != null && gained > 0 && s.options().healRecord()) {
                    long pid = s.playerId();
                    s.quiet("PdStatArchive", StatArchive.healRecord(pid, before, hp, gained, pid, s.nextHealSeq(), skill64));
                }
                s.quiet("PdStatArchive", StatArchive.hpMp(s.playerId(), hp ? r[0] : null, hp ? null : r[1], null));
            }
            tick(stat, perTick, k + 1, ticks, interval, why, alive, skill64);
        });
    }

    /**
     * PuLeaveLog_LevelInfo: the client's stat report (UTF-16 {@code <LNFO l=.. mhp=.. mmp=.. pdef=.. .../>}). Kept: the
     * maxima (revive HP / MP), pdef / pdod / pbc / pdcb / pmd (hit formula inputs), the
     * attributes ({@link Attributes}). HP above the client's max is clipped
     * and sent (the server formula has no equipment / buffs). No answer (T1 sends none).
     */
    public void onLevelInfo(byte[] body) {
        String text = new String(body, 4, body.length - 4, java.nio.charset.StandardCharsets.UTF_16LE);
        Matcher m = LNFO.matcher(text);
        Map<String, String> d = new HashMap<>();
        if (m.find()) {
            Matcher a = ATTR.matcher(m.group(1));
            while (a.find()) {
                d.put(a.group(1), a.group(2));
            }
        }
        int mhp;
        int mmp;
        try {
            mhp = Integer.parseInt(d.get("mhp"));
            mmp = Integer.parseInt(d.get("mmp"));
        } catch (NumberFormatException | NullPointerException e) {
            s.log("PuLeaveLog_LevelInfo without mhp / mmp");
            return;
        }
        PlayerCharacter c = pc();
        int level;
        try {
            level = Integer.parseInt(d.get("l"));
        } catch (NumberFormatException | NullPointerException e) {
            level = c.level();
        }
        if (!Objects.equals(c.reportedMaxHp(), mhp) || !Objects.equals(c.reportedMaxMp(), mmp)) {
            s.log(String.format("[STATE] client LevelInfo L%s: max HP %s -> %d, max MP %s -> %d (current HP %d MP %d)",
                    d.get("l"), c.reportedMaxHp(), mhp, c.reportedMaxMp(), mmp, c.hp(), c.mp()));
        }
        c.setReportedMax(mhp, mmp, level);
        if (!c.isDead() && (c.hp() > mhp || c.mp() > mmp)) {
            int hp0 = c.hp();
            int mp0 = c.mp();
            c.setHpMp(Math.min(hp0, mhp), Math.min(mp0, mmp));
            s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), c.hp(), c.mp(), null),
                    String.format("gen(HP/MP %d/%d clipped to the client max %d/%d)", hp0, mp0, mhp, mmp));
        }
        try {
            c.setPdef(Integer.parseInt(d.get("pdef")));
        } catch (NumberFormatException | NullPointerException ignored) {
            // not reported: keep the last value
        }
        for (String k : Attributes.CODES.keySet()) {
            try {
                Attributes.reported(s, k, level, Integer.parseInt(d.get(k)));
            } catch (NumberFormatException ignored) {
                // not reported
            }
        }
        for (String k : List.of("pdod", "pbc", "pdcb", "pmd")) {
            try {
                c.setCombatStat(k, Double.parseDouble(d.get(k)));
            } catch (NumberFormatException | NullPointerException ignored) {
                // not reported
            }
        }
    }
}
