package dev.everplanet.server.flow;

import dev.everplanet.server.fixture.T1LoginProfile;
import dev.everplanet.server.network.ClientConnection;
import dev.everplanet.server.network.ConnectionRole;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.LoginMessages;
import dev.everplanet.server.protocol.MoveZone;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.session.Milestone;
import dev.everplanet.server.session.ServerContext;
import dev.everplanet.server.session.TokenRegistry;

import java.io.IOException;
import java.util.Arrays;
import java.util.logging.Logger;

/**
 * Connection flow of the T1 real server from the first packet to the character standing in the map
 * (Python reference: ep_server.Conn on_PqLogin .. on_PuChaMoveZoneAck, on_PqChaOut).
 *
 * <pre>
 * login conn : PcFirstMessage, PqSyncTick x8, PqSyncDateTime, PqLogin, PqWorldList, PqWorldSelect -> tokenA
 * world conn : PqWorldMoveIn(tokenA), PqAuthLogin (+ pre-sent PrUserPin2Check), PqChaList, PqUserPin2Check,
 *              PqChaSelect -> PrChaSelect + PdChaMoveServer(tokenB)
 * game conn  : PuChaEnterServer(tokenB) -> PdChaMoveZone, PuChaMoveZoneAck, PqAchvInit, PqEsaleQueryMySales,
 *              PqChaOut -> back to the character list on the same connection
 * </pre>
 *
 * Current scope (step 1): answers are the original T1-1 bytes except the generated ones (sync tick,
 * addresses, tokens, zone tick). Character list / select are still the captured character - the Python
 * reference has since moved to save files (char_store / account_store), the next porting step.
 * Map content after PuChaMoveZoneAck (NPC / monster appears) is not sent yet.
 */
public final class EntryFlow {

    private static final Logger LOG = Logger.getLogger(EntryFlow.class.getName());

    private final ServerContext ctx;
    private final T1LoginProfile profile;

    public EntryFlow(ServerContext ctx) {
        this.ctx = ctx;
        this.profile = ctx.profile();
    }

    public void register(MessageDispatcher d) {
        d.register("PqSyncTick", this::onSyncTick)
                .register("PqSyncDateTime", (c, b) -> reply(c, "PrSyncDateTime"))
                // login connection (the world connection accepts these too: back from character select with
                // PqWorldLeave the T1-1 client reselects the world on the same connection)
                .register("PqLogin", (c, b) -> replyMark(c, "PrLogin", Milestone.LOGIN))
                .register("PqWorldList", (c, b) -> replyMark(c, "PrWorldList", Milestone.WORLD_LIST))
                .register("PqWorldSelect", this::onWorldSelect)
                // world connection
                .register("PqWorldMoveIn", this::onWorldMoveIn)
                .register("PqAuthLogin", this::onAuthLogin)
                .register("PqChaList", (c, b) -> replyMark(c, "PrChaList", Milestone.CHA_LIST))
                .register("PqUserPin2Check", (c, b) -> reply(c, "PrUserPin2Check"))
                .register("PqUserPin2Register", (c, b) -> reply(c, "PrUserPin2Register"))
                .register("PqWorldLeave", (c, b) -> reply(c, "PrWorldLeave"))
                .register("PqChaSelect", this::onChaSelect)
                .register("PqEsaleSearch", (c, b) -> LOG.info(() -> String.format(
                        "c%d    PqEsaleSearch: no answer (T1-1: the client moves to the game server without one)", c.id())))
                // game connection
                .register("PuChaEnterServer", this::onEnterServer)
                .register("PuChaMoveZoneAck", this::onMoveZoneAck)
                .register("PqAchvInit", (c, b) -> reply(c, "PrAchvInit"))
                .register("PqEsaleQueryMySales", (c, b) -> reply(c, "PrEsaleQueryMySales"))
                .register("PqChaOut", (c, b) -> replyMark(c, "PrChaOut", Milestone.CHA_OUT));
    }

    private void reply(ClientConnection c, String className) throws IOException {
        c.send(className, profile.reply(className), "fixture");
    }

    private void replyMark(ClientConnection c, String className, Milestone m) throws IOException {
        reply(c, className);
        ctx.mark(m, c.id());
    }

    private void onSyncTick(ClientConnection c, byte[] body) throws IOException {
        long clientTick = LoginMessages.syncTickClientTick(body);
        c.send("PrSyncTick", LoginMessages.prSyncTick(clientTick, ctx.clock().tickMs()), "gen");
    }

