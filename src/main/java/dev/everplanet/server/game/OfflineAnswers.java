package dev.everplanet.server.game;

import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.util.Arrays;
import java.util.List;

/**
 * Requests that had no handler at all (WORK.md 7 / 6, survey of the 336 client requests 2026-11-01) and whose feature needs
 * other players, live operation data or a server-side system this local server does not have. Each is answered with a
 * refusal / an empty list in the response layout of msg-schema.json (the T1 serializers - field offsets of the K objects
 * match), so the client never waits for an answer that does not come. WORK.md 4.103.
 * <pre>
 * refusal = [u32 1] (+ an empty archive [15 B mask 0][u8 0] where the response has one)
 * PqGuildApplyList        -> [u32 0][u32 n 0]          PqGuildFightList  -> [u32 0][u32 0][u32 n 0]
 * PqGuildApplyConfirm     -> [u32 1][u32 0]            PqGuildFightCurServerTime -> [u32 unix seconds]
 * PqGuildFightReward      -> (empty)                   PqGuildLevelUp    -> [u32 1][archive]
 * PqPartyWantedRegister / Unregister -> [u32 1] / [u32 0]
 * PqHitchVehicle / PqInviteSubRider  -> [u32 1][u32 0] PqQuestShare -> [u32 n 0]
 * PqPlanetInvite1 / PqPlanetGiveHeartSticker -> [u32 1]  PqPlanetMemberRemove -> [u32 1][u32 0]
 * PqPlanetReposition [wstr] -> [wstr the same][u8 0]
 * PqShowChaInfo [wstr name] -> [u8 0 = 'Messenger.cannotShowCharacterInfo' (K 0x7a16fe)][wstr name][u8 0][archive]
 * PqShowChaInfoToTarget   -> (empty)                   PqWarpPointGetByCname -> [u32 1][u32 0]
 * PqRequestFunEventList   -> [u8 0][u32 n 0]           PqFeTimeSaleRemainAll -> [u32 0][u32 n 0]
 * PqFeRecommendSet        -> [u32 1][archive]          PqFeJumpUpRewardAccept -> [u32 1]   PqFeReturnUserReward -> (empty)
 * PqQueryDungeonRanking [16 B] -> [the 16 B][u32 n 0]  PqGetSpecialDungeonReward -> [u32 1][archive]
 * PqCsCheckCoupon         -> [u32 1][u32 n 0]          PqCsUseCoupon -> [u32 1]
 * PqKeyAuthRequest        -> [u32 0]                   PqCavenMove / PqCavenRemove -> [u32 1][archive]
 * </pre>
 * Pu* messages (no response) of the same features are only logged: guild 22, party 10, couple 7, duel 2, trade, room invite,
 * reports, client logs.
 */
public final class OfflineAnswers {

    static final int FAIL = 1;

    private static final List<String> LOG_ONLY = List.of(
            "PuGuildAcceptInvite", "PuGuildApplyConfirm", "PuGuildBan", "PuGuildChangeGrade", "PuGuildChangeGradeName", "PuGuildChangeIsHide",
            "PuGuildChangeIsPromote", "PuGuildChangeMaster", "PuGuildChangeNotice", "PuGuildChangePromote", "PuGuildClose", "PuGuildCreate",
            "PuGuildCreateAgreement", "PuGuildFightJoin", "PuGuildFighterCancel", "PuGuildInvite", "PuGuildLeave", "PuGuildRejectInvite",
            "PuPartyAcceptJoinRequest", "PuPartyBanMember", "PuPartyJoinRequest", "PuPartyLeave", "PuPartyMemberRecall", "PuPartyRejectInvite",
            "PuPartyRejectJoinRequest", "PuPartySetLeader", "PuPartySetLootMethod", "PuPartySetType",
            "PuCoupleFarewell", "PuCoupleFarewellCancel", "PuCoupleFarewellOk", "PuCouplePropose", "PuCoupleProposeCancel", "PuCoupleProposeOk",
            "PuCoupleRecallMove", "PuDuel", "PuDuelInvite", "PuEndTrade", "PuInviteTrade2", "PuReplyForHitchVehicle", "PuReplyForInviteSubRider",
            "PuSubRiderDisembark", "PuRoomBanPlayer", "PuRoomInvite", "PuRoomInviteRejected", "PuDeclineSharedQuest",
            "PuChaBadReportChat", "PuPlanetBoardBadReport", "PuWhisperBlocked", "PuReportDump", "PuSecTypeRaidReport", "PuHsReport",
            "PuLeaveLog_Survey", "PuEsaleRemoveCachedData", "PuCsReadInventory", "PuTickInverse", "PuFeRecommendCheck", "PuFeRoseNpcSell",
            "PuAchvActivateDuplicate", "PqHsSvr", "PqGsxsData", "PqLoginBot", "PqChangeLevelByGm", "PqChangeJobClass",
            // party recall answer (K 0x73e857 'askPartyMemberRecall'), guild star emblems, horde / tower exit, zombie room start
            "PuWarpZone", "PuStarEmblemRegister", "PuStarEmblemTake", "PqStarEmblemRanking", "PuRoomStart",
            // no K builder (vtable never referenced): never sent by the K client
            "PuNpcInteractQuery", "PqEcho",
            // not implemented yet (WORK.md 4.105): bingo (fun event list format unknown), DtEvent mini games (events of 2010 - 2014)
            "PqBingoStamp", "PqBingoReceiveReward", "PqDtEvent");

