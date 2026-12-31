package dev.everplanet.server.game;

import dev.everplanet.server.achievement.AchievementData;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.util.ArrayList;
import java.util.List;

/**
 * Achievements the client decides itself (T3 2nd capture; the Python reference only replayed PrAchvInit).
 * <pre>
 * PuAchvCompleteStMission [u32 achievement][u32 mission] -> PdAchvUpdateMission [achievement][mission][u32 value]
 *        T3 373 requests: '15레벨 달성' -> value 15; after its reward the chain's next ('20레벨 달성') was pushed with the
 *        current level 17 -> value = the player's current value of the mission stat
 * PqAchvReceiveReward [u32 achievement] -> PrAchvReceiveReward [achievement][u32 0][inventory block] (T3 7, empty block)
 *        then PdAchvUpdateMission of the next achievements of the chain (AchvTable b5)
 * </pre>
 * Server-counted missions: {@link #count} (official T1 day-2 session, docs/java-server/WORK.md 4.29) - every mission of
 * the kind gets PdAchvUpdateMission [achievement][mission index][total], all steps of a chain at once
 * (questCompleteCount 12, 13, .. to 7 achievements per report; hunt +1 per kill; itemClassConsume running total).
 * PqAchvInit: PrAchvInit (empty, T1 / T3) then the non-zero counted values (T3 form; T1 sent a zero list instead).
 */
public final class AchievementHandlers {

    /**
     * kinds the client judges itself (PuAchvCompleteStMission: T1 level 15/15, T3 level / money / professionLearn(Count));
     * T1 sends their chain heads with value 0 after PrAchvInit (98 of these 102 heads; the other 4 = play time kind 55).
     */
    static final java.util.Set<Integer> CLIENT_KINDS = java.util.Set.of(1, 10, 18, 19, 20, 25, 26, 34, 55);

    /** AchvTable b9 kinds counted by the server (names = the b9 stat names). */
    public static final int HUNT = 2;
    /** mission kinds = K mission type table 0xe653d0 index - 10 (3 itemCollect, 4 itemClassCollect, 10 dungeonClear, 25 questComplete, 31 planetCreate, 41 repair). */
    public static final int ITEM_COLLECT = 3;
    public static final int ITEM_CLASS_COLLECT = 4;
    public static final int DUNGEON_CLEAR = 10;
    public static final int QUEST_COMPLETE = 25;
    public static final int PLANET_CREATE = 31;
    public static final int REPAIR = 41;
    public static final int GRADE_EQUIP = 5;
    public static final int CASH_CLASS_BUY = 8;
    public static final int DUNGEON_DIFFICULTY = 11;
    public static final int ITEM_CONSUME = 6;
    public static final int ITEM_CLASS_CONSUME = 7;
    public static final int DUNGEON_NORMAL_COUNT = 13;
    public static final int PRODUCE_FROM_RECIPE = 22;
    public static final int QUEST_COMPLETE_COUNT = 23;
    public static final int NPC_HELLO = 27;
    public static final int SCENE_MOVE = 29;
    /** AchvTable b9 kinds whose events now exist (WORK.md 4.64): daily quests, mails sent, enhancement level. */
    public static final int DAILY_QUEST = 24;
    public static final int POST_SEND = 39;
    public static final int ENHANCE = 40;
    public static final int EMOTION = 52;
    public static final int DECOMPOSE = 53;
    public static final int SOCKET_GEM = 54;

    public void register(MessageDispatcher d) {
        d.register("PuAchvCompleteStMission", (c, b) -> complete(c.game(), b))
                .register("PqAchvReceiveReward", (c, b) -> reward(c.game(), b));
    }

    static byte[] update(long achv, long mission, long value) {
        return PacketWriter.message("PdAchvUpdateMission").u32(achv).u32(mission).u32(value).toBytes();
    }

