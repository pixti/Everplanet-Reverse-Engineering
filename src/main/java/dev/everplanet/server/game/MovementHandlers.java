package dev.everplanet.server.game;

import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.collision.ServerCollision;
import dev.everplanet.server.dungeon.DungeonData;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.planet.PlanetData;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.BuffData;
import dev.everplanet.server.world.AtlasData;
import dev.everplanet.server.world.MapFile;
import dev.everplanet.server.world.MapIds;
import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.Navigation;
import dev.everplanet.server.world.Spawns;
import dev.everplanet.server.world.World;
import dev.everplanet.server.world.WorldMessages;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Where the player is and how he moves between maps (Python reference ep_server.Conn: on_PuChaPosNotify,
 * on_PuEnterPortal, on_PqWayPoint, on_PuCharUseSkill_Warp, on_PqChaTransport, on_PuChaMoveSceneProgress,
 * on_PuChaEsNotify, on_PuCharRebirth, planet and dungeon requests).
 */
public final class MovementHandlers {

    /** a position report this far (m) from the last one ends the brokenByMove buffs (sitting etc., T3 #287 / #413). */
    private static final double MOVE_BREAK_M = 0.3;

    /** PuCharRebirth [u32 kind] = the K revive window buttons (Rebirth.bml order, K 0x9e6d07 loop from 1). */
    static final int TOWN = 1;
    static final int HERE = 2;
    static final int WAYPOINT = 3;
    static final int LAYER = 4;
    static final int DUNGEON = 5;
    static final int ENTRANCE = 6;
    static final int START = 7;

    public void register(MessageDispatcher d) {
        d.register("PuChaPosNotify", (c, b) -> position(c.game(), b))
                .register("PuEnterPortal", (c, b) -> portal(c.game(), b))
                .register("PqWayPoint", (c, b) -> wayPoint(c.game(), b))
                .register("PuWarpPointRun", (c, b) -> warpPointRun(c.game(), b))
                .register("PuCharUseSkill_Warp", (c, b) -> warpSkill(c.game(), b))
                .register("PqChaTransport", (c, b) -> transport(c.game(), b))
                .register("PuChaMoveSceneProgress", (c, b) -> sceneProgress(c.game(), b))
                .register("PuChaEsNotify", (c, b) -> esNotify(c.game(), b))
                .register("PuCharRebirth", (c, b) -> rebirth(c.game(), b))
                .register("PuStuckOut", (c, b) -> stuckOut(c.game(), b))
                .register("PuPlanetEnter", (c, b) -> c.game().planets().enter(PlanetData.enterOwner(b)))
                .register("PqPlanetLeave", (c, b) -> c.game().planets().leave())
                .register("PqPlanetCreate", (c, b) -> c.game().planets().create(b))
                .register("PqPlanetLevelUp", (c, b) -> c.game().planets().levelUp())
                .register("PuPlanetAreaChange", (c, b) -> c.game().planets().areaChange(b))
                .register("PuPlanetGradeUp", (c, b) -> c.game().planets().gradeUp())
                .register("PqPlanetBoardDelete", (c, b) -> c.game().planets().boardDelete(b))
                .register("PuPlanetEnterByCname", (c, b) -> c.game().planets().enterByName(b))
                .register("PuPlanetFurniAction", (c, b) -> c.game().planets().furnitureAction(b))
                .register("PuPlanetFurniLift", (c, b) -> c.game().planets().furnitureLift(b))
                .register("PuPlanetFurniChange", (c, b) -> c.game().planets().furnitureChange(b))
                .register("PqPlanetDeployingFurniRecall", (c, b) -> c.game().planets().furnitureRecall(b, false))
                .register("PqPlanetFurniBatchRecall", (c, b) -> c.game().planets().furnitureRecall(b, true))
                .register("PuEnterRoom", (c, b) -> c.game().rooms().enter(b))
                .register("PuRoomTryChangeMap", (c, b) -> c.game().rooms().tryChangeMap(b))
                .register("PuRoomChangeMapAck", (c, b) -> c.game().rooms().changeMapAck())
                .register("PuRoomPlayerChange", (c, b) -> c.game().rooms().playerChange(b))
                .register("PuLeaveRoom", (c, b) -> c.game().rooms().leave())
                .register("PqPlanetChangeFlag", (c, b) -> c.game().planets().changeFlag(b))
                .register("PqPlanetMemberAdd", (c, b) -> c.game().planets().memberAdd(b))
                .register("PqPlanetAreaCommand", (c, b) -> c.game().planets().areaCommand(b))
                .register("PqPlanetFurniAdd", (c, b) -> c.game().planets().furnitureAdd(b))
                .register("PqInvenDeposit", (c, b) -> c.game().planets().vault(b, "PrInvenDeposit", true))
                .register("PqInvenWithdraw", (c, b) -> c.game().planets().vault(b, "PrInvenWithdraw", false))
                .register("PqPlanetBoardLoad", (c, b) -> c.game().planets().boardLoad(b.length >= 8 ? new PacketReader(b, 4).u32() : 0))
                .register("PqPlanetBoardPost", (c, b) -> c.game().planets().boardPost(b))
                .register("PqPlanetGetRanking", (c, b) -> c.game().planets().ranking(b.length >= 8 ? (int) new PacketReader(b, 4).u32() : 0))
                .register("PqResetIndun", (c, b) -> {
                    // T3 3/3: echo + 0. localhost keeps no per-dungeon entry limit, so there is nothing to reset
                    long v = b.length >= 8 ? new PacketReader(b, 4).u32() : 0;
                    c.game().dungeons().forgetLeft();
                    c.game().send("PrResetIndun", GameMessages.resetIndun(v), String.format("gen(dungeon reset 0x%08X, T3 form: the left instance is gone)", v));
                })
                .register("PqQueryDungeonStatus", (c, b) -> {
                    long dun = b.length >= 8 ? new PacketReader(b, 4).u32() : 0;
                    c.game().send("PrQueryDungeonStatus", c.game().dungeons().status(dun), "gen(dungeon " + dun + " status)");
                })
                .register("PuEnterDungeon", (c, b) -> {
                    if (b.length >= 16) {
                        PacketReader r = new PacketReader(b, 4);
                        c.game().dungeons().enter(r.u32(), r.u32(), r.u32());
                    }
                });
    }