    private void onWorldSelect(ClientConnection c, byte[] body) throws IOException {
        byte[] token = ctx.tokens().issue(TokenRegistry.Kind.WORLD);
        String host = ctx.config().publicHost();
        c.send("PrWorldSelect", LoginMessages.prWorldSelect(host, ctx.worldPort(), token), "gen");
        Long worldId = body.length >= 8 ? PacketReader.afterHash(body).u32() : null;
        LOG.info(() -> String.format("c%d    world %s -> %s:%d, tokenA issued", c.id(), worldId, host, ctx.worldPort()));
        ctx.mark(Milestone.WORLD_SELECT, c.id());
    }

    /** T1-1 PqWorldMoveIn (45 B): [u32 hash][u32 account][u8 1][u32 32][32 B tokenA]. */
    private void onWorldMoveIn(ClientConnection c, byte[] body) throws IOException {
        byte[] token = body.length >= 45 ? Arrays.copyOfRange(body, 13, 45) : null;
        boolean ok = ctx.tokens().check(token, TokenRegistry.Kind.WORLD);
        LOG.info(() -> String.format("c%d    PqWorldMoveIn %d B, tokenA %s", c.id(), body.length,
                ok ? "MATCH" : "MISMATCH/absent (answered anyway)"));
        replyMark(c, "PrWorldMoveIn", Milestone.WORLD_MOVEIN);
    }

    private void onAuthLogin(ClientConnection c, byte[] body) throws IOException {
        reply(c, "PrAuthLogin");
        c.send("PrUserPin2Check", profile.pin2PreSend(), "fixture(presend " + ctx.config().pin2() + ")");
        ctx.mark(Milestone.AUTH, c.id());
    }

    private void onChaSelect(ClientConnection c, byte[] body) throws IOException {
        replyMark(c, "PrChaSelect", Milestone.CHA_SELECT);
        byte[] token = ctx.tokens().issue(TokenRegistry.Kind.GAME);
        String host = ctx.config().publicHost();
        c.send("PdChaMoveServer", LoginMessages.pdChaMoveServer(host, ctx.gamePort(), token), "gen");
        LOG.info(() -> String.format("c%d    game server -> %s:%d, tokenB issued", c.id(), host, ctx.gamePort()));
        ctx.mark(Milestone.MOVE_SERVER, c.id());
    }

    /** T1-1 PuChaEnterServer (41 B): [u32 hash][u8 1][u32 32][32 B tokenB]. */
    private void onEnterServer(ClientConnection c, byte[] body) throws IOException {
        byte[] token = body.length >= 41 ? Arrays.copyOfRange(body, 9, 41) : null;
        boolean ok = ctx.tokens().check(token, TokenRegistry.Kind.GAME);
        LOG.info(() -> String.format("c%d    PuChaEnterServer %d B, tokenB %s", c.id(), body.length,
                ok ? "MATCH" : "MISMATCH/absent (answered anyway)"));
        ctx.mark(ctx.hasReached(Milestone.CHA_OUT) ? Milestone.REENTER_SERVER : Milestone.ENTER_SERVER, c.id());
        byte[] captured = profile.reply("PdChaMoveZone");
        // field2 = this server's zone tick, never the captured T1 value (see MoveZone)
        byte[] moveZone = MoveZone.withField2(captured, ctx.clock().zoneTick(MoveZone.mapId(captured)));
        c.setLastMoveZone(moveZone);
        c.send("PdChaMoveZone", moveZone, "fixture(entry map " + MoveZone.mapId(moveZone) + ", field2 = zone tick)");
        ctx.mark(Milestone.MOVE_ZONE, c.id());
    }

    /** PuChaMoveZoneAck: [u32 hash][16 B zoneKey of the PdChaMoveZone being acknowledged]. */
    private void onMoveZoneAck(ClientConnection c, byte[] body) {
        if (c.role() != ConnectionRole.GAME || c.lastMoveZone() == null) {
            LOG.info(() -> String.format("c%d    PuChaMoveZoneAck without a PdChaMoveZone on this connection - ignored", c.id()));
            return;
        }
        byte[] key = new PacketReader(body, 4).bytes(16);
        boolean same = Arrays.equals(key, MoveZone.zoneKey(c.lastMoveZone()));
        LOG.info(() -> String.format("c%d    PuChaMoveZoneAck zoneKey %s (map %d); map content not implemented yet",
                c.id(), same ? "MATCH" : "DIFFERENT", MoveZone.mapId(c.lastMoveZone())));
        ctx.mark(ctx.hasReached(Milestone.CHA_OUT) ? Milestone.REENTER_ZONE_ACK : Milestone.ZONE_ACK, c.id());
    }
}
