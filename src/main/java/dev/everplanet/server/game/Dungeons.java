package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.dungeon.DungeonData;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemExpiry;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.world.MapIds;
import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.Navigation;
import dev.everplanet.server.world.Spawns;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Instance dungeon runs (Python reference ep_server.Conn dungeon part + dungeon.py; analysis/world/features/dungeon.md).
 * Every entry creates a fresh instance of the dungeon map. Object instances 0x70N00000 | slot, exit portal 0x70000E38.
 */
public final class Dungeons {

    /** the current run: dungeon id, map, layer, mission counts, cleared, the field map it was entered from. */
    static final class Run {
        long map;
        final long id;
        int layer;
        final Map<Integer, Integer> counts = new HashMap<>();
        boolean cleared;
        final Long origin;
        /** the chosen difficulty (DunNormalTable EachDifficultyData 1..4). */
        int difficulty = 1;
        /** the clear chest was opened (one reward a run). */
        boolean rewarded;

        Run(long map, long id, int layer, Long origin) {
            this.map = map;
            this.id = id;
            this.layer = layer;
            this.origin = origin;
        }
    }

    private final GameSession s;
    private Run run;
    private Long exitInst;
    private boolean reviveDebuff;

    Dungeons(GameSession s) {
        this.s = s;
    }

    Run run() {
        return run;
    }

    void markRevive() {
        reviveDebuff = true;
    }

    void leaveRun() {
        keepLeft();
        exitInst = null;
    }

    /** the instance the player left, kept for a while (PrQueryDungeonStatus 'an instance exists', PuEnterDungeon flag 0 goes back). */
    private Run left;
    private long leftAt;
    /** how long a left instance stays (GUESS: T1 answered 120550 after leaving, T3 counts 17 .. 50 s; T3 deletes empty ones after 10 min). */
    static final long KEEP_MS = 300_000;

    private void keepLeft() {
        if (run != null) {
            left = run;
            leftAt = System.currentTimeMillis();
        }
        run = null;
    }

    /** PqResetIndun: the left instance is dropped (the next entry makes a new one). */
    void forgetLeft() {
        left = null;
    }

    private Run leftFor(long dungeon) {
        return left != null && left.id == dungeon && System.currentTimeMillis() - leftAt < KEEP_MS ? left : null;
    }

    /**
     * PrQueryDungeonStatus [dungeon][a][b]: none = [N][0][0] (T1 first visit 3/3); a left instance = [N][0x10000 | its difficulty]
     * [ms it still lasts] (T3 [61][0x10001 .. 0x10003], [37][0x10004]: the low half follows the difficulty; T1 [2][0x11D80][120550] -
     * the meaning of T1's low half and of the last value as remaining ms are GUESS).
     */
    public byte[] status(long dungeon) {
        Run l = leftFor(dungeon);
        if (l == null) {
            return DungeonData.queryStatus(dungeon);
        }
        long rest = Math.max(0, KEEP_MS - (System.currentTimeMillis() - leftAt));
        return dev.everplanet.server.protocol.PacketWriter.message("PrQueryDungeonStatus").u32(dungeon).u32(0x10000L | l.difficulty).u32(rest).toBytes();
    }

    private DungeonData data() {
        return s.services().dungeons();
    }

    /** the difficulty of the dungeon the player is in, 0 outside dungeons. */
    public int difficulty() {
        return run != null && s.curMap() != null && MapIds.isDungeon(s.curMap()) ? run.difficulty : 0;
    }

    /** GameConstDb dungeon difficulty rate of the current run (1.0 outside dungeons), kind hp / damage / xp / money. */
    public double mod(String kind) {
        int d = difficulty();
        return d == 0 ? 1.0 : s.data().combat().dungeonMod(kind, d, data().raid(run.id));
    }

    /** a fresh instance map gets the run's monster HP rate (hpModRate_DungeonDifficultyN; 1.0 at difficulty 1). */
    private void scaleHp(MapState ms, int difficulty) {
        double k = s.data().combat().dungeonMod("hp", difficulty, false);
        if (ms == null || k == 1.0) {
            return;
        }
        ms.monsters().values().forEach(m -> {
            Integer mx = m.maxHp();
            if (mx != null) {
                m.reroll(m.rank(), (int) Math.round(mx * k));
            }
        });
        s.log(String.format("dungeon map 0x%X difficulty %d: monster HP x%s", ms.mapId(), difficulty, k));
    }

