package dev.everplanet.server.game;

import dev.everplanet.server.character.Account;
import dev.everplanet.server.character.CharacterFactory;
import dev.everplanet.server.character.CharacterIdCodec;
import dev.everplanet.server.character.CharacterListSerializer;
import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.fixture.T1LoginProfile;
import dev.everplanet.server.network.ClientConnection;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.LoginMessages;
import dev.everplanet.server.protocol.MoveZone;
import dev.everplanet.server.protocol.PacketFormatException;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.BuffData;
import dev.everplanet.server.session.Milestone;
import dev.everplanet.server.session.ServerContext;
import dev.everplanet.server.session.TokenRegistry;
import dev.everplanet.server.world.MapEntry;
import dev.everplanet.server.world.MapIds;
import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.Navigation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Connection flow of the T1 real server from the first packet to the character standing in the map
 * (Python reference ep_server.Conn: on_PqLogin .. on_PuChaMoveZoneAck, character create / delete / select, PqChaOut).
 *
 * <pre>
 * login conn : PcFirstMessage, PqSyncTick x8, PqSyncDateTime, PqLogin, PqWorldList, PqWorldSelect -> tokenA
 * world conn : PqWorldMoveIn(tokenA), PqAuthLogin (+ pre-sent PrUserPin2Check), PqChaList, PqUserPin2Check,
 *              PqChaCreate / PqChaDelete / PqChaRestore, PqChaSelect -> PrChaSelect + PdChaMoveServer(tokenB)
 * game conn  : PuChaEnterServer(tokenB) -> PdChaMoveZone, PuChaMoveZoneAck -> map content, PqChaOut -> back
 * </pre>
 * Login answers (PrLogin, PrWorldList, PrAuthLogin ...) are the original T1-1 bytes; the character list and the
 * selected character are serialized from the save files.
 */
public final class EntryHandlers {

    private final ServerContext ctx;
    private final T1LoginProfile profile;

    public EntryHandlers(ServerContext ctx) {
        this.ctx = ctx;
        this.profile = ctx.profile();
    }

    public void register(MessageDispatcher d) {
        d.register("PqSyncTick", this::onSyncTick)
                // the client's clock for dated items / posts (tooltip '유효 기간 N일', PuTryExpireItem): [u32 client date] of now.
                // T1 sent UTC (8/8 = capture time - 9 h), T3 local time, T2 a dummy 1; local time here, the same zone as the
                // expiry dates (the T1 fixture value made the K client live on 2026-09-28, K check 2026-10-22)
                .register("PqSyncDateTime", (c, b) -> {
                    java.time.LocalDateTime now = java.time.LocalDateTime.now();
                    c.send("PrSyncDateTime", dev.everplanet.server.protocol.PacketWriter.message("PrSyncDateTime")
                            .u32(dev.everplanet.server.item.ItemRecord.packDate(now) & 0xffffffffL).toBytes(), "gen(server date " + now.withNano(0) + ")");
                })
                .register("PqLogin", (c, b) -> {
                    // T1-1 PrLogin with the Korean ContentDb lists (hidden NPCs / quests / maps / achievements, WORK.md 4.62)
                    c.send("PrLogin", dev.everplanet.server.protocol.LoginContent.withLists(profile.reply("PrLogin"), ctx.services().data().contentKr()),
                            "fixture + ContentDb kr lists");
                    ctx.mark(Milestone.LOGIN, c.id());
                })
                .register("PqWorldList", (c, b) -> replyMark(c, "PrWorldList", Milestone.WORLD_LIST))
                .register("PqWorldSelect", this::onWorldSelect)
                .register("PqWorldMoveIn", this::onWorldMoveIn)
                .register("PqAuthLogin", this::onAuthLogin)
                .register("PqChaList", (c, b) -> chaList(c))
                .register("PqChaCheckName", this::onCheckName)
                .register("PqChaCreate", this::onCreate)
                .register("PqChaDelete", this::onDelete)
                .register("PqChaRestore", this::onRestore)
                .register("PuChaDeleteComplete", (c, b) -> deleteComplete(c, b, "PuChaDeleteComplete"))
                .register("PuChaDeleteCompleteError", (c, b) -> deleteComplete(c, b, "PuChaDeleteCompleteError"))
                .register("PqUserPin2Check", (c, b) -> reply(c, "PrUserPin2Check"))
                .register("PqUserPin2Register", (c, b) -> reply(c, "PrUserPin2Register"))
                .register("PqUserPin2Change", (c, b) -> pin2Ack(c, "PrUserPin2Change"))
                .register("PqUserPin2Unregister", (c, b) -> pin2Ack(c, "PrUserPin2Unregister"))
                .register("PqUserPin2Init", (c, b) -> pin2Ack(c, "PrUserPin2Init"))
                .register("PqChaRename", this::onRename)
                .register("PqWorldLeave", (c, b) -> reply(c, "PrWorldLeave"))
                .register("PqChaSelect", this::onChaSelect)
                .register("PuChaEnterServer", this::onEnterServer)
                .register("PuChaMoveZoneAck", (c, b) -> onZoneAck(c.game(), b))
                .register("PqAchvInit", (c, b) -> {
                    reply(c, "PrAchvInit");
                    if (c.game() != null) {
                        AchievementHandlers.sendCounters(c.game());
                    }
                })
                .register("PqChaOut", (c, b) -> {
                    c.game().save("return to character select");
                    replyMark(c, "PrChaOut", Milestone.CHA_OUT);
                });
    }

