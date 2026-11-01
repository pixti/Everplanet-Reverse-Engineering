package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.character.QuestLog;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.monster.MonsterCatalog;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.quest.QuestData;

import java.util.ArrayList;
import java.util.List;

/**
 * Kill rewards, ground items and item missions (Python reference ep_server.Conn: _on_kill, _ground_timers, on_PqItemGet,
 * _item_missions, _mission_full, _durability_loss).
 *
 * <pre>
 * kill order (as captured): PdIntelChangeState(dead), PdItemSpawn(s), PdQuestUpdateMission, PdChangeLevel
 * drops    Monster Catalog normal drops (rate /2^20) + quest drops while the quest needs the item
 * money    LevelDb ev x 0.4 with chance 0.7; veteran / chief always drop, x moneyModRate (2 / 4)
 * EXP      2 x mobs(monster L, player L) x xpModRate of the rank
 * ground   owner -> anyone after 120 s (T1 111-156 s, 13/13), removed after 180 s (T1 180.1-180.9 s, 17/17)
 * pickup   PqItemGet [inst] -> PcZoRemove, PdStatArchive (entry), PrItemGet (T1-1 x13)
 * </pre>
 */
public final class Loot {

    public static final int[] DUR_ARMOR_SLOTS = {7, 8, 9, 10, 11, 12, 17};
    private static final double GROUND_OWNER_S = 120.0;
    private static final double GROUND_LIFE_S = 180.0;

    private final GameSession s;

    Loot(GameSession s) {
        this.s = s;
    }

    private PlayerCharacter pc() {
        return s.player();
    }