    /**
     * PuEnterDungeon [portal][dungeon][flag]: the portal's 'iN' target, else the dungeon id = MapDb group iN. flag = the
     * chosen difficulty (K sender 0x7218fa [+0x94], 0 when it equals the instance's [+0x98]; T3 first entry 1, again 0 -
     * LIKELY): a difficulty the dungeon offers, 0 = the last run's, else 1.
     */
    public void enter(long portal, long dungeon, long flag) {
        if (s.player().isDead()) {
            refuse(dungeon, ResultCodes.CANNOT_WHEN_DEAD, "dead");
            return;
        }
        Spawns.Portal wp = s.services().world().portal(portal);
        Integer n = wp == null ? null : MapIds.targetDungeon(wp.targetRaw());
        if (n == null) {
            n = (int) dungeon;
        }
        Long mid = s.services().world().dungeonByGroup(n);
        if (mid == null) {
            refuse(dungeon, ResultCodes.ZONE_ENTER_NOT_EXIST, String.format("portal 0x%08X: no map for group i%d", portal, n));
            return;
        }
        Long origin = s.curMap() != null ? s.curMap() : (s.player().savedMap() == null ? 0L : s.player().savedMap().longValue());
        Run back = flag == 0 ? leftFor(dungeon) : null;        // the instance the player left: back in, no new charge
        if (back != null && s.services().world().map(back.map) != null) {
            run = back;
            left = null;
            enterMap(back.map, dungeon, String.format("PuEnterDungeon portal 0x%08X dungeon %d flag 0 -> the left instance (difficulty %d)", portal, dungeon,
                    back.difficulty), origin, false, null, back.difficulty);
            return;
        }
        int diff = flag > 0 && data().difficulties(n).contains((int) flag) ? (int) flag : 1;
        if (!admit(dungeon, diff)) {
            return;
        }
        enterMap(mid, dungeon, String.format("PuEnterDungeon portal 0x%08X dungeon %d flag %d -> difficulty %d", portal, dungeon, flag, diff), origin, true, null,
                diff);
    }

    void enterMap(long mid, long dungeon, String why, Long origin, boolean fresh, double[] pos) {
        enterMap(mid, dungeon, why, origin, fresh, pos, 1);
    }

    /**
     * the entry rules of a new run (DunNormalTable; codes of the K table): character level < baseMinLevel 324,
     * requiredDungeonId not cleared 329 (the K handler names both dungeons), enterableCountPerDay used 340, no baseTicketId
     * item 341. A difficulty with isNoCountNoTicket skips the count and the ticket. Passed: the ticket goes, the entry counts
     * (T3 notice 2026-10-09: tickets of raids · 영웅 수련장 · 황금 토토 방, the day's count also for party members, no charge
     * for going back into the same instance). false = refused (answered).
     */
    private boolean admit(long dungeon, int difficulty) {
        DungeonData.Entry e = data().entry(dungeon);
        if (e == null) {
            var t = s.services().towers().tower(dungeon);
            if (t != null) {          // 시련의 탑 (DunTowerTable: level 60, ticket 206090003, 4 a day - WORK.md 4.108)
                e = new DungeonData.Entry(t.name(), t.minLevel(), t.ticket(), t.perDay(), null, java.util.Set.of());
            } else {
                return true;
            }
        }
        var pc = s.player();
        String today = java.time.LocalDate.now().toString();
        boolean free = e.free().contains(difficulty);
        int code = pc.level() < e.minLevel() ? 324
                : e.required() != null && !pc.dungeonCleared(e.required()) ? 329
                : !free && e.perDay() > 0 && pc.dungeonEntries(dungeon, today) >= e.perDay() ? 340
                : !free && e.ticket() != null && pc.inventory().countOf(e.ticket()) < 1 ? 341 : 0;
        if (code != 0) {
            refuse(dungeon, code, String.format("%s: level %d / min %d, required %s, today %d / %d, ticket %s", e.name(), pc.level(), e.minLevel(),
                    e.required(), pc.dungeonEntries(dungeon, today), e.perDay(), e.ticket()));
            return false;
        }
        if (!free && e.ticket() != null) {
            s.send("PdStatArchive", StatArchive.inventory(s.playerId(), pc.inventory().removeItem(e.ticket(), 1)), "gen(dungeon " + dungeon + " ticket " + e.ticket() + " used)");
        }
        if (!free && e.perDay() > 0) {
            pc.countDungeonEntry(dungeon, today);
        }
        return true;
    }