    private void reply(ClientConnection c, String className) throws IOException {
        c.send(className, profile.reply(className), "fixture");
    }

    /**
     * PIN2 change / delete / reset (WORK.md 4.103): the server accepts any PIN (the check is a capture replay), so these
     * are acknowledged with the 12-byte body of the captured PrUserPin2Register ([u32 0 = ok][u32][u32]) under their own
     * class (K: the same 24-byte objects). The PIN state is not stored - the next login still pre-sends the configured one.
     */
    private void pin2Ack(ClientConnection c, String className) throws IOException {
        byte[] m = profile.reply("PrUserPin2Register").clone();
        int h = dev.everplanet.server.protocol.ClassHash.of(className);
        m[0] = (byte) h;
        m[1] = (byte) (h >> 8);
        m[2] = (byte) (h >> 16);
        m[3] = (byte) (h >> 24);
        c.send(className, m, "gen(PIN2 ack with the PrUserPin2Register body)");
    }

    /**
     * PqChaRename [4 B S-box character id][wstr name] (K 0x77a2c0: 'selectedCid' + the name field) -> PrChaRename [u32 code]
     * (0 = 'renameSuccess', else 'renameFail_d' with the code). Codes: 0, 1 not on the roster, NAME_TAKEN (as PrChaCheckName).
     */
    private void onRename(ClientConnection c, byte[] body) throws IOException {
        long code;
        String name = "";
        Long cid = null;
        try {
            PacketReader r = PacketReader.afterHash(body);
            r.u32();
            cid = CharacterIdCodec.decode(body, 4);                // S-box encoded like PqChaDelete (K 0x76b240)
            name = r.wstr();
            code = ctx.character().rename(cid, name);
        } catch (PacketFormatException e) {
            code = 1;
        }
        c.send("PrChaRename", PacketWriter.message("PrChaRename").u32(code).toBytes(), "gen(rename " + cid + " -> '" + name + "': " + code + ")");
    }

    private void replyMark(ClientConnection c, String className, Milestone m) throws IOException {
        reply(c, className);
        ctx.mark(m, c.id());
    }

    private void onSyncTick(ClientConnection c, byte[] body) throws IOException {
        c.send("PrSyncTick", LoginMessages.prSyncTick(LoginMessages.syncTickClientTick(body), ctx.clock().tickMs()), "gen");
    }