    static byte[] rewardAnswer(long achv, List<byte[]> entries) {
        PacketWriter w = PacketWriter.message("PrAchvReceiveReward").u32(achv).u32(0);
        return (entries.isEmpty() ? w.zeros(16) : StatArchive.inventoryBlock(w, entries, null)).toBytes();
    }

    /** the player's value of a mission: the level for level missions (T3 2/2), the money for money, else the target (GUESS). */
    static long value(PlayerCharacter pc, AchievementData.Mission m) {
        if ("level".equals(m.stat())) {
            return pc.level();
        }
        return m.target();
    }

    /**
     * counts a server-side achievement stat: {@code kind:param} += amount (or = amount when absolute), and the
     * "any" counter {@code kind:0} with it for a non-zero param (T1: dungeonNormalCount 0 / questCompleteCount 0 rise
     * on every clear / report). Then every mission of the kind that names this param (or 0, or no stat) is sent:
     * one stat -> its counter, several stats -> how many of them are non-zero (emotion 1..8, mapOpen lists).
     */
    public static void count(GameSession s, int kind, long param, long amount, boolean absolute) {
        PlayerCharacter pc = s.player();
        if (pc == null) {
            return;
        }
        pc.updateAchievementCounter(kind + ":" + param, amount, absolute);
        if (param != 0 && !absolute) {
            pc.updateAchievementCounter(kind + ":0", amount, false);
        }
        int sent = 0;
        for (AchievementData.MissionDef m : s.data().achievements().missionsOfKind(kind)) {
            Long v = missionValue(pc, m, param);
            if (v != null) {
                s.quiet("PdAchvUpdateMission", update(m.achv(), m.index(), v));
                sent++;
            }
        }
        if (sent > 0) {
            s.log("achievement kind " + kind + " param " + param + (absolute ? " = " : " + ") + amount + ": " + sent + " missions updated (T1 form)");
        }
    }

    /**
     * an item reached enhancement {@code level}: every 'enhance N' mission (kind 40, '아이템 15강화 하기' [enhance, 15],
     * '강화에 성공' [enhance, 1]) with N <= level counts one success (GUESS: 'at least N').
     */
    public static void enhanced(GameSession s, int level) {
        java.util.Set<Long> params = new java.util.TreeSet<>();
        for (AchievementData.MissionDef m : s.data().achievements().missionsOfKind(ENHANCE)) {
            m.stats().forEach(st -> params.add(st.param()));
        }
        for (long p : params) {
            if (p > 0 && p <= level) {
                count(s, ENHANCE, p, 1, false);
            }
        }
    }

    /** an item used up by the player: itemConsume (item id) and itemClassConsume (ItemClass, T1 3 potions -> 3). */
    public static void itemConsumed(GameSession s, long item) {
        count(s, ITEM_CONSUME, item, 1, false);
        Integer c = s.data().items().itemClass(item);
        if (c != null && c != 0) {
            count(s, ITEM_CLASS_CONSUME, c, 1, false);
        }
    }

    /** value of a counted mission for an event on {@code param} (null = the event does not touch it; -1 = any). */
    static Long missionValue(PlayerCharacter pc, AchievementData.MissionDef m, long param) {
        int kind = m.kind();
        List<AchievementData.Stat> st = m.stats();
        if (st.isEmpty()) {
            return pc.achievementCounter(kind + ":0");
        }
        if (st.size() == 1) {
            long p = st.get(0).param();
            return param == -1 || p == param || p == 0 ? pc.achievementCounter(kind + ":" + p) : null;
        }
        boolean touched = param == -1;
        long n = 0;
        for (AchievementData.Stat x : st) {
            touched |= x.param() == param;
            n += pc.achievementCounter(kind + ":" + x.param()) > 0 ? 1 : 0;
        }
        return touched ? n : null;
    }