    /**
     * PdEnterDungeon [u32 code][u32 dungeon][u32 0] (T3 3/3: 331 dungeonEnterAlreadyStarted): the K handler 0x7a7910 clears
     * the client's 'moving' flag and shows the code's message (329 with the dungeon's name) - CONFIRMED.
     */
    private void refuse(long dungeon, int code, String why) {
        s.send("PdEnterDungeon", PacketWriter.message("PdEnterDungeon").u32(code).u32(dungeon).u32(0).toBytes(),
                "gen(dungeon " + dungeon + " entry refused " + code + ": " + why + ")");
    }

    void enterMap(long mid, long dungeon, String why, Long origin, boolean fresh, double[] pos, int difficulty) {
        MapState ms = fresh ? s.services().world().newDungeon(mid) : s.services().world().map(mid);
        if (ms == null) {
            return;
        }
        if (fresh) {
            s.ctx().clock().resetZone(mid);
            run = new Run(mid, dungeon, MapIds.dungeonParts(mid)[1], origin != null ? origin : (run == null ? null : run.origin));
            run.difficulty = difficulty;
            scaleHp(ms, difficulty);
        }
        String how = "given";
        if (pos == null) {
            MapState.Placement p = ms.startPos();
            if (p.pos() == null) {
                p = ms.entryPos();
            }
            pos = p.pos();
            how = p.how();
        }
        Navigation.Move mv = s.services().navigation().buildMoveZone(mid, null, false, pos, s.playerId(), 0);
        if (mv.moveZone() == null) {
            s.log(String.format("%s -> map 0x%X: %s - not answered", why, mid, mv.how()));
            return;
        }
        s.sendMoveZone(mv.moveZone(), true, String.format("gen(%s -> dungeon map 0x%X %s %s)", why, mid, ms.key(), how));
        s.mark("DUNGEON_ENTER");
    }

    /** zone ack in a dungeon map: map buff (MapDb mapBuffId), revive debuff, mission state. */
    void zoneAck(long m) {
        if (!MapIds.isDungeon(m)) {
            keepLeft();
            return;
        }
        long pid = s.playerId();
        MapState ms = s.services().world().map(m);
        String buff = ms == null ? null : ms.mapBuffId();
        if (buff != null && !buff.isEmpty() && buff.chars().allMatch(Character::isDigit)) {
            s.send("PdStatArchive", StatArchive.buff(pid, 0x0E18AC, Long.parseLong(buff), true, s.ctx().clock().tickMs()), "gen(map buff " + buff + ", MapDb mapBuffId)");
        }
        if (reviveDebuff) {
            reviveDebuff = false;
            s.send("PdStatArchive", StatArchive.buff(pid, 0x0E1EA5, DungeonData.REVIVE_BUFF, true, s.ctx().clock().tickMs()), "gen(dungeon revive debuff 1023003, 60 s)");
            int gen = s.zoneGen();
            s.after(60.0, () -> {
                if (s.atZone(gen)) {
                    s.send("PdStatArchive", StatArchive.buff(pid, 0x0E1EA5, DungeonData.REVIVE_BUFF, false, 0), "gen(debuff 1023003 ends)");
                }
            });
        }
        if (run == null) {              // entered by relog / test warp: a fresh run
            int[] p = MapIds.dungeonParts(m);
            run = new Run(m, p[0], p[1], null);
        }
        List<DungeonData.Mission> ms2 = data().missions(run.id, run.layer);
        if (!ms2.isEmpty() && !run.cleared) {
            List<int[]> pairs = new ArrayList<>();
            for (int i = 0; i < ms2.size(); i++) {
                pairs.add(new int[] {run.counts.getOrDefault(i, 0), ms2.get(i).goal()});
            }
            s.send("PdDunNormalMissionProgressOnEnter", DungeonData.missionEnter(pairs), "gen(dungeon " + run.id + " layer " + run.layer + " missions)");
        }
    }