    public void onKill(LiveMonster m) {
        AchievementHandlers.count(s, AchievementHandlers.HUNT, m.monsterId, 1, false);
        PlayerCharacter c = pc();
        long pid = s.playerId();
        int lvl = m.level <= 0 ? 1 : m.level;
        int x = (int) m.pos[0];
        int y = (int) m.pos[1];
        if (s.options().drops()) {
            MonsterCatalog cat = s.data().monsters();
            List<Long> items = new ArrayList<>();
            // buffs: itemDropRateBonus (행운의 부적 '2배' = 1.0) on every drop, cardDropRate on monster cards (ItemClass 115)
            double itemBonus = 1 + s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_ITEM_DROP);
            double cardBonus = s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_CARD_DROP);
            for (MonsterCatalog.Drop d : cat.drops(m.monsterId)) {
                Integer cls = s.data().items().itemClass(d.item());
                double k = itemBonus + (cls != null && cls == 115 ? cardBonus : 0);
                if (s.rng().nextDouble() < d.rate() * k) {
                    items.add(d.item());
                }
            }
            for (MonsterCatalog.QuestDrop q : cat.questDrops(m.monsterId)) {
                if (c.quests().isActive(q.quest()) && !missionFull(q.quest(), q.item()) && s.rng().nextDouble() < q.rate()) {
                    items.add(q.item());
                }
            }
            for (long it : items) {
                long inst = s.ctx().newItemInstance();
                s.ground().put(inst, new GameSession.GroundItem(it, 1, 0));
                s.send("PdItemSpawn", GameMessages.itemSpawn(inst, it, 0, pid, x, y, 293), String.format("gen(drop %d at %d,%d from 0x%08X)", it, x, y, m.inst));
                groundTimers(inst);
            }
            worldDrops(m, lvl, x, y);
            funEventDrops(m, x, y);
            // monster cards (MonsterCardTable dropPb, gold with goldPb; not in the maps of MonsterCardSetup dropDisabledMapId)
            Long cm = s.curMap();
            var cms = cm == null ? null : s.services().world().map(cm);
            Long card = s.data().monsterCards().roll(m.monsterId, cms == null ? null : cms.key(), cardBonus, s.rng());
            if (card != null) {
                long inst = s.ctx().newItemInstance();
                s.ground().put(inst, new GameSession.GroundItem(card, 1, 0));
                s.send("PdItemSpawn", GameMessages.itemSpawn(inst, card, 0, pid, x, y, 293), String.format("gen(monster card %d from 0x%08X)", card, m.inst));
                groundTimers(inst);
            }
            for (long it : s.data().starDrops().roll(mapGroup(), lvl, s.rng())) {          // GameConstDb_StarDrop planet drops
                long inst = s.ctx().newItemInstance();
                s.ground().put(inst, new GameSession.GroundItem(it, 1, 0));
                s.send("PdItemSpawn", GameMessages.itemSpawn(inst, it, 0, pid, x, y, 293), String.format("gen(planet drop %d from 0x%08X)", it, m.inst));
                groundTimers(inst);
            }
            int rank = m.rank();
            CombatData combat = s.data().combat();
            Progression pg = s.data().progression();
            long money = CombatData.isSpecialRank(rank) ? pg.moneyAmount(lvl) : pg.moneyDrop(lvl, s.rng());
            money = (long) (money * combat.rankMod("money", rank) * s.dungeons().mod("money")
                    * (1 + s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_MARBLE_DROP)));
            // 행운의 보상 (GameConstDb LuckyRewardTable): normal 0.2 % / veteran 0.3 % / chief 0.4 % (bosses 0) - the
            // monster's money x modrateMoney 50 (T3 notice '행운의 보상(드물게 마블 50배)'); one pile, the fountain drop look
            // (dropAniType 2, Fx/Etc/coinBlast) is not reproduced (UNKNOWN packet)
            double luck = rank == 2 ? 0.003 : rank == 3 ? 0.004 : rank < 2 ? 0.002 : 0;      // rank 2 veteran, 3 chief, 4 / 5 bosses
            if (luck > 0 && s.rng().nextDouble() < luck) {
                long lucky = (money > 0 ? money : (long) (pg.moneyAmount(lvl) * combat.rankMod("money", rank))) * 50;
                s.log("lucky reward: money " + money + " -> " + lucky + " (x50)");
                money = lucky;
            }
            if (money > 0) {
                long inst = s.ctx().newItemInstance();
                s.ground().put(inst, new GameSession.GroundItem(0, 0, money));
                s.send("PdItemSpawn", GameMessages.itemSpawn(inst, 0, money, pid, x, y, 293), "gen(drop money " + money + ", monster L" + lvl + ")");
                groundTimers(inst);
            }
        }
        QuestLog ql = c.quests();
        QuestData qd = s.services().quests();
        for (long q : ql.activeIds()) {
            List<QuestData.Mission> ms = qd.missions(q);
            for (int i = 0; i < ms.size(); i++) {
                QuestData.Mission mi = ms.get(i);
                // kind 0 = kill this monster; kind 1 = kill any monster inside map <target> (T1 quest 3556, 2026-10-04)
                boolean hit = (mi.kind() == 0 && mi.target() == m.monsterId) || (mi.kind() == 1 && s.curMap() != null && mi.target() == s.curMap());
                int cnt = ql.count(q, i);
                if (hit && cnt >= 0 && cnt < mi.count()) {
                    ql.setCount(q, i, cnt + 1);
                    s.send("PdQuestUpdateMission", GameMessages.questUpdateMission(q, i, cnt, cnt + 1),
                            String.format("gen(quest %d %s mission %d/%d)", q, mi.kind() == 0 ? "kill" : "map-kill", cnt + 1, mi.count()));
                }
            }
        }
        s.dungeons().onKill(m.monsterId);
        s.towers().onKill(m);
        if (!s.options().killExp()) {
            s.log(String.format("monster 0x%08X (%d) dead (EXP off)", m.inst, m.monsterId));
            return;
        }
        long[] xp = Progression.mobXp(lvl, c.level());
        // the dungeon difficulty rate is in the base too (T1 i1 / i2: base 340 = 2 x 170, gained 680)
        double xm = s.data().combat().rankMod("xp", m.rank()) * s.dungeons().mod("xp") * (1 + s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_XP_BONUS)
                + s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_XP_BONUS_EVENT) + s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_XP_BONUS_COUPLE));
        long gained = (long) (xp[0] * xm);
        long base = (long) (xp[1] * xm);
        if (c.vitality() <= 0) {        // no vitality: the basic EXP only, no '기력 +N' part (LIKELY - vitalityZeroToolTip)
            gained = base;
            base = 0;
        }
        Progression.XpResult r;
        int sp;
        synchronized (c) {
            if (s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_VITALITY_FREE) <= 0) {     // '기력 소모 없음' buffs
                c.useVitality(Progression.vitalityCost(gained, c.level()));
            }
            r = s.data().progression().addXp(c.level(), c.exp(), gained);
            c.setProgress(r.level(), r.exp());
            sp = c.usedSkillPoints();
        }
        s.pets().ownerXp(gained);
        if (r.levelsGained() > 0) {
            s.send("PdChangeLevel", StatArchive.changeLevel(r.exp(), c.vitality(), gained, base, r.level(), sp),
                    String.format("gen(kill EXP +%d (base %d, monster L%d) -> LEVEL UP L%d, exp %d/%s, SP %d)", gained, base, lvl, r.level(), r.exp(),
                            s.data().progression().needXp(r.level()), sp));
            s.mark("LEVEL_UP");
            s.vitals().levelUpRefill("kill");
        } else {
            s.send("PdChangeLevel", StatArchive.changeLevel(r.exp(), c.vitality(), gained, base, null, null),
                    String.format("gen(kill EXP +%d (base %d, monster L%d vs L%d) -> %d/%s)", gained, base, lvl, r.level(), r.exp(),
                            s.data().progression().needXp(r.level())));
        }
    }

    /**
     * true when the quest's item mission for {@code item} already has enough IN THE BAGS (ground items do not count:
     * T1-1 quest 21 kept dropping until 3 were in the bag).
     */
    public boolean missionFull(long quest, long item) {
        int need = 0;
        for (QuestData.Mission m : s.services().quests().missions(quest)) {
            if (m.kind() == 2 && m.target() == item) {
                need = Math.max(need, m.count());
            }
        }
        return need > 0 && pc().inventory().countOf(item) >= need;
    }

    /**
     * an item came into the bags (pickup, purchase, rewards, scripts, production): the quest item missions and the
     * achievement kinds 3 itemCollect [item] / 4 itemClassCollect [ItemClass] (K mission type table 0xe653d0, T3 #47 '구슬동자':
     * acquisitions counted apart from the uses).
     */
    public void acquired(long item) {
        itemMissions(item);
        AchievementHandlers.count(s, AchievementHandlers.ITEM_COLLECT, item, 1, false);
        Integer cls = s.data().items().itemClass(item);
        if (cls != null) {
            AchievementHandlers.count(s, AchievementHandlers.ITEM_CLASS_COLLECT, cls, 1, false);
        }
    }

    /** item missions follow the bag count of the item. */
    public void itemMissions(long item) {
        QuestLog ql = pc().quests();
        for (long q : ql.activeIds()) {
            List<QuestData.Mission> ms = s.services().quests().missions(q);
            for (int i = 0; i < ms.size(); i++) {
                QuestData.Mission mi = ms.get(i);
                int cnt = ql.count(q, i);
                if (mi.kind() == 2 && mi.target() == item && cnt >= 0) {
                    int now = Math.min(mi.count(), pc().inventory().countOf(item));
                    if (now != cnt) {
                        s.send("PdQuestUpdateMission", GameMessages.questUpdateMission(q, i, cnt, now),
                                String.format("gen(quest %d item mission %d/%d)", q, now, mi.count()));
                        ql.setCount(q, i, now);
                    }
                }
            }
        }
    }

    /** a ground item becomes free for anyone after 120 s and disappears after 180 s. */
    public void groundTimers(long inst) {
        int gen = s.zoneGen();
        s.after(GROUND_OWNER_S, () -> {
            if (s.atZone(gen) && s.ground().containsKey(inst)) {
                s.send("PdItemOwnershipChange", GameMessages.itemOwnershipChange(inst), String.format("gen(ground 0x%08X: anyone may pick it up)", inst));
            }
        });
        s.after(GROUND_LIFE_S, () -> {
            if (s.atZone(gen) && s.ground().remove(inst) != null) {
                s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(ground 0x%08X expired after %.0f s)", inst, GROUND_LIFE_S));
            }
        });
    }

    /** a ground item with its own record (a world drop preset) into the first free slot of its bag. */
    private static Inventory.AddResult recordAdd(Inventory inv, GameSession.GroundItem g) {
        Integer slot = inv.putFirstFree(g.item(), g.count(), g.record());
        return slot == null ? new Inventory.AddResult(List.of(), 0)
                : new Inventory.AddResult(List.of(dev.everplanet.server.item.InventoryEntry.setRecord(slot, g.record())), g.count());
    }

    /**
     * the world drop of a kill (WorldDropData): count by the dungeon difficulty (0 field) and rank, each item from the map
     * group's table (the field map's nN, a dungeon's entrance group) around the monster level. Bosses (rank 4 / 5) roll none.
     */
    private void worldDrops(dev.everplanet.server.monster.LiveMonster m, int lvl, int x, int y) {
        int rank = m.rank();
        String rk = rank == 2 ? "veteran" : rank == 3 ? "chief" : rank < 2 ? "normal" : null;
        String group = mapGroup();
        if (rk == null || group == null) {
            return;
        }
        var wd = s.data().worldDrops();
        int n = wd.count(s.dungeons().difficulty(), rk, s.rng());
        String type = "rank" + Character.toUpperCase(rk.charAt(0)) + rk.substring(1);
        for (int k = 0; k < n; k++) {
            var d = wd.pick(group, type, lvl, s.rng());
            if (d == null) {
                continue;
            }
            int max = s.data().items().maxDurability(d.item());
            byte[] rec = d.preset() != null && max > 0 ? dev.everplanet.server.item.ItemRecord.createWithPreset(d.item(), d.preset(), max) : null;
            long inst = s.ctx().newItemInstance();
            s.ground().put(inst, new GameSession.GroundItem(d.item(), 1, 0, rec));
            s.send("PdItemSpawn", GameMessages.itemSpawn(inst, d.item(), 0, s.playerId(), x, y, 293),
                    String.format("gen(world drop %d%s from 0x%08X, group %s %s)", d.item(), d.preset() != null ? " preset " + d.preset() : "", m.inst, group, type));
            groundTimers(inst);
        }
    }

    /**
     * the always-on fun event drops (FunEventTableLocal ItemDrop: 비린내 훈장 206040070 / 71 at 0.0001, 봄의 물약 203056001
     * at P41 = 41 / 2^20): they are DungeonReward entries, so they roll on kills inside an instance dungeon (GUESS: the
     * dungeon reward of the live server was not captured). WORK.md 4.106.
     */
    private void funEventDrops(dev.everplanet.server.monster.LiveMonster m, int x, int y) {
        Long cm = s.curMap();
        var ms = cm == null ? null : s.services().world().map(cm);
        if (ms == null || ms.key() == null || !ms.key().startsWith("i")) {
            return;
        }
        for (var d : s.services().world().data().funEvents().drops()) {
            if (s.rng().nextDouble() < d.pb()) {
                long inst = s.ctx().newItemInstance();
                s.ground().put(inst, new GameSession.GroundItem(d.item(), 1, 0));
                s.send("PdItemSpawn", GameMessages.itemSpawn(inst, d.item(), 0, s.playerId(), x, y, 293),
                        String.format("gen(fun event drop %d from 0x%08X, %s)", d.item(), m.inst, d.event()));
                groundTimers(inst);
            }
        }
    }

    /** the map group of the current map (MapDb key 'nN:..'; a dungeon: its entrance map's group), or null. */
    private String mapGroup() {
        Long cm = s.curMap();
        var ms = cm == null ? null : s.services().world().map(cm);
        String key = ms == null ? null : ms.key();
        if (key != null && key.startsWith("i")) {
            var run = s.dungeons().run();
            String entrance = run == null ? null : s.services().dungeons().entrance(run.id);
            key = entrance;
        }
        if (key == null || !key.startsWith("n")) {
            return null;
        }
        int c = key.indexOf(':');
        return c > 0 ? key.substring(0, c) : key;
    }

    /** a dropped item / money on the ground at a position (reactor / breakable drops). */
    public void drop(long item, long money, int x, int y, long t) {
        long inst = s.ctx().newItemInstance();
        s.ground().put(inst, new GameSession.GroundItem(item, item != 0 ? 1 : 0, money));
        s.send("PdItemSpawn", GameMessages.itemSpawn(inst, item, money, s.playerId(), x, y, t), "gen(" + (item != 0 ? "drop " + item : "money " + money) + ")");
        groundTimers(inst);
    }

    /** PqItemGet [u32 inst]. */
    public void pickUp(long inst) {
        GameSession.GroundItem g = s.ground().remove(inst);
        if (g == null) {
            s.send("PrItemGet", GameMessages.prItemGet(ResultCodes.CANNOT_ACQUIRE_ITEM, s.playerId(), 0, 0),
                    String.format("gen(PqItemGet 0x%08X: no such item on the ground - refused 174)", inst));
            return;
        }
        long pid = s.playerId();
        Inventory inv = pc().inventory();
        if (g.money() != 0) {
            s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(pickup 0x%08X)", inst));
            s.send("PdStatArchive", StatArchive.inventory(pid, List.of(inv.moneyDelta(g.money()))), "gen(money +" + g.money() + ")");
            s.send("PrItemGet", GameMessages.prItemGet(pid, 0, g.money()), "gen(pickup money " + g.money() + ")");
        } else {
            Inventory.AddResult r = g.record() != null ? recordAdd(inv, g) : inv.add(g.item(), g.count());
            if (r.added() == 0) {
                s.ground().put(inst, g);
                int code = ResultCodes.invenFull(inv.bagFor(g.item()));
                s.send("PrItemGet", GameMessages.prItemGet(code, pid, g.item(), 0), String.format("gen(PqItemGet 0x%08X: bag for %d full - refused %d)", inst, g.item(), code));
                return;
            }
            s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(pickup 0x%08X)", inst));
            s.send("PdStatArchive", StatArchive.inventory(pid, r.entries()), "gen(item " + g.item() + " -> bag)");
            s.send("PrItemGet", GameMessages.prItemGet(pid, g.item(), 0), "gen(pickup item " + g.item() + ")");
            acquired(g.item());
        }
        s.mark("ITEM_GET");
    }

    /**
     * durability wear (--durability-loss gameconst, LIKELY by name, item choice UNKNOWN): each roll of the GameConstDb
     * chance takes 1 from a slot (answered player hit -> mainHand). T2 sent kind 7 entries in a PdStatArchive.
     */
    public void durabilityLoss(String chanceKey, int[] slots, String why) {
        if (!s.options().durabilityLoss()) {
            return;
        }
        double p = s.data().items().durabilityConst(chanceKey) * s.options().durabilityLossScale();
        List<byte[]> ents = new ArrayList<>();
        for (int slot : slots) {
            if (s.rng().nextDouble() < p) {
                byte[] e = pc().inventory().wear(slot, 1);
                if (e != null) {
                    ents.add(e);
                }
            }
        }
        if (!ents.isEmpty()) {
            s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), String.format("gen(durability -1 %s, p=%.4f)", why, p));
        }
    }
}
