package dev.everplanet.server.game;

import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.util.Arrays;
import java.util.HexFormat;

/**
 * Requests about other players and server-wide lists, answered for a single-player server.
 * <pre>
 * PqGuildSearch [.. 32 B][u8 1][u8 1][u32 page] -> PrGuildSearch [u32 page][u32 0][u32 0][u8 0]   (T3 empty list 1/1;
 *        T1 / T2 listed their live guilds)
 * PqGuildApplyMember [u32 guild][wstr]          -> no answer (T1 4/4, T3 1/1 never answered)
 * PqQueryDungeonRankingFirstTime [12 B]         -> PrQueryDungeonRankingFirstTime [the request][8 B 0][u8 0][u32 1]
 *        (T3 1/1: an empty ranking)
 * PqMonsterCardBookOpenDeckSlot [u32 slot]      -> PrMonsterCardBookOpenDeckSlot [u32 0][card book archive: mask byte 12
 *        0x08][u8 0][n 1][u8 5][u8 1][u8 slot]   (T1 1/1)
 * PuPartyInviteMember1 [wstr name] / PqInviteTrade [u32 player] -> no answer: no other player exists (T3 answered only
 *        with a real partner; its refusal forms were never captured)
 * </pre>
 */
public final class SocialHandlers {

    private static final byte[] CARDBOOK_MASK = HexFormat.of().parseHex("000000000000000000000000080000");

    public void register(MessageDispatcher d) {
        d.register("PqGuildSearch", (c, b) -> {
            long page = b.length >= 4 + 4 ? new PacketReader(b, b.length - 4).u32() : 1;
            c.game().send("PrGuildSearch", guildSearch(page), "gen(guild search page " + page + ": no guilds, T3 form)");
        }).register("PqGuildApplyMember", (c, b) -> c.game().log("PqGuildApplyMember: no guilds - not answered (T1 / T3 never answered)"))
                .register("PqQueryDungeonRankingFirstTime", (c, b) -> c.game().send("PrQueryDungeonRankingFirstTime", dungeonRanking(b),
                        "gen(dungeon ranking: empty, T3 form)"))
                .register("PqMonsterCardBookOpenDeckSlot", (c, b) -> {
                    int slot = b.length >= 8 ? (int) new PacketReader(b, 4).u32() : 1;
                    c.game().send("PrMonsterCardBookOpenDeckSlot", cardDeckSlot(slot), "gen(card book deck slot " + slot + " open, T1 form)");
                })
                .register("PuPartyInviteMember1", (c, b) -> c.game().log("PuPartyInviteMember1: no other players - not answered"))
                .register("PuPartyAcceptInvite", (c, b) -> c.game().log("PuPartyAcceptInvite: no invitation - not answered"))
                .register("PqInviteTrade", (c, b) -> c.game().log("PqInviteTrade: no other players - not answered"));
        // lists of other players' rooms / party ads: empty (T3 forms 3/3 and 1/1; T1 replayed its live lists before)
        d.register("PqQueryRoomList", (c, b) -> {
            long type = b.length >= 8 ? new PacketReader(b, 4).u32() : 1;
            c.game().send("PrQueryRoomList", PacketWriter.message("PrQueryRoomList").u32(type).zeros(12).toBytes(), "gen(room list " + type + ": empty, T3 form)");
            c.game().mark("ROOM_LIST");
        }).register("PqPartyWantedGetItems", (c, b) -> c.game().send("PrPartyWantedGetItems",
                PacketWriter.message("PrPartyWantedGetItems").u32(0).u32(1).zeros(5).toBytes(), "gen(party ads: empty, T3 form)"));
        // follow-ups of a trade / a zombie game that cannot start on a single-player server
        for (String n : java.util.List.of("PqSetTradeSlot", "PqSetTradeMoney", "PuLockTrade", "PuConfirmTrade", "PqGetRoomReward")) {
            d.register(n, (c, b) -> c.game().log(n + ": no trade / zombie game running - not answered"));
        }
    }

    static byte[] guildSearch(long page) {
        return PacketWriter.message("PrGuildSearch").u32(page).u32(0).u32(0).u8(0).toBytes();
    }

    static byte[] dungeonRanking(byte[] request) {
        return PacketWriter.message("PrQueryDungeonRankingFirstTime").bytes(Arrays.copyOfRange(request, 4, request.length)).zeros(8).u8(0).u32(1).toBytes();
    }

    static byte[] cardDeckSlot(int slot) {
        // element 5 = [kind 1 = deck slot][slot] (T1 0x7cc69f; the T1 capture opened slot 1, where both orders read the same)
        return PacketWriter.message("PrMonsterCardBookOpenDeckSlot").u32(0).bytes(CARDBOOK_MASK).u8(0).u32(1).u8(5).u8(1).u8(slot).toBytes();
    }
}