    /** a kill in the dungeon: kill missions; all done -> clear. */
    void onKill(long monster) {
        if (run == null || run.cleared || s.curMap() == null || !MapIds.isDungeon(s.curMap())) {
            return;
        }
        List<DungeonData.Mission> ms = data().missions(run.id, run.layer);
        List<int[]> upd = new ArrayList<>();
        for (int i = 0; i < ms.size(); i++) {
            DungeonData.Mission m = ms.get(i);
            int c = run.counts.getOrDefault(i, 0);
            if (m.type().equals("killMonster") && m.target() == monster && c < m.goal()) {
                run.counts.put(i, c + 1);
                upd.add(new int[] {i, c + 1, m.goal()});
            }
        }
        if (upd.isEmpty()) {
            return;
        }
        boolean allKill = ms.stream().allMatch(m -> m.type().equals("killMonster"));
        boolean done = !ms.isEmpty() && allKill;
        for (int i = 0; i < ms.size() && done; i++) {
            done = run.counts.getOrDefault(i, 0) >= ms.get(i).goal();
        }
        if (done) {
            List<int[]> pairs = new ArrayList<>();
            for (int i = 0; i < ms.size(); i++) {
                int idx = i;
                boolean updated = upd.stream().anyMatch(u -> u[0] == idx);
                pairs.add(new int[] {run.counts.getOrDefault(i, 0) - (updated ? 1 : 0), ms.get(i).goal()});
            }
            s.send("PdDunNormalMissionProgressOnEnter", DungeonData.missionEnter(pairs), "gen(dungeon mission state before the update, T1 order)");
        }
        for (int[] u : upd) {
            s.send("PdDunNormalMissionProgressOnUpdate", DungeonData.missionUpdate(u[0], u[1], u[2]),
                    String.format("gen(dungeon mission %d %d/%d)", u[0], u[1], u[2]));
        }
        if (done) {
            clear();
        }
    }

    private void clear() {
        run.cleared = true;
        s.player().markDungeonCleared(run.id);
        s.send("PdDungeonClear", DungeonData.clear(run.id, run.layer, run.difficulty, 1), "gen(dungeon " + run.id + " clear)");
        s.send("PdDungeonClear", DungeonData.clear(run.id, run.layer, run.difficulty, 0), "gen(dungeon " + run.id + " clear, second form)");
        s.send("PdDunNormalResult", DungeonData.result(), "gen(dungeon result, T1 values - meaning UNKNOWN)");
        AchievementHandlers.count(s, AchievementHandlers.DUNGEON_NORMAL_COUNT, run.id, 1, false);
        AchievementHandlers.count(s, AchievementHandlers.DUNGEON_CLEAR, run.id, 1, false);     // '이타카 하급 모두 클리어' [dungeonClear 3 .. 8]
        // '원더랜드(하급) 클리어' [dungeonDifficultyCount 42] + the difficulty 1 field: a clear at any difficulty (하급 = the lowest) - LIKELY
        AchievementHandlers.count(s, AchievementHandlers.DUNGEON_DIFFICULTY, run.id, 1, false);
        s.send("PdDungeonRankUpdate", DungeonData.rankUpdate(), "gen(dungeon rank, T1 value - meaning UNKNOWN)");
        // 'clear' goes to the reactors with a 'clear' trigger, except those another reactor calls by PiReactorCall
        // (i1: the guide arrows wait for the reward chest) - T1 9/9 at the clear, arrows 5/5 after the chest (LIKELY)
        Set<Long> called = new HashSet<>();
        for (Reactors.Live r : s.reactors().all().values()) {
            JsonNode row = s.data().worldData().reactorTable().row(r.reactorId);
            for (JsonNode x : Json.list(row == null ? null : row.get("b7"))) {
                if ("PiReactorCall".equals(Json.action(x)) && Json.values(x).size() > 4) {
                    called.add(Json.asLong(Json.values(x).get(3)));
                }
            }
        }
        s.reactors().zoneSignal("clear", called);
        MapState ms = s.services().world().map(run.map);
        // the clear chests (tag dungeonClearReward, 5 placed): one for one player (T3 #17 '인원수만큼 상자', the rest stay hidden)
        if (ms != null && !s.services().navigation().hasSnapshot(run.map)) {
            ms.reactors().values().stream().filter(Spawns.Reactor::clearReward).findFirst().ifPresent(r -> {
                s.reactors().putSpawn(r);
                s.send("PdReactorAppear", r.appear(s.ctx().clock().tickMs()), "gen(dungeon clear chest " + r.reactorId() + " 0x" + Long.toHexString(r.inst()) + ")");
            });
        }
        // exit position: the reactor whose 'clear' state shows the exit-gate model (i1 5010037 = T1 1/1); other dungeons:
        // next to the player (position UNKNOWN, localhost choice)
        Spawns.Reactor gate = ms.reactors().values().stream().filter(r -> gateModel(r.reactorId())).findFirst().orElse(null);
        var spot = ms.regions().stream().filter(r -> "dungeonClearPortal".equals(r.tag())).findFirst().orElse(null);
        double x;
        double y;
        String where;
        if (gate == null && spot != null) {
            // the map file's MoRegion tag="dungeonClearPortal" (31 regions) marks the exit portal's place
            x = spot.pos()[0];
            y = spot.pos()[1];
            where = "region tag dungeonClearPortal " + spot.region();
        } else if (gate != null) {
            x = gate.pos()[0];
            y = gate.pos()[1];
            where = "exit gate reactor " + gate.reactorId();
        } else {
            double[] pp = s.playerPos() == null ? new double[2] : s.playerPos();
            x = pp[0] / 4 + 1.5;
            y = pp[1] / 4;
            where = "player position + 1.5 (exit position UNKNOWN)";
        }
        exitInst = DungeonData.EXIT_INST;
        s.send("PdPortalAppear", DungeonData.exitPortal(exitInst, x, y), String.format("gen(dungeon exit portal at %.2f,%.2f, %s)", x, y, where));
        s.mark("DUNGEON_CLEAR");
    }