    /**
     * after PrAchvInit: (1) T1 form - the client-judged achievements to watch, value 0: each chain of a client kind
     * from its head (no b5) to the first step whose reward is not taken; (2) T3 form - every counted mission with a
     * non-zero value.
     */
    static void sendCounters(GameSession s) {
        PlayerCharacter pc = s.player();
        if (pc == null) {
            return;
        }
        AchievementData data = s.data().achievements();
        int watched = 0;
        for (long head : data.chainHeads(CLIENT_KINDS)) {
            long a = head;
            for (int guard = 0; guard < 64 && pc.achievementRewarded(a); guard++) {
                List<Long> nx = data.next(a);
                if (nx.isEmpty()) {
                    a = -1;
                    break;
                }
                a = nx.get(0);
            }
            if (a > 0) {
                s.quiet("PdAchvUpdateMission", update(a, 0, 0));
                watched++;
            }
        }
        java.util.Set<Integer> kinds = new java.util.TreeSet<>();
        pc.achievementCounters().keySet().forEach(k -> kinds.add(Integer.parseInt(k.substring(0, k.indexOf(':')))));
        int sent = 0;
        for (int kind : kinds) {
            for (AchievementData.MissionDef m : s.data().achievements().missionsOfKind(kind)) {
                Long v = missionValue(pc, m, -1);
                if (v != null && v > 0) {
                    s.quiet("PdAchvUpdateMission", update(m.achv(), m.index(), v));
                    sent++;
                }
            }
        }
        s.log("PqAchvInit: " + watched + " client-judged achievements (value 0, T1 form) + " + sent + " counted missions (T3 form) after PrAchvInit");
    }

    void complete(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long achv = r.u32();
        long mission = r.u32();
        AchievementData data = s.data().achievements();
        if (!data.known(achv)) {
            s.log("PuAchvCompleteStMission " + achv + ": not in AchvTable - not answered");
            return;
        }
        long v = value(s.player(), data.mission(achv));
        s.send("PdAchvUpdateMission", update(achv, mission, v), "gen(achievement " + achv + " mission " + mission + " value " + v + ", T3 form)");
    }

    /** the AchvTable b10 items (T3 gave none - its reward is LIKELY missing); a second claim is not answered. */
    void reward(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        long achv = new PacketReader(body, 4).u32();
        AchievementData data = s.data().achievements();
        PlayerCharacter pc = s.player();
        if (!data.known(achv) || pc.achievementRewarded(achv)) {
            s.log("PqAchvReceiveReward " + achv + ": unknown or already taken - not answered");
            return;
        }
        List<AchievementData.Reward> give = data.rewards(achv).stream().filter(rw -> s.data().items().known(rw.item())).toList();
        Long full = pc.inventory().noRoomFor(give.stream().map(rw -> new long[] {rw.item(), rw.count()}).toList());
        if (full != null) {
            // [achv][u32 code][empty archive]: K 0x6d4e30 shows the code's message and does not mark the reward taken
            int code = ResultCodes.invenFull(pc.inventory().bagFor(full));
            s.send("PrAchvReceiveReward", PacketWriter.message("PrAchvReceiveReward").u32(achv).u32(code).zeros(16).toBytes(),
                    "gen(achievement " + achv + " reward refused " + code + ": no bag room for " + full + ")");
            return;
        }
        pc.takeAchievementReward(achv);
        List<byte[]> ents = new ArrayList<>();
        for (AchievementData.Reward rw : give) {
            ents.addAll(pc.inventory().add(rw.item(), rw.count()).entries());
        }
        s.send("PrAchvReceiveReward", rewardAnswer(achv, ents), "gen(achievement " + achv + " reward, " + ents.size() + " entries)");
        for (long t : data.titles(achv)) {
            if (pc.acquireTitle(t)) {
                s.send("PdTitleAcquired", dev.everplanet.server.protocol.GameMessages.titleAcquired(t), "gen(title " + t + " from achievement " + achv
                        + ", T1 form of the quest titles - GUESS for achievements)");
            }
        }
        for (long next : data.next(achv)) {
            long v = value(pc, data.mission(next));
            s.send("PdAchvUpdateMission", update(next, 0, v), "gen(next achievement " + next + " value " + v + ")");
        }
        s.save("achievement reward");
    }
}