    // ---- position -------------------------------------------------------------------------------------------------------

    /**
     * PuChaPosNotify (35 B): [u32 tick][u16][u8][f32][u8 dir +10][..][u16 x][u16 y][u16 z] - x, y = world x 100
     * (packet units = value / 25, CONFIRMED = the PcIntelMoveApproach target 21/21); z = (u16 - 0x8000) / 100 (LIKELY).
     * The last position is the relog position (CONFIRMED 2/2).
     */
    void position(GameSession s, byte[] body) {
        if (body.length < 21) {
            return;
        }
        s.monsters().homingTick();
        PacketReader r = new PacketReader(body, 17);
        int x = r.u16();
        int y = r.u16();
        s.setPlayerPos(new double[] {x / 25.0, y / 25.0});
        s.setPlayerDir(body[10] & 0xff);
        if (body.length >= 17) {
            int[] post = {body[15] & 0xff, body[16] & 0xff};
            int[] old = s.posture();
            if (old == null || old[0] != post[0] || old[1] != post[1]) {
                s.log(String.format("POSTURE bytes +15 %d +16 %d (was %s)", post[0], post[1], old == null ? null : old[0] + "," + old[1]));
                s.setPosture(post);
            }
        }
        if (body.length >= 23 && s.curMap() != null && !s.inPlanet()) {
            int z = r.u16();
            double[] p = {x / 100.0, y / 100.0, (z - 0x8000) / 100.0};
            double[] was = s.playerTrack();
            if (was != null && Math.hypot(p[0] - was[0], p[1] - was[1]) > MOVE_BREAK_M) {
                s.buffs().breakBy(BuffData.BROKEN_BY_MOVE, "moved");
            }
            s.player().setSavedPos(p);
            // the client collides the player itself; a move through a wall is only logged (no correction packet known)
            if (s.options().playerCollisionLog() && s.services().collision() instanceof ServerCollision sc) {
                sc.checkPlayerStep(s.curMap(), s.playerTrack(), p, s::log);
            }
            s.setPlayerTrack(p);
        }
        s.monsters().positionReport();
    }

    // ---- portals ---------------------------------------------------------------------------------------------------------