    private boolean gateModel(long rid) {
        JsonNode row = s.data().worldData().reactorTable().row(rid);
        List<JsonNode> b7 = Json.list(row == null ? null : row.get("b7"));
        boolean clear = b7.stream().anyMatch(v -> v.isTextual() && v.asText().equals("clear"));
        boolean model = b7.stream().anyMatch(v -> v.isTextual() && v.asText().toLowerCase().contains("outpotal"));
        return clear && model;
    }

    /** exit portal of a cleared dungeon / a map file portal to another layer ('iN:L'). true = handled. */
    boolean portal(long inst) {
        Long cm = s.curMap();
        if (run != null && exitInst != null && inst == exitInst) {
            MapState ms = s.services().world().map(run.map);
            Long dest = ms != null && ms.rebirthKey() != null ? s.services().world().mapByKey(ms.rebirthKey()) : null;
            if (dest == null || !s.services().navigation().enterable(dest)) {
                s.log("dungeon exit: rebirthMapId " + (ms == null ? null : ms.rebirthKey()) + " not enterable - not answered");
                return true;
            }
            MapState dm = s.services().world().map(dest);
            int n = MapIds.dungeonParts(run.map)[0];
            Spawns.Portal back = dm.portals().values().stream().filter(p -> Integer.valueOf(n).equals(MapIds.targetDungeon(p.targetRaw()))).findFirst().orElse(null);
            double[] pos = back != null ? dm.near(back.pos()) : dm.entryPos().pos();
            Navigation.Move mv = s.services().navigation().buildMoveZone(dest, null, false, pos, s.playerId(), 0);
            leaveRun();
            s.sendMoveZone(mv.moveZone(), true, "gen(dungeon exit -> map " + dest + " " + ms.rebirthKey() + ")");
            s.mark("DUNGEON_EXIT");
            return true;
        }
        Spawns.Portal wp = s.services().world().portal(inst);
        if (wp != null && MapIds.targetDungeon(wp.targetRaw()) != null && cm != null && MapIds.isDungeon(cm)) {
            String t = wp.targetRaw();
            int n = MapIds.targetDungeon(t);
            String[] parts = t.split(":");
            int layer = parts.length > 1 && parts[1].chars().allMatch(Character::isDigit) && !parts[1].isEmpty() ? Integer.parseInt(parts[1]) : 1;
            List<Long> cands = s.services().world().dungeonMaps(n, layer);
            if (cands.isEmpty()) {
                return false;
            }
            long mid = cands.get(s.rng().nextInt(cands.size()));          // variant: random among MapDb variants (UNKNOWN rule)
            MapState dm = s.services().world().newDungeon(mid);
            s.ctx().clock().resetZone(mid);
            int prev = MapIds.dungeonParts(cm)[1];
            Spawns.Portal back = dm.portals().values().stream().filter(p -> p.targetRaw().equals("i" + n + ":" + prev)).findFirst().orElse(null);
            double[] pos = back != null ? dm.near(back.pos()) : null;
            long id = run != null ? run.id : n;
            Long origin = run != null ? run.origin : null;
            int diff = run != null ? run.difficulty : 1;
            run = new Run(mid, id, layer, origin);
            run.difficulty = diff;
            scaleHp(dm, diff);
            enterMap(mid, id, String.format("portal 0x%08X -> %s", inst, t), null, false, pos);
            return true;
        }
        return false;
    }