    private void onWorldSelect(ClientConnection c, byte[] body) throws IOException {
        byte[] token = ctx.tokens().issue(TokenRegistry.Kind.WORLD);
        String host = ctx.config().publicHost();
        c.send("PrWorldSelect", LoginMessages.prWorldSelect(host, ctx.worldPort(), token), "gen");
        Long worldId = body.length >= 8 ? PacketReader.afterHash(body).u32() : null;
        c.game().log(String.format("world %s -> %s:%d, tokenA issued", worldId, host, ctx.worldPort()));
        ctx.mark(Milestone.WORLD_SELECT, c.id());
    }

    /** T1-1 PqWorldMoveIn (45 B): [u32 hash][u32 account][u8 1][u32 32][32 B tokenA]. */
    private void onWorldMoveIn(ClientConnection c, byte[] body) throws IOException {
        byte[] token = body.length >= 45 ? Arrays.copyOfRange(body, 13, 45) : null;
        boolean ok = ctx.tokens().check(token, TokenRegistry.Kind.WORLD);
        c.game().log("PqWorldMoveIn " + body.length + " B, tokenA " + (ok ? "MATCH" : "MISMATCH/absent (answered anyway)"));
        replyMark(c, "PrWorldMoveIn", Milestone.WORLD_MOVEIN);
    }

    private void onAuthLogin(ClientConnection c, byte[] body) throws IOException {
        reply(c, "PrAuthLogin");
        c.send("PrUserPin2Check", profile.pin2PreSend(), "fixture(presend " + ctx.config().pin2() + ")");
        ctx.mark(Milestone.AUTH, c.id());
    }

    // ---- character list / create / delete ----------------------------------------------------------------------------