    /**
     * PuEnterPortal [u32 portal] -> PdChaMoveZone of the destination (73 B portal form): the map file targetMapId (13/13
     * captured moves), arrival = the captured position or the back-portal rule. Hub portals (LIKELY by attribute names):
     * a town's hubSave portal leads to the Rhodon hub and remembers the town; the hub's hubLoad portal returns there.
     */
    void portal(GameSession s, byte[] body) {
        long inst = body.length >= 8 ? new PacketReader(body, 4).u32() : 0;
        if (s.dungeons().portal(inst)) {
            return;
        }
        Object[] sp = s.reactors().scriptPortals.get(inst);
        if (sp != null) {
            long dest = (Long) sp[0];
            MapState dm = s.services().world().map(dest);
            double[] at = dm == null ? null : dm.dummyPos((String) sp[1]);
            Navigation.Move mv = s.services().navigation().buildMoveZone(dest, s.curMap(), false, at, s.playerId(), 0);
            if (mv.moveZone() == null) {
                s.log(String.format("PuEnterPortal 0x%08X (script portal) -> map %d: %s", inst, dest, mv.how()));
                return;
            }
            s.sendMoveZone(mv.moveZone(), true, String.format("gen(script portal 0x%08X -> map %d %s)", inst, dest, sp[1]));
            return;
        }
        Navigation nav = s.services().navigation();
        World world = s.services().world();
        Long src = s.curMap() != null ? s.curMap() : nav.portalSrc(inst);
        Spawns.Portal wp = world.portal(inst);
        byte[] mz = null;
        String source = null;
        if (wp != null) {
            Long dest = wp.targetMap() == null ? null : wp.targetMap().longValue();
            double[] hubPos = null;
            String hubHow = "";
            if ("hubSave".equals(wp.portalType())) {
                s.player().setHubOrigin(src == null ? null : src.intValue());
                if (src != null) {
                    // T3 3/3: the town to come back to, right after the hub portal request
                    s.send("PdHubReturnMapId", PacketWriter.message("PdHubReturnMapId").u32(src).toBytes(), "gen(hub return map " + src + ", T3 form)");
                }
                MapState hm = dest == null ? null : world.map(dest);
                Spawns.Portal hp = hm == null ? null : hm.hubPortal("hubLoad");
                if (hp != null) {
                    hubPos = hm.near(hp.pos());
                    hubHow = "hub rule(near hubLoad portal, LIKELY)";
                }
            } else if ("hubLoad".equals(wp.portalType())) {
                Integer origin = s.player().hubOrigin();
                if (origin != null) {
                    dest = origin.longValue();
                }
                MapState om = dest == null ? null : world.map(dest);
                Spawns.Portal hp = om == null ? null : om.hubPortal("hubSave");
                if (hp != null) {
                    hubPos = om.near(hp.pos());
                    hubHow = "hub rule(back to " + (origin != null ? "saved origin" : "default targetMapId") + " near its hubSave portal, LIKELY)";
                }
            }
            if (dest == null) {
                s.log(String.format("PuEnterPortal 0x%08X: target %s is not a field map (instance dungeon / other: UNKNOWN) - not answered", inst, wp.targetRaw()));
                return;
            }
            if (!nav.enterable(dest)) {
                s.log(String.format("PuEnterPortal 0x%08X -> map %d: not enterable - not answered", inst, dest));
                return;
            }
            Navigation.Move mv;
            String how;
            if (hubPos != null && src != null && !nav.hasCapturedArrival(src, dest)) {
                mv = nav.buildMoveZone(dest, src, false, hubPos, s.playerId(), 0);
                how = hubHow;
            } else {
                mv = nav.buildMoveZone(dest, src, false, null, s.playerId(), 0);
                how = mv.how();
            }
            mz = mv.moveZone();
            if (mz != null) {
                PacketReader r = new PacketReader(mz, 36);
                byte[] cap = nav.capturedMove(inst, s.playerId());
                source = String.format("world(portal 0x%08X map %s -> %d %s, arrive %.3f,%.3f,%.3f %s%s)", inst, src, dest, wp.targetRaw(),
                        r.f32(), r.f32(), r.f32(), how, cap == null ? "" : sameExceptField2(cap, mz) ? "; = capture" : "; capture differs");
            }
        } else if (s.options().portalGeneral()) {
            Long dest = nav.portalDest(inst);
            if (dest != null && nav.enterable(dest)) {
                Navigation.Move mv = nav.buildMoveZone(dest, src, false, null, s.playerId(), 0);
                mz = mv.moveZone();
                source = String.format("built(portal 0x%08X map %s -> %d, %s)", inst, src, dest, mv.how());
            }
        }
        if (mz == null) {
            s.log(String.format("PuEnterPortal 0x%08X: no captured/known destination for this portal - not answered", inst));
            return;
        }
        s.sendMoveZone(mz, true, source);
        s.mark("PORTAL_MOVE");
    }