    /** PiGiveDungeonReward (T1 i1 chest 1/1): ONE archive = money + an equipment item by pb + 1 star seed. */
    void giveReward() {
        if (run != null && run.rewarded) {
            s.log("dungeon reward: already given in this run");
            return;
        }
        if (run != null) {
            run.rewarded = true;
        }
        Long id = run == null ? null : run.id;
        DungeonData.Reward t = id == null ? null : data().reward(id, run.difficulty);
        if (t == null) {
            s.log("dungeon reward: no DungeonRewardTable for dungeon " + id);
            return;
        }
        Inventory inv = s.player().inventory();
        List<byte[]> ents = new ArrayList<>();
        List<String> got = new ArrayList<>();
        if (t.moneyMax() > 0) {
            long money = t.moneyMin() + s.rng().nextLong(Math.max(1, t.moneyMax() - t.moneyMin() + 1));
            ents.add(inv.moneyDelta(money));
            got.add("money " + money);
        }
        for (DungeonData.RewardItem it : t.items()) {
            if (s.rng().nextDouble() < it.pb()) {
                Integer exp = ItemExpiry.packed(it.expire(), LocalDateTime.now());
                Inventory.AddResult r = inv.add(it.item(), 1, exp);
                if (r.added() > 0) {
                    ents.addAll(r.entries());
                    got.add("item " + it.item() + (exp == null ? "" : " until " + ItemRecord.unpackDate(exp)));
                }
                MailHandlers.postRest(s, it.item(), 1 - r.added(), exp, null);
                break;                                          // one equipment item at most (T1 1/1)
            }
        }
        // DungeonWorldDrop (T3 #60: equipment from the dungeon chests): world drop rolls of the dungeon's group
        String ent = data().entrance(id);
        String group = ent == null || !ent.startsWith("n") ? null : ent.substring(0, ent.indexOf(':') > 0 ? ent.indexOf(':') : ent.length());
        for (DungeonData.WorldDrop w : t.worldDrops()) {
            if (group == null || s.rng().nextDouble() >= w.pb()) {
                continue;
            }
            var d = s.data().worldDrops().pick(group, w.type(), w.level(), s.rng());
            if (d == null) {
                continue;
            }
            int max = s.data().items().maxDurability(d.item());
            byte[] rec = d.preset() != null && max > 0 ? dev.everplanet.server.item.ItemRecord.createWithPreset(d.item(), d.preset(), max) : null;
            if (rec != null) {
                Integer slot = inv.putFirstFree(d.item(), 1, rec);
                if (slot != null) {
                    ents.add(dev.everplanet.server.item.InventoryEntry.setRecord(slot, rec));
                    got.add("item " + d.item() + " preset " + d.preset() + " (" + w.type() + ")");
                } else {
                    MailHandlers.postRest(s, d.item(), 1, null, rec);
                }
            } else {
                Inventory.AddResult r = inv.add(d.item(), 1);
                if (r.added() > 0) {
                    ents.addAll(r.entries());
                    got.add("item " + d.item() + " (" + w.type() + ")");
                }
                MailHandlers.postRest(s, d.item(), 1 - r.added(), null, null);
            }
        }
        if (t.seed() != null) {
            Inventory.AddResult r = inv.add(t.seed(), 1);
            if (r.added() > 0) {
                ents.addAll(r.entries());
                got.add("star seed " + t.seed());
            }
            MailHandlers.postRest(s, t.seed(), 1 - r.added(), null, null);
        }
        if (!ents.isEmpty()) {
            s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), "gen(dungeon reward " + String.join(", ", got) + ")");
        }
    }
}
