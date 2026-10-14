package dev.everplanet.server.game;

import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.room.RoomData;
import dev.everplanet.server.world.Navigation;
import dev.everplanet.server.world.WorldMessages;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Rooms (좀비 모드 lobby maps) at the level the T3 server reached (2nd capture 2666 .. 3094): one player, no zombie
 * game (RdZombie needs 6..8 players; T3 never ran monsters / roles either).
 * <pre>
 * PuEnterRoom [u32 type][u32 0][wstr title][wstr password][u32 1]
 *   -> PdIncLimitedZoneEnterCount [u32 4][u32 type], PdStatArchive (room member 1), PdChaMoveZone zoneKey [5][type][1][0]
 *      map 0xC00000 | type << 8 | 1 at the first stage's '#start'
 *   PuChaMoveZoneAck [5][type][1][0] -> PdRoomPlayerList [u32 master][n] ([u32 member][wstr name][u8 10][14 B 0]) x n,
 *      PdRoomMyPlayStateChanged [12 B 0], PdStatArchive (member 1, mask byte 10 0x06 [01][01])
 * PuRoomTryChangeMap [u32 stage] -> PdRoomPlayerChanged (byte 6 after the name = 1), PdRoomChangeMap [zoneKey][stage]
 *      [f32 x, y, z]; PuRoomChangeMapAck [zoneKey][stage] -> list + play state + archive again
 * PuRoomPlayerChange [member][wstr name][u8][u8 team][13 B] -> PdRoomPlayerChanged (the same body, T3 3/3)
 * PuLeaveRoom -> PdStatArchive (player, mask byte 10 0x06), PdOverrideQuickSlot [1][-1], PdChaMoveZone back
 * </pre>
 * Member id 1 and the two archive forms are T3's (their bits UNKNOWN). Stage maps' reactors (jump pads) are not sent
 * (T3 sent some; room maps have no map number in the map catalog) - GUESS that the maps work without them.
 */
public final class Rooms {

    static final long MEMBER = 1;
    private static final byte[] MASK_ENTER = HexFormat.of().parseHex("000000000000000003000200000000");
    private static final byte[] MASK_STATE = HexFormat.of().parseHex("000000000000000000000600000000");

    private final GameSession s;
    private int type;
    private int stage;
    private boolean pending;
    private Long originMap;
    private double[] originPos;

    Rooms(GameSession s) {
        this.s = s;
    }

    public boolean inRoom() {
        return type != 0;
    }

    boolean pending() {
        return pending;
    }

    static byte[] zoneKey(int type) {
        return new PacketWriter(16).u32(5).u32(type).u32(1).u32(0).toBytes();
    }

    static byte[] enterArchive() {
        return PacketWriter.message("PdStatArchive").bytes(MASK_ENTER).u8(0).u32(MEMBER).zeros(8).toBytes();
    }

    static byte[] stateArchive(long entity) {
        return PacketWriter.message("PdStatArchive").bytes(MASK_STATE).u8(0).u32(entity).u8(1).u8(1).toBytes();
    }

    static byte[] playerList(String name, int look) {
        return PacketWriter.message("PdRoomPlayerList").u32(MEMBER).u32(1).u32(MEMBER).wstr(name).u8(look).zeros(14).toBytes();
    }

    static byte[] playerChanged(String name, int look, boolean loading) {
        return PacketWriter.message("PdRoomPlayerChanged").u32(MEMBER).wstr(name).u8(look).zeros(5).u8(loading ? 1 : 0).zeros(8).toBytes();
    }

    static byte[] changeMap(int type, int stage, double[] p) {
        return PacketWriter.message("PdRoomChangeMap").bytes(zoneKey(type)).u32(stage).f32((float) p[0]).f32((float) p[1]).f32((float) p[2]).toBytes();
    }