    private static boolean sameExceptField2(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if ((i < 24 || i >= 28) && a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    // ---- travel point / warp skills ------------------------------------------------------------------------------------

    /** PqWayPoint [u32 map] (record board 'save') -> PrWayPoint [u32 0][u32 map] (T1 1/1). */
    void wayPoint(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        long m = new PacketReader(body, 4).u32();
        if (s.services().world().map(m) == null) {
            s.log("PqWayPoint map " + m + ": unknown map - not answered");
            return;
        }
        s.player().setWaypoint((int) m);
        s.send("PrWayPoint", PacketWriter.message("PrWayPoint").u32(0).u32(m).toBytes(), "gen(travel point saved: map " + m + ", T1 form)");
        s.save("travel point");
    }

    /**
     * PuCharUseSkill_Warp [u64 skill][u32 tick][u32 1000][u32 0] -> PdSkillCast + (counted use) PdChangeLevel [byte11 0x80]
     * [uses left] + PdChaMoveZone to the destination's '#start' (T1 2/2). SrWarp [1, 1] = the saved travel point (5 uses,
     * the 30 min refill UNKNOWN), [3, 2, map] = a fixed map (LIKELY, no capture).
     */
    void warpSkill(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PlayerCharacter pc = s.player();
        long skill64 = new PacketReader(body, 4).u64();
        long sk = skill64 & 0xffffffffL;
        List<Long> wv = s.data().skills().srWarp(sk, (int) (skill64 >>> 32));
        if (pc.isDead() || wv == null) {
            s.log("PuCharUseSkill_Warp " + sk + ": " + (pc.isDead() ? "dead" : "no SrWarp") + " - not answered");
            return;
        }
        boolean counted = !wv.isEmpty() && Long.valueOf(1).equals(wv.get(0));
        Long dest;
        if (counted) {
            dest = pc.waypoint() == null ? null : pc.waypoint().longValue();
            if (dest == null) {
                s.log("PuCharUseSkill_Warp " + sk + ": no travel point saved (PqWayPoint) - not answered (refusal UNKNOWN)");
                return;
            }
            if (pc.waypointUses() <= 0) {
                s.log("PuCharUseSkill_Warp " + sk + ": 0 uses left - not answered (30 min refill / refusal UNKNOWN)");
                return;
            }
        } else if (!wv.isEmpty() && Long.valueOf(3).equals(wv.get(0)) && wv.size() >= 3) {
            dest = wv.get(2);
        } else {
            s.log("PuCharUseSkill_Warp " + sk + ": SrWarp form " + wv + " UNKNOWN - not answered");
            return;
        }
        MapState ms = s.services().world().map(dest);
        MapState.Placement p = ms == null ? new MapState.Placement(null, "unknown map") : ms.startPos();
        if (p.pos() == null || !s.services().navigation().enterable(dest)) {
            s.log("PuCharUseSkill_Warp " + sk + " -> map " + dest + ": " + (p.pos() == null ? p.how() : "not enterable") + " - not answered");
            return;
        }
        Navigation.Move mv = s.services().navigation().buildMoveZone(dest, s.curMap(), false, p.pos(), s.playerId(), 0);
        if (mv.moveZone() == null) {
            return;
        }
        s.send("PdSkillCast", GameMessages.skillCast(s.playerId(), skill64, 0xff, s.buffs().castPos()), "gen(warp skill " + sk + ")");
        if (counted) {
            pc.setWaypointUses(pc.waypointUses() - 1);
            s.send("PdChangeLevel", StatArchive.changeLevelField(11, 0x80, new byte[] {(byte) pc.waypointUses()}),
                    "gen(travel receiver uses left " + pc.waypointUses() + ", T1 form)");
        }
        s.sendMoveZone(mv.moveZone(), true, "gen(warp skill " + sk + " -> map " + dest + ", " + p.how() + ")");
        s.mark("WARP");
        s.save("warp");
    }

    /**
     * 순간이동 장치 (WORK.md 4.104): PuWarpPointRun [u32 destination map][u32 device slot] (K 0x6e17e5: activity +0x15c / +0x138,
     * sent when the use-item cast ends; the map list window 0xa518a0 checks 'theSamePlace' and, for ItemClass 111 행성 내
     * 순간이동 장치, the same planet = map byte 1). The device (ItemClass 110 / 111) is used up unless reusable (b18 이용권);
     * the move goes to the map's '#start' like the warp skills. No answer message exists (Pu); a refused run is only logged.
     */
    void warpPointRun(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long dest = r.u32();
        int slot = (int) r.u32();
        PlayerCharacter pc = s.player();
        Long item = pc.inventory().itemAt(slot);
        Integer cls = item == null ? null : s.data().items().itemClass(item);
        if (pc.isDead() || cls == null || cls != 110 && cls != 111) {
            s.log("PuWarpPointRun map " + dest + " slot " + slot + ": " + (pc.isDead() ? "dead" : "no warp device (" + item + ")") + " - not run");
            return;
        }
        long cur = s.curMap() == null ? -1 : s.curMap();
        if (cls == 111 && ((dest >> 8) & 0xff) != ((cur >> 8) & 0xff)) {
            s.log("PuWarpPointRun map " + dest + ": other planet with a planet device - not run");
            return;
        }
        MapState ms = s.services().world().map(dest);
        MapState.Placement p = ms == null ? new MapState.Placement(null, "unknown map") : ms.startPos();
        if (p.pos() == null || !s.services().navigation().enterable(dest) || dest == cur) {
            s.log("PuWarpPointRun -> map " + dest + ": " + (p.pos() == null ? p.how() : dest == cur ? "same map" : "not enterable") + " - not run");
            return;
        }
        Navigation.Move mv = s.services().navigation().buildMoveZone(dest, s.curMap(), false, p.pos(), s.playerId(), 0);
        if (mv.moveZone() == null) {
            return;
        }
        if (!s.data().items().reusable(item)) {
            s.send("PdStatArchive", StatArchive.inventory(s.playerId(), pc.inventory().remove(slot, 1).entries()), "gen(warp device " + item + " used)");
        }
        s.sendMoveZone(mv.moveZone(), true, "gen(warp device " + item + " -> map " + dest + ", " + p.how() + ")");
        s.mark("WARP");
        s.save("warp device");
    }

    // ---- balloon / airship -----------------------------------------------------------------------------------------------

    void transport(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long from = r.u32();
        long to = r.u32();
        PlayerCharacter pc = s.player();
        AtlasData atlas = s.services().atlas();
        AtlasData.Route rt = atlas.route(from, to);
        AtlasData.StopTarget dt = atlas.stopTarget(s.services().world(), to);
        AtlasData.StopTarget st = atlas.stopTarget(s.services().world(), from);
        // refusals: PrChaTransport [u32 code][16 B] - the K handler 0x7a1db0 applies the block and closes the route window on 0,
        // shows the code's message otherwise (CONFIRMED)
        int code = rt == null || dt == null || dt.mapId() == null || dt.pos() == null || st == null || st.pos() == null
                || !s.services().navigation().enterable(dt.mapId()) ? ResultCodes.ZONE_ENTER_NOT_EXIST
                : pc.isDead() ? ResultCodes.CANNOT_WHEN_DEAD
                : pc.inventory().money() < rt.cost() ? ResultCodes.NOT_ENOUGH_MONEY : ResultCodes.SUCCESS;
        if (code != ResultCodes.SUCCESS) {
            s.send("PrChaTransport", PacketWriter.message("PrChaTransport").u32(code).zeros(16).toBytes(),
                    "gen(route " + from + " -> " + to + " refused " + code + (rt == null ? ": no AtlasDb line" : code == ResultCodes.NOT_ENOUGH_MONEY
                            ? ": money " + pc.inventory().money() + " < fare " + rt.cost() : "") + ")");
            return;
        }
        long pid = s.playerId();
        s.send("PrChaTransport", PacketWriter.message("PrChaTransport").zeros(20).toBytes(), "gen(route " + from + " -> " + to + " accepted)");
        s.send("PdChangeLevel", StatArchive.changeLevelInventory(List.of(pc.inventory().moneyDelta(-rt.cost()))), "gen(fare -" + rt.cost() + ")");
        s.send("PdChaMoveScene", PacketWriter.message("PdChaMoveScene").u32(pid).u8((int) from).u8((int) to).u8(rt.dir()).toBytes(),
                "gen(route scene " + from + " -> " + to + " dir " + rt.dir() + ")");
        s.setTransport(new GameSession.Transport(from, to, rt.dir(), dt.mapId(), dt.pos(), st.pos()));
        s.mark("TRANSPORT");
        AchievementHandlers.count(s, AchievementHandlers.SCENE_MOVE, 0, 1, false);
    }

    /** PuChaMoveSceneProgress [f32 x, y, z][f32 progress]: at 1.0 the ride leaves, then lands in the destination map. */
    void sceneProgress(GameSession s, byte[] body) {
        GameSession.SceneRide ride = s.sceneRide();
        if (ride != null && body.length >= 20 && new PacketReader(body, 16).f32() >= 0.999) {
            s.setSceneRide(null);
            double[] e = ride.end();
            s.send("PdChaMoveSceneEnd", PacketWriter.message("PdChaMoveSceneEnd").u32(s.playerId()).f32((float) e[0]).f32((float) e[1]).f32((float) e[2])
                    .toBytes(), "gen(scene ride " + ride.path() + " ends, T3 form)");
            s.player().setSavedPos(e.clone());
            return;
        }
        GameSession.Transport tr = s.transport();
        if (tr == null || body.length < 20) {
            return;
        }
        double prog = new PacketReader(body, 16).f32();
        if (prog < 0.999) {
            return;
        }
        long pid = s.playerId();
        if (tr.stage == 1) {
            tr.stage = 2;
            s.send("PdChaMoveSceneEnd", PacketWriter.message("PdChaMoveSceneEnd").u32(pid).f32((float) tr.stopPos[0]).f32((float) tr.stopPos[1])
                    .f32((float) tr.stopPos[2]).toBytes(), "gen(route leaves stop " + tr.from + ")");
            byte[] tail = {(byte) tr.from, (byte) tr.to, (byte) (tr.dir + 1), 0, 0, 0};
            byte[] mz = WorldMessages.moveZone(tr.map, pid, tr.pos, 0, tail);
            s.sendMoveZone(mz, true, "gen(route arrives map " + tr.map + " stop " + tr.to + ")");
        } else if (tr.stage == 2 && s.curMap() != null && s.curMap() == tr.map) {
            s.setTransport(null);
            s.send("PdChaMoveSceneEnd", PacketWriter.message("PdChaMoveSceneEnd").u32(pid).f32((float) tr.pos[0]).f32((float) tr.pos[1])
                    .f32((float) tr.pos[2]).toBytes(), "gen(route landed stop " + tr.to + ")");
        }
    }

    // ---- event spaces -----------------------------------------------------------------------------------------------------

    /** PuChaEsNotify [f32 x, y, z][u8][u32 -1][u32 n][n x u32 space] -> PdChaEsNotify (the same tail, T1 72/72). */
    void esNotify(GameSession s, byte[] body) {
        if (body.length < 29) {
            return;
        }
        byte[] tail = Arrays.copyOfRange(body, 17, body.length);
        long n = tail.length >= 8 ? new PacketReader(tail, 4).u32() : 0;
        List<Long> ids = new ArrayList<>();
        if (n > 0 && tail.length >= 8 + 4 * n) {
            PacketReader r = new PacketReader(tail, 8);
            for (int i = 0; i < n; i++) {
                ids.add(r.u32());
            }
        }
        s.send("PdChaEsNotify", PacketWriter.message("PdChaEsNotify").bytes(tail).toBytes(), "gen(event space " + (ids.isEmpty() ? "leave" : "enter") + ": " + ids + ", T1 echo form)");
        s.regions().update(ids);
    }

    // ---- revive -----------------------------------------------------------------------------------------------------------

    /**
     * PuStuckOut [f32 x][f32 y][f32 z][u8 0][u8 0][u8 n][u8 0] ('고객지원 > 끼인 경우 빠져나오기'; K 2026-10-21 2/2: the
     * player's position, n 0x64 / 0x74 - varies, meaning UNKNOWN). The client shows '끼인 상태가 아닙니다' by itself and
     * expects no answer; a first try that moved the player to '#start' on an unknown n moved him while not stuck, so
     * the request is only logged (the stuck judgement of the original server is not known).
     */
    private void stuckOut(GameSession s, byte[] body) {
        if (body.length < 20) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        s.log(String.format("PuStuckOut at (%.1f, %.1f, %.1f) tail 0x%08X: logged only (stuck rule UNKNOWN, console 'unstuck' moves)", r.f32(),
                r.f32(), r.f32(), r.u32()));
    }

    /**
     * PuCharRebirth [kind]: 1 town (MapDb rebirthMapId '#start', CONFIRMED 1/1), 2 here (death x, y, z 0.0, T1 1/1),
     * 5 dungeon start (+ 1023003 '기절 후유증', T1 1/1), 3 travel point of this map (LIKELY), 4 layer start, 6 dungeon
     * entrance, 7 this map's start (no capture); anything this server cannot place -> town (localhost fallback: an
     * unanswered PuCharRebirth leaves the client dead and hidden).
     * Answer (T1 2/2): PdStatArchive HP=max MP=max -> PdChaMoveZone (portal form) -> the same PdStatArchive again.
     */
    void rebirth(GameSession s, byte[] body) {
        PlayerCharacter pc = s.player();
        Integer kind = body.length >= 8 ? (int) new PacketReader(body, 4).u32() : null;
        CharacterSave.Death d = pc.death();
        if (d == null) {
            s.log("PuCharRebirth " + kind + " while alive - not answered (never observed on T1)");
            return;
        }
        World world = s.services().world();
        boolean inDungeon = d.map != null && MapIds.isDungeon(d.map);
        Long dest = null;
        double[] pos = null;
        String what = null;
        String how = "";
        if (kind != null && (kind == DUNGEON || kind == LAYER) && inDungeon) {
            dest = (long) d.map;
            what = kind == DUNGEON ? "dungeon start" : "dungeon layer start";
            MapState.Placement p = world.map(dest).startPos();
            pos = p.pos();
            how = p.how();
            s.dungeons().markRevive();
        } else if (kind != null && kind == ENTRANCE && inDungeon) {
            MapState ms = world.map(d.map);
            Long town = ms != null && ms.rebirthKey() != null ? world.mapByKey(ms.rebirthKey()) : null;
            MapState dm = town == null ? null : world.map(town);
            int n = MapIds.dungeonParts(d.map)[0];
            Spawns.Portal back = dm == null ? null : dm.portals().values().stream().filter(p -> Integer.valueOf(n).equals(MapIds.targetDungeon(p.targetRaw())))
                    .findFirst().orElse(null);
            dest = town;
            if (back != null) {
                pos = dm.near(back.pos());
                how = "next to the dungeon entrance portal";
            } else if (dm != null) {
                MapState.Placement p = dm.entryPos();
                pos = p.pos();
                how = p.how();
            }
            what = "dungeon entrance";
            s.dungeons().leaveRun();
        } else if (kind != null && kind == HERE) {
            dest = d.map == null ? null : d.map.longValue();
            what = "here";
            pos = d.pos != null && d.pos.size() >= 2 ? new double[] {d.pos.get(0), d.pos.get(1), 0.0} : null;
            how = pos != null ? "death position (z 0.0 like T1)" : "death position UNKNOWN (no PuChaPosNotify) -> map entry rule";
        } else if (kind != null && kind == START && d.map != null) {
            dest = d.map.longValue();
            what = "map start";
            MapState ms = world.map(dest);
            MapState.Placement p = ms == null ? new MapState.Placement(null, "unknown map") : ms.startPos();
            if (p.pos() == null && ms != null) {
                p = ms.entryPos();
            }
            pos = p.pos();
            how = p.how();
        } else if (kind != null && kind == WAYPOINT && d.map != null && waypoint(s, d.map, d.pos) != null) {
            dest = d.map.longValue();
            what = "travel point of this map";
            MapState.Placement w = waypoint(s, d.map, d.pos);
            pos = w.pos();
            how = w.how();
        } else if (kind != null && kind == WAYPOINT && pc.waypoint() != null) {
            dest = pc.waypoint().longValue();
            what = "saved travel point";
            MapState ms = world.map(dest);
            MapState.Placement p = ms == null ? new MapState.Placement(null, "unknown map") : ms.startPos();
            pos = p.pos();
            how = p.how();
        }
        if ((kind != null && kind == TOWN) || dest == null) {
            if (kind == null || kind != TOWN) {
                s.log("PuCharRebirth [" + kind + "]: not placeable here (death map " + d.map + ") -> town revive (localhost fallback)");
            }
            World.Destination t = d.map != null ? world.townRebirth(d.map) : new World.Destination(null, null, "death map UNKNOWN");
            dest = t.mapId();
            pos = t.pos();
            how = t.how();
            what = kind != null && kind == TOWN ? "town" : "town (fallback of [" + kind + "])";
            if (dest == null && d.map != null && !MapIds.isDungeon(d.map)) {
                dest = d.map.longValue();
                MapState ms = world.map(dest);
                MapState.Placement p = ms == null ? new MapState.Placement(null, how) : ms.startPos();
                if (p.pos() == null && ms != null) {
                    p = ms.entryPos();
                }
                pos = p.pos();
                how = p.how();
            }
        }
        if (dest == null || !s.services().navigation().enterable(dest)) {
            s.log("PuCharRebirth [" + kind + "] " + what + ": no target (" + how + ") - not answered");
            return;
        }
        Navigation.Move mv = s.services().navigation().buildMoveZone(dest, null, false, pos, s.playerId(), 0);
        if (mv.moveZone() == null) {
            s.log("PuCharRebirth [" + kind + "] -> map " + dest + ": " + mv.how() + " - not answered");
            return;
        }
        Vitals.Revive hm = s.vitals().reviveHpMp();
        int hp = hm.hp();
        int mp = hm.mp();
        pc.setHpMp(hp, mp);
        pc.setDeath(null);
        PacketReader r = new PacketReader(mv.moveZone(), 36);
        double[] at = {r.f32(), r.f32(), r.f32()};
        s.setRevivePos(at);
        byte[] hpmp = StatArchive.hpMp(s.playerId(), hp, mp, null);
        s.send("PdStatArchive", hpmp, "gen(revive HP " + hp + " MP " + mp + ", " + hm.how() + ")");
        s.sendMoveZone(mv.moveZone(), true, String.format("gen(revive %s -> map %d at %.2f,%.2f,%.2f, %s)", what, dest, at[0], at[1], at[2], how));
        s.send("PdStatArchive", hpmp, "gen(revive HP/MP again after PdChaMoveZone, T1 2/2)");
        // T3 2nd capture + user: a revive at a travel point attaches 1023001 '기절 후유증' in the field too
        if (kind != null && kind == WAYPOINT) {
            s.buffs().on(1023001, "travel point revive (T3 1/1)");
        }
        s.mark("REVIVE");
        if (kind != null && kind == HERE) {
            pc.useRebirth();
            s.vitals().sendRebirthUses("revive here used");
        }
        s.save("revive");
    }

    /**
     * the travel point region (MoRegion whose RegionTable name has '여행 거점') of a map nearest to a position:
     * {pos, how} or null.
     */
    private static MapState.Placement waypoint(GameSession s, long map, List<Double> near) {
        MapState ms = s.services().world().map(map);
        if (ms == null) {
            return null;
        }
        List<MapFile.Region> cands = new ArrayList<>();
        for (MapFile.Region r : ms.regions()) {
            String name = s.regions().regionName(r.region());
            if (name != null && name.contains("여행 거점")) {
                cands.add(r);
            }
        }
        if (cands.isEmpty()) {
            return null;
        }
        double nx = near != null && near.size() >= 2 ? near.get(0) : cands.get(0).pos()[0];
        double ny = near != null && near.size() >= 2 ? near.get(1) : cands.get(0).pos()[1];
        MapFile.Region best = cands.stream().min(Comparator.comparingDouble(r -> Math.pow(r.pos()[0] - nx, 2) + Math.pow(r.pos()[1] - ny, 2))).get();
        return new MapState.Placement(best.pos(), "travel point region " + best.region() + " " + s.regions().regionName(best.region()));
    }
}