    public void register(MessageDispatcher d) {
        for (String n : LOG_ONLY) {
            d.register(n, (c, b) -> c.game().log(n + " (" + b.length + " B): feature without a partner / operation data - not answered"));
        }
        code(d, "PqGuildApplyList", w -> w.u32(0).u32(0));
        code(d, "PqGuildApplyConfirm", w -> w.u32(FAIL).u32(0));
        code(d, "PqGuildFightList", w -> w.u32(0).u32(0).u32(0));
        code(d, "PqGuildFightCurServerTime", w -> w.u32(System.currentTimeMillis() / 1000));
        code(d, "PqGuildFightReward", w -> w);
        code(d, "PqGuildLevelUp", w -> archive(w.u32(FAIL)));
        code(d, "PqPartyWantedRegister", w -> w.u32(FAIL));
        code(d, "PqPartyWantedUnregister", w -> w.u32(0));
        code(d, "PqHitchVehicle", w -> w.u32(FAIL).u32(0));
        code(d, "PqInviteSubRider", w -> w.u32(FAIL).u32(0));
        code(d, "PqQuestShare", w -> w.u32(0));
        code(d, "PqPlanetInvite1", w -> w.u32(FAIL));
        code(d, "PqPlanetGiveHeartSticker", w -> w.u32(FAIL));
        code(d, "PqPlanetMemberRemove", w -> w.u32(FAIL).u32(0));
        code(d, "PqShowChaInfoToTarget", w -> w);
        code(d, "PqWarpPointGetByCname", w -> w.u32(FAIL).u32(0));
        code(d, "PqRequestFunEventList", w -> w.u8(0).u32(0));
        code(d, "PqFeTimeSaleRemainAll", w -> w.u32(0).u32(0));
        code(d, "PqFeRecommendSet", w -> archive(w.u32(FAIL)));
        code(d, "PqFeJumpUpRewardAccept", w -> w.u32(FAIL));
        code(d, "PqFeReturnUserReward", w -> w);
        d.register("PqGetSpecialDungeonReward", (c, b) -> c.game().towers().reward());      // WORK.md 4.108
        d.register("PuExitSpecialDungeon", (c, b) -> c.game().towers().exit());
        code(d, "PqCsCheckCoupon", w -> w.u32(FAIL).u32(0));
        code(d, "PqCsUseCoupon", w -> w.u32(FAIL));
        code(d, "PqKeyAuthRequest", w -> w.u32(0));
        code(d, "PqCavenMove", w -> archive(w.u32(FAIL)));
        code(d, "PqCavenRemove", w -> archive(w.u32(FAIL)));
        code(d, "PqFlagShopPurchase", w -> w.u32(FAIL));
        // latent ability: record form not settled (WORK.md 4.97 / 4.105) -> 636 latentAbilityActivation_Invalid, nothing used up
        code(d, "PqActivateLatentAbility", w -> archive(w.u32(636)));
        d.register("PqChatChannelMissingMsg", (c, b) -> {
            // [u8 channel][cnt][u32][u32] (K writer 0x61a110: +0x10 through the stream's count reader vt+0x30, the same
            // one the u32 lists use, 0x42b620) -> [u8 channel][cnt][u32][list n 0] (reader 0x61a1c0): no stored messages
            try {
                PacketReader r = PacketReader.afterHash(b);
                int ch = r.u8();
                long a = r.u32();
                long v = r.u32();
                c.game().send("PrChatChannelMissingMsg", PacketWriter.message("PrChatChannelMissingMsg").u8(ch).u32(a).u32(v).u32(0).toBytes(),
                        "gen(chat channel " + ch + " missing messages: none)");
            } catch (RuntimeException e) {
                c.game().log("PqChatChannelMissingMsg unparsable: " + e.getMessage());
            }
        });
        d.register("PqPlanetReposition", (c, b) -> {
            String name = wstrAt(b);
            c.game().send("PrPlanetReposition", PacketWriter.message("PrPlanetReposition").wstr(name).u8(0).toBytes(),
                    "gen(planet reposition '" + name + "': refused, msg-schema form)");
        });
        d.register("PqShowChaInfo", (c, b) -> {
            String name = wstrAt(b);
            c.game().send("PrShowChaInfo", archive(PacketWriter.message("PrShowChaInfo").u8(0).wstr(name).u8(0)).toBytes(),
                    "gen(character info '" + name + "': not shown (no other players), K 0x7a16d0 refusal)");
        });
        d.register("PqQueryDungeonRanking", (c, b) -> {
            byte[] q = Arrays.copyOfRange(b, 4, Math.max(4, Math.min(b.length, 20)));
            PacketWriter w = PacketWriter.message("PrQueryDungeonRanking").bytes(q).zeros(16 - q.length).u32(0);
            c.game().send("PrQueryDungeonRanking", w.toBytes(), "gen(dungeon ranking: empty)");
        });
    }

    private interface Body {
        PacketWriter fill(PacketWriter w);
    }

    private static void code(MessageDispatcher d, String request, Body body) {
        String answer = "Pr" + request.substring(2);
        d.register(request, (c, b) -> c.game().send(answer, body.fill(PacketWriter.message(answer)).toBytes(),
                "gen(" + request + ": no partner / operation data - refusal or empty list, msg-schema form)"));
    }

    /** an empty stat archive: 15 mask bytes 0 and the trailing u8 0. */
    static PacketWriter archive(PacketWriter w) {
        return w.zeros(16);
    }

    private static String wstrAt(byte[] b) {
        try {
            return PacketReader.afterHash(b).wstr();
        } catch (RuntimeException e) {
            return "";
        }
    }
}