    private void chaList(ClientConnection c) throws IOException {
        ActiveCharacter ac = ctx.character();
        int job = ctx.services().data().chaSelect().templateJob();
        List<byte[]> entries = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Account.Entry e : ac.account().characters()) {
            CharacterSave s = ac.saveOf(e.charId);
            if (s == null) {
                c.game().log("roster character " + e.charId + ": no save file - not listed");
                continue;
            }
            entries.add(CharacterListSerializer.entry(s, e.slot, e.delete != null, job));
            names.add(s.charId + " " + s.name + " L" + s.level + (e.delete != null ? " (deleting)" : ""));
        }
        c.send("PrChaList", CharacterListSerializer.prChaList(entries), "gen(character list: " + String.join(", ", names) + ")");
        ctx.mark(Milestone.CHA_LIST, c.id());
    }

    private void onCheckName(ClientConnection c, byte[] body) throws IOException {
        String name = body.length >= 8 ? PacketReader.afterHash(body).wstr() : "";
        boolean taken = ctx.character().account().nameTaken(name) || name.isBlank();
        c.send("PrChaCheckName", CharacterListSerializer.prChaCheckName(taken ? CharacterListSerializer.NAME_TAKEN : 0),
                "gen(name '" + name + "' " + (taken ? "in use" : "available") + ")");
    }

    private void onCreate(ClientConnection c, byte[] body) throws IOException {
        Account acc = ctx.character().account();
        Account.CreateResult r;
        CharacterFactory.CreateRequest req = null;
        try {
            req = CharacterFactory.CreateRequest.parse(body);
            r = acc.create(req);
        } catch (IllegalArgumentException | PacketFormatException e) {
            r = new Account.CreateResult(1, null, e.getClass().getSimpleName() + " " + e.getMessage());
        }
        if (r.save() == null) {
            c.send("PrChaCreate", CharacterListSerializer.prChaCreate(r.result(), new byte[0]), "gen(create refused: " + r.reason() + ")");
            return;
        }
        Account.Entry e = acc.find(r.save().charId);
        byte[] entry = CharacterListSerializer.entry(r.save(), e.slot, false, ctx.services().data().chaSelect().templateJob());
        c.send("PrChaCreate", CharacterListSerializer.prChaCreate(0, entry), String.format("gen(character created: %d %s job %d, class choice %d, %d items, skills %s)",
                r.save().charId, r.save().name, r.save().job, req.cls(), r.save().records.size(), r.save().skills.keySet()));
    }

    private static Long charRef(byte[] body) {
        return body.length >= 8 ? CharacterIdCodec.decode(body, 4) : null;
    }

    private void onDelete(ClientConnection c, byte[] body) throws IOException {
        Long cid = charRef(body);
        boolean ok = cid != null && ctx.character().account().markDelete(cid);
        c.send("PrChaDelete", CharacterListSerializer.prChaDelete(ok ? 0 : 1), "gen(character " + cid + " " + (ok ? "deletion pending" : "not on the roster") + ")");
    }

    private void onRestore(ClientConnection c, byte[] body) throws IOException {
        Long cid = charRef(body);
        boolean ok = cid != null && ctx.character().account().restore(cid);
        c.send("PrChaRestore", CharacterListSerializer.prChaRestore(ok ? 0 : 1), "gen(character " + cid + " deletion " + (ok ? "cancelled" : "not pending") + ")");
    }

    private void deleteComplete(ClientConnection c, byte[] body, String what) {
        Long cid = charRef(body);
        boolean ok = cid != null && ctx.character().account().finalizeDelete(cid);
        c.game().log(what + " " + cid + " -> " + (ok ? "removed (file kept in saves/deleted)" : "not pending"));
    }

    // ---- select / enter ----------------------------------------------------------------------------------------------

    private void onChaSelect(ClientConnection c, byte[] body) throws IOException {
        ActiveCharacter ac = ctx.character();
        Long cid = charRef(body);
        Account.Entry e = cid == null ? null : ac.account().find(cid);
        if (e != null && cid != ac.get().charId() && e.delete == null && ac.store().read(cid) != null) {
            ac.switchTo(cid);
        } else if (cid != null && cid != ac.get().charId()) {
            c.game().log("PqChaSelect character " + cid + ": " + (e != null ? "deletion pending" : "not on the roster") + " - keeping " + ac.get().charId());
        }
        if (ac.get().refreshVitality(java.time.LocalDate.now().toString())) {
            c.game().log("vitality: daily refill -> " + ac.get().vitality());
        }
        ac.save("character select");
        PlayerCharacter pc = ac.get();
        pc.setRiding(null, 0);
        c.game().setVehicleSync(!pc.vehicles().isEmpty());
        c.send("PrChaSelect", ac.chaSelect(), String.format("gen(character state: %s L%d exp %d money %d, %d items, quests %s, map %s)",
                pc.name(), pc.level(), pc.exp(), pc.inventory().money(), pc.inventory().occupied(), pc.quests().activeIds(), pc.savedMap()));
        ctx.mark(Milestone.CHA_SELECT, c.id());
        byte[] token = ctx.tokens().issue(TokenRegistry.Kind.GAME);
        c.send("PdChaMoveServer", LoginMessages.pdChaMoveServer(ctx.config().publicHost(), ctx.gamePort(), token), "gen");
        c.game().log(String.format("game server -> %s:%d, tokenB issued", ctx.config().publicHost(), ctx.gamePort()));
        ctx.mark(Milestone.MOVE_SERVER, c.id());
    }

    /** T1-1 PuChaEnterServer (41 B): [u32 hash][u8 1][u32 32][32 B tokenB] -> PdChaMoveZone of the saved map. */
    private void onEnterServer(ClientConnection c, byte[] body) {
        GameSession s = c.game();
        byte[] token = body.length >= 41 ? Arrays.copyOfRange(body, 9, 41) : null;
        boolean ok = ctx.tokens().check(token, TokenRegistry.Kind.GAME);
        s.log("PuChaEnterServer " + body.length + " B, tokenB " + (ok ? "MATCH" : "MISMATCH/absent (answered anyway)"));
        ctx.mark(ctx.hasReached(Milestone.CHA_OUT) ? Milestone.REENTER_SERVER : Milestone.ENTER_SERVER, c.id());
        s.buffs().dropLogoutBuffs();
        if (s.player().quests().expireRepeats(java.time.LocalDate.now().toEpochDay())) {
            s.log("repeatable quests: finished periods dropped at login (daily / weekly Thursday)");
        }
        scheduleMidnight(s);
        s.invasions().schedule();
        Navigation.Move mz = entryMoveZone(s);
        if (s.player().takeIntro() && CharacterFactory.START_MAP == MoveZone.mapId(mz.moveZone())) {
            mz = new Navigation.Move(withIntro(mz.moveZone()), mz.how() + " + airship intro (first entry of a new character)");
        }
        s.sendMoveZone(mz.moveZone(), false, mz.how());
        ctx.mark(Milestone.MOVE_ZONE, c.id());
    }

    /**
     * PdChaMoveZone on game-server entry (62 B entry form, T1 6/6): the saved map at the last position, else a captured
     * arrival into that map, else the map entry rule; a dungeon map (instance gone) -> its rebirthMapId town; a map that
     * cannot be entered -> the captured default entry (map 257).
     */
    private Navigation.Move entryMoveZone(GameSession s) {
        PlayerCharacter pc = s.player();
        Integer start = ctx.config().game().startMap();
        Long m = pc.savedMap() == null ? null : pc.savedMap().longValue();
        if (start != null && ctx.takeStartMap()) {
            m = start.longValue();
            pc.setSavedPos(null);
            s.log("--start-map " + start + " (test option) instead of the saved map " + pc.savedMap());
        }
        byte[] dflt = profile.reply("PdChaMoveZone");
        long dfltMap = MoveZone.mapId(dflt);
        Navigation nav = ctx.services().navigation();
        if (m != null && MapIds.isDungeon(m)) {
            MapState ms = ctx.services().world().map(m);
            Long town = ms != null && ms.rebirthKey() != null ? ctx.services().world().mapByKey(ms.rebirthKey()) : null;
            s.log(String.format("saved map 0x%X is a dungeon -> rebirthMapId %s (%s)", m, ms == null ? null : ms.rebirthKey(), town));
            m = town;
            pc.setSavedPos(null);
        }
        if (m == null) {
            return new Navigation.Move(withPlayer(dflt, s.playerId()), "fixture(entry map " + dfltMap + ", no saved map)");
        }
        if (m == dfltMap && pc.savedPos() == null) {
            return new Navigation.Move(withPlayer(dflt, s.playerId()), "fixture(entry map " + dfltMap + ")");
        }
        if (!nav.enterable(m)) {
            s.log("saved map " + m + ": not enterable - entering the default map instead");
            return new Navigation.Move(withPlayer(dflt, s.playerId()), "fixture(entry map " + dfltMap + "; saved map " + m + " not enterable)");
        }
        double[] arr = pc.savedPos();
        String what = "last position";
        if (arr == null) {
            for (var p : ctx.services().data().snapshots().portals().values()) {
                if (p.toMap() == m) {
                    var r = new PacketReader(p.moveZone(), 36);
                    arr = new double[] {r.f32(), r.f32(), r.f32()};
                    what = "captured arrival";
                    break;
                }
            }
        }
        Navigation.Move mv = nav.buildMoveZone(m, null, true, arr, s.playerId(), 0);
        if (mv.moveZone() == null) {
            s.log("saved map " + m + ": " + mv.how() + " - entering the default map instead");
            return new Navigation.Move(withPlayer(dflt, s.playerId()), "fixture(entry map " + dfltMap + "; saved map " + m + " not enterable)");
        }
        PacketReader r = new PacketReader(mv.moveZone(), 36);
        return new Navigation.Move(mv.moveZone(), String.format("built(saved map %d at %s %.2f,%.2f,%.2f)", m, arr != null ? what : mv.how(), r.f32(), r.f32(),
                r.f32()));
    }

    /**
     * local midnight while playing: the daily repeatable quests open again - PdClearDailyQuest (empty body, T3 1/1 at
     * 00:00:11) and the server's period list cleared (weekly ones on a Thursday). WORK.md 4.66.
     */
    private static void scheduleMidnight(GameSession s) {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        double secs = java.time.Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMillis() / 1000.0 + 1.0;
        s.after(secs, () -> {
            if (s.closed()) {
                return;
            }
            s.player().quests().clearDaily(java.time.LocalDate.now().toEpochDay());
            s.send("PdClearDailyQuest", PacketWriter.message("PdClearDailyQuest").toBytes(), "gen(midnight: daily quests open again, T3 form)");
            scheduleMidnight(s);
        });
    }

    /**
     * the entry form's tail [u8 1][u8][u8][u8 planet 0][u8 +78][u8 +79] with the new-character values: T1's first entry
     * of a new character (1/1, map 257 stop0) ends 01 01 00 00 00 01 where every other T1 entry ends 01 00 00 00 00 00,
     * T3's four new characters 01 01 00 00 01 01 - the client's airship intro (T3 '새 캐릭터 첫 접속 비행선 컷신'). LIKELY.
     */
    static byte[] withIntro(byte[] mz) {
        int n = mz.length;
        if (n < 6 || mz[n - 6] != 1 || mz[n - 3] != 0) {
            return mz;
        }
        byte[] b = mz.clone();
        b[n - 5] = 1;
        b[n - 1] = 1;
        return b;
    }

    /** the captured default entry with this session's character id (+28). */
    private static byte[] withPlayer(byte[] mz, long playerId) {
        byte[] b = mz.clone();
        byte[] id = new PacketWriter(4).u32(playerId).toBytes();
        System.arraycopy(id, 0, b, 28, 4);
        return b;
    }

    /**
     * PuChaMoveZoneAck [zoneKey]: the map content (entry batch), then the zone's monsters / reactors / breakables, the
     * relog / revive / death states, buffs and vehicles again, regeneration and sight checks.
     */
    void onZoneAck(GameSession s, byte[] body) {
        s.regions().clear("map change");
        if (s.planetPending() && body.length >= 8 && new PacketReader(body, 4).u32() == 3) {
            s.planets().ack();
            return;
        }
        if (s.rooms().pending() && body.length >= 8 && new PacketReader(body, 4).u32() == 5) {
            s.rooms().ack();
            return;
        }
        s.setInPlanet(false);
        byte[] mz = s.moveZone() != null ? s.moveZone() : profile.reply("PdChaMoveZone");
        byte[] key = body.length >= 20 ? Arrays.copyOfRange(body, 4, 20) : new byte[0];
        boolean same = Arrays.equals(key, MoveZone.zoneKey(mz));
        long m = MoveZone.mapId(mz);
        s.log(String.format("PuChaMoveZoneAck zoneKey %s (map %d)", same ? "MATCH" : "DIFFERENT", m));
        if (s.viaPortal()) {
            s.mark("PORTAL_ZONE_ACK");
        } else {
            ctx.mark(ctx.hasReached(Milestone.CHA_OUT) ? Milestone.REENTER_ZONE_ACK : Milestone.ZONE_ACK, s.id());
        }
        long clock = ctx.clock().tickMs();
        List<MapEntry.Packet> batch = ctx.config().game().entryBatch() ? ctx.services().mapEntry().packets(m, clock) : List.of();
        for (MapEntry.Packet p : batch) {
            s.send(p.cls(), p.body(), "entry-batch map " + m + ": " + p.source());
        }
        int gen = s.nextZone();
        ctx.setGameConnection(s);
        s.monsters().zoneChanged();
        s.zoneMonsters().clear();
        if (ctx.config().game().entryBatch()) {
            s.zoneMonsters().putAll(ctx.services().mapEntry().zoneMonsters(m));
            s.reactors().reset(ctx.services().mapEntry().zoneReactors(m));
        } else {
            s.reactors().reset(Map.of());
        }
        MapState wm = ctx.services().world().map(m);
        s.resetBreakables(wm != null && !ctx.services().navigation().hasSnapshot(m) ? wm.breakables() : List.of());
        s.ground().clear();                       // the client drops the previous map's ground items
        s.setCurMap(m);
        s.setPlayerTrack(null);
        s.buffs().breakBy(MapIds.isDungeon(m) ? BuffData.BROKEN_ON_INDUN : BuffData.BROKEN_ON_NORMAL_ZONE,
                MapIds.isDungeon(m) ? "dungeon map " + m : "normal map " + m);
        double[] arrive = MoveZone.pos(mz);
        if (arrive != null) {
            s.setPlayerPos(new double[] {arrive[0] * 4, arrive[1] * 4});   // until the client's first position report
        }
        s.monsters().collision().resetEntities(m);
        int walls = 0;
        for (Reactors.Live r : s.reactors().all().values()) {
            walls += s.reactors().walls(r);
        }
        if (walls > 0) {
            s.log("COLLISION map " + m + ": " + walls + " reactor walls (state models)");
        }
        s.reactors().autostart(s.reactors().all(), true);
        // fun event reactors (FunEventTableLocal Spawner: 스쿨플래닛 포털 15080264 on n8:1, WORK.md 4.106)
        for (dev.everplanet.server.world.FunEventData.Spawn fe : ctx.services().world().data().funEvents().spawnsOn(m, true)) {
            s.reactors().spawnReactorAt(fe.id(), new double[] {fe.pos()[0] * 4, fe.pos()[1] * 4}, fe.pos()[2], 0);
        }
        s.invasions().zoneEntered();
        PlayerCharacter pc = s.player();
        if (pc.savedMap() == null || pc.savedMap() != m || s.viaPortal()) {
            pc.setSavedPos(null);
        }
        pc.setSavedMap((int) m);
        double[] revive = s.takeRevivePos();
        if (revive != null) {
            pc.setSavedPos(revive);          // revive arrival = the relog position until the first PuChaPosNotify here
            s.mark("REVIVE_ZONE_ACK");
        } else if (pc.isDead()) {
            // entered while dead (left with the revive window open): T1 behaviour UNKNOWN -> the window again
            s.log("[DEATH] entered map " + m + " while dead - revive window re-opened (localhost choice)");
            s.send("PdOpenRebirthDlg", GameMessages.openRebirthDialog(0), "gen(revive window again after relog, localhost choice)");
        }
        s.dungeons().zoneAck(m);
        s.towers().zoneAck(m);
        s.buffs().resyncAfterZone("zone ack map " + m);
        ItemHandlers.expireItems(s, null);                  // dated items that ran out while away / in the last zone
        ItemHandlers.unlockItems(s, null);
        ItemHandlers.expireVehicles(s, null);
        if (pc.fp() > 0 && ctx.config().game().fp()) {
            s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), null, null, pc.fp()), "gen(bubbles again after zone ack: FP " + pc.fp() + ")");
        }
        if (!s.regenStarted()) {
            s.setRegenStarted();
            s.vitals().startRegen();
            s.monsters().startSightLoop();
        }
        if (!s.rebirthUsesSent()) {
            s.setRebirthUsesSent();
            s.vitals().sendRebirthUses("login");
        }
        if (s.vehicleSync()) {
            // T2: PdVehicleAcquired for the owned vehicles after every login (5/5), the vehicle window needs it
            s.setVehicleSync(false);
            MonsterCardHandlers.resend(s);                   // the card book of the save (once per login, like the vehicles)
            s.pets().resend();                               // the 버디몬 bag and hatcheries of the save
            for (long v : pc.vehicles()) {
                s.send("PdVehicleAcquired", GameMessages.vehicleAcquired(v, pc.vehicleExpire(v)), "gen(owned vehicle " + v + ", T2 login form)");
            }
        }
        if (ctx.config().game().monsterMove() && !s.zoneMonsters().isEmpty()) {
            s.monsters().start(gen);
        }
        s.minions().zoneEntered(gen);
        s.guardians().zoneEntered();
        s.pets().zoneEntered();
        s.npcWalkers().zoneEntered(gen);
    }
}
