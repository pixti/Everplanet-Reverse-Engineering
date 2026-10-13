package dev.everplanet.server.game;

import dev.everplanet.server.achievement.AchievementData;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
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
 * Server-counted missions (kills, dungeon clears, items...) are not tracked - see EverPlanet docs/java-server/WORK.md 4.18.
 */
public final class AchievementHandlers {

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
        if (!data.known(achv) || !pc.takeAchievementReward(achv)) {
            s.log("PqAchvReceiveReward " + achv + ": unknown or already taken - not answered");
            return;
        }
        List<byte[]> ents = new ArrayList<>();
        for (AchievementData.Reward rw : data.rewards(achv)) {
            if (s.data().items().known(rw.item())) {
                ents.addAll(pc.inventory().add(rw.item(), rw.count()).entries());
            }
        }
        s.send("PrAchvReceiveReward", rewardAnswer(achv, ents), "gen(achievement " + achv + " reward, " + ents.size() + " entries)");
        for (long next : data.next(achv)) {
            long v = value(pc, data.mission(next));
            s.send("PdAchvUpdateMission", update(next, 0, v), "gen(next achievement " + next + " value " + v + ")");
        }
        s.save("achievement reward");
    }
}