    void enter(byte[] body) {
        PacketReader r = new PacketReader(body, 4);
        int t = (int) r.u32();
        List<RoomData.Stage> stages = s.data().rooms().stages(t);
        if (stages.isEmpty() || stages.get(0).start() == null || inRoom()) {
            s.log("PuEnterRoom type " + t + ": " + (inRoom() ? "already in a room" : "no room data for this type") + " - not answered");
            return;
        }
        type = t;
        stage = stages.get(0).id();
        pending = true;
        originMap = s.curMap();
        originPos = s.player().savedPos();
        long map = 0xC00000L | (long) t << 8 | 1;
        byte[] mz = WorldMessages.moveZone(map, s.playerId(), stages.get(0).start(), s.ctx().clock().zoneTick(0), WorldMessages.MZ_TAIL_PORTAL);
        System.arraycopy(zoneKey(t), 0, mz, 4, 16);
        s.send("PdIncLimitedZoneEnterCount", PacketWriter.message("PdIncLimitedZoneEnterCount").u32(4).u32(t).toBytes(), "gen(room enter count, T3 form)");
        s.send("PdStatArchive", enterArchive(), "gen(room member 1, T3 form)");
        s.sendMoveZone(mz, true, "gen(room " + t + " stage " + stage + " '" + stages.get(0).name() + "', map 0x" + Long.toHexString(map) + ", T3 form)");
        s.mark("ROOM_ENTER");
    }

    /** the zone ack of the room map (zoneKey [5][type][1][0]). */
    void ack() {
        pending = false;
        s.nextZone();
        s.setCurMap(null);
        s.zoneMonsters().clear();
        s.reactors().all().clear();
        s.setPlayerTrack(null);
        sendState("room ack");
    }

    private void sendState(String why) {
        s.send("PdRoomPlayerList", playerList(s.player().name(), look()), "gen(" + why + ": room players, T3 form)");
        s.send("PdRoomMyPlayStateChanged", PacketWriter.message("PdRoomMyPlayStateChanged").zeros(12).toBytes(), "gen(room play state)");
        s.send("PdStatArchive", stateArchive(MEMBER), "gen(room member state, T3 form)");
    }

    /** the byte after the name: T3 10 in the room of type 1, 7 in type 3 (meaning UNKNOWN). */
    private int look() {
        return type == 1 ? 10 : 7;
    }

    void tryChangeMap(byte[] body) {
        int st = body.length >= 8 ? (int) new PacketReader(body, 4).u32() : 0;
        RoomData.Stage g = inRoom() ? s.data().rooms().stage(type, st) : null;
        if (g == null || g.start() == null) {
            s.log("PuRoomTryChangeMap " + st + ": no such stage - not answered");
            return;
        }
        stage = st;
        s.send("PdRoomPlayerChanged", playerChanged(s.player().name(), look(), true), "gen(room member loading)");
        s.send("PdRoomChangeMap", changeMap(type, st, g.start()), "gen(room stage " + st + " '" + g.name() + "' " + g.mapPath() + ", T3 form)");
    }

    void changeMapAck() {
        if (inRoom()) {
            s.reactors().all().clear();
            sendState("room stage " + stage);
        }
    }

    void playerChange(byte[] body) {
        if (inRoom()) {
            s.send("PdRoomPlayerChanged", PacketWriter.message("PdRoomPlayerChanged").bytes(Arrays.copyOfRange(body, 4, body.length)).toBytes(),
                    "gen(room member change echoed, T3 form)");
        }
    }

    void leave() {
        if (!inRoom()) {
            s.log("PuLeaveRoom: not in a room");
            return;
        }
        type = 0;
        pending = false;
        s.send("PdStatArchive", stateArchive(s.playerId()), "gen(room leave state, T3 form)");
        s.send("PdOverrideQuickSlot", PacketWriter.message("PdOverrideQuickSlot").u32(1).i32(-1).toBytes(), "gen(quick slot override off, T3 form)");
        long dest = originMap != null ? originMap : 259;
        Navigation.Move mv = s.services().navigation().buildMoveZone(dest, null, false, originPos, s.playerId(), 0);
        if (mv.moveZone() == null) {
            s.log("room leave -> " + dest + ": " + mv.how());
            return;
        }
        s.sendMoveZone(mv.moveZone(), true, "gen(room leave -> map " + dest + ")");
    }
}
