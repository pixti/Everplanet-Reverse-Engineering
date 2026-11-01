package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.fixture.ZoneSnapshots;
import dev.everplanet.server.game.GameData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * World state of every map with a K map file compared with the Python reference (golden/python-world.json): appear
 * packets of NPCs / portals / reactors / breakables, start / entry / revive positions, arrivals, PdChaMoveZone bytes, and
 * the full entry batch of every captured map (monsters rolled at random for empty slots excluded - the two servers'
 * random generators differ).
 */
class WorldGoldenTest {

    private static JsonNode golden;
    private static World world;
    private static Navigation nav;
    private static MapEntry entry;

    @BeforeAll
    static void load() {
        golden = ReferenceData.goldenFile("python-world.json");
        GameData data = new GameData(new DataRoot(ReferenceData.root()), 48);
        ZoneSnapshots snaps = data.snapshots();
        world = new World(data.worldData(), new SplittableRandom(1), SpawnRule.ROLL, snaps.monsterSlots(), snaps.capturedMonsters());
        nav = new Navigation(data.root(), world, snaps, true);
        entry = new MapEntry(world, snaps, data.monsters(), true);
    }

    private static List<byte[]> tail(List<byte[]> parts, int skip) {
        return parts.stream().map(b -> java.util.Arrays.copyOfRange(b, skip, b.length)).toList();
    }

    private static String digest(List<byte[]> parts) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        parts.forEach(md::update);
        return HexFormat.of().formatHex(md.digest());
    }

    private static List<Double> pos3(double[] p) {
        if (p == null) {
            return null;
        }
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            out.add(Math.round(p[i] * 10000) / 10000.0);
        }
        return out;
    }

    /** positions are compared to 1e-3 (the golden values are rounded to 4 decimals). */
    private static void assertClose(List<Double> want, List<Double> got, String what) {
        if (want == null || got == null) {
            assertEquals(want, got, what);
            return;
        }
        for (int i = 0; i < 3; i++) {
            assertEquals(want.get(i), got.get(i), 1e-3, what);
        }
    }

    private static List<Double> json3(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        List<Double> out = new ArrayList<>();
        n.forEach(x -> out.add(x.asDouble()));
        return out;
    }

    /** Mr.좀비 4020110 on 513 (T1-20261004, 65 B): the path NPC appear and its first route leg. */
    @Test
    void pathNpcAppearT1Form() {
        MapState ms = world.map(513);
        Spawns.Npc z = ms.npcs().values().stream().filter(n -> n.npcId() == 4020110).findFirst().orElseThrow();
        assertEquals(0x70201006L, z.inst());
        assertEquals("e2c79a37061020708e573d00d9017a010000000000000000000000000000000000000000000000000300000003d9017a010000000000000000d9017a01d9017a01",
                java.util.HexFormat.of().formatHex(z.appear()));
    }

    /** ZomPath1 against the T1 walk: vertex to vertex, frame / fps seconds, speed = the straight leg / its time (~8; T1 8.00 - 8.03). */
    @Test
    void zombieRouteMatchesT1() {
        DataRoot root = new DataRoot(ReferenceData.root());
        NpcPaths paths = new NpcPaths(m -> root.resolve("extracted/official/Map/Ithaca/T1.bml.xml"));
        List<NpcPaths.Leg> legs = paths.route(513, "ZomPath1");
        assertEquals(12, legs.size());
        NpcPaths.Leg first = legs.get(0);
        assertEquals(List.of(474, 378, 510, 360), List.of(first.x0(), first.y0(), first.x1(), first.y1()));
        assertEquals(4.99, first.seconds(), 0.01);
        // T1 gaps between the legs 5.00 3.26 5.74 2.99 4.55 1.97 3.25 3.24 3.76 2.24 5.00 1.00 (one lap, from leg 0)
        double[] t1 = {5.00, 3.26, 5.74, 2.99, 4.55, 1.97, 3.25, 3.24, 3.76, 2.24, 5.00, 1.14};
        for (int i = 0; i < legs.size(); i++) {
            assertEquals(t1[i], legs.get(i).seconds(), 0.35, "leg " + i);
            assertTrue(legs.get(i).speed() > 6 && legs.get(i).speed() < 10, "speed of leg " + i + " " + legs.get(i).speed());
        }
    }

    @Test
    void everyMapMatchesPython() throws Exception {
        long clock = golden.path("clock").asLong();
        int checked = 0;
        for (Map.Entry<String, JsonNode> e : golden.path("maps").properties()) {
            long m = Long.parseLong(e.getKey());
            JsonNode w = e.getValue();
            MapState ms = world.map(m);
            assertNotNull(ms, "map " + m);
            // the reference sends every NPC standing; path NPCs now use the T1 walking form (pathNpcAppearT1Form)
            // the fun event NPCs (WORK.md 4.106) are not in the Python reference
            List<byte[]> npcs = ms.visibleNpcs().stream().filter(n -> !ms.eventNpcs().contains(n))
                    .map(n -> WorldMessages.npcAppear(n.inst(), n.npcId(), n.x4(), n.y4(), n.orient())).toList();
            assertEquals(w.path("npcCount").asInt(), npcs.size(), "npc count " + m);
            assertEquals(w.path("npcs").asText(), digest(npcs), "npcs " + m);
            // without fixed slots (multi-spawn map, no capture) the instance ids follow a random monster count: compare the rest
            int skip = w.path("fixedSlots").asBoolean() ? 0 : 8;
            assertEquals(w.path("portals").asText(), digest(tail(ms.portals().values().stream().map(Spawns.Portal::appear).toList(), skip)), "portals " + m);
            assertEquals(w.path("reactors").asText(), digest(tail(ms.reactors().values().stream().map(r -> r.appear(clock)).toList(), skip)), "reactors " + m);
            assertEquals(w.path("breakables").asText(), digest(tail(ms.breakables().stream().map(Spawns.Breakable::appear).toList(), skip)), "breakables " + m);
            assertClose(json3(w.get("start")), pos3(ms.startPos().pos()), "start " + m);
            assertClose(json3(w.get("entry")), pos3(ms.entryPos().pos()), "entry " + m);
            if (!w.path("monsterSlots").isNull()) {
                assertEquals(w.path("monsterSlots").asInt(), ms.monsterSlots(), "monster slots " + m);
            }
            World.Destination d = world.townRebirth(m);
            if (w.path("rebirth").isNull()) {
                assertEquals(null, d.mapId(), "rebirth " + m);
            } else {
                assertEquals(w.path("rebirth").get(0).asLong(), d.mapId(), "rebirth map " + m);
                assertClose(json3(w.path("rebirth").get(1)), pos3(d.pos()), "rebirth pos " + m);
            }
            if (w.has("entryBatch")) {
                List<MapEntry.Packet> got = entry.packets(m, clock);
                assertEquals(w.get("entryBatch").size(), got.size(), "entry batch size " + m);
                for (int i = 0; i < got.size(); i++) {
                    JsonNode x = w.get("entryBatch").get(i);
                    assertEquals(x.get(0).asText(), got.get(i).cls(), "entry " + m + " #" + i);
                    if (!x.get(1).isNull()) {
                        assertEquals(x.get(1).asText(), HexFormat.of().formatHex(got.get(i).body()), "entry " + m + " #" + i + " " + got.get(i).source());
                    }
                }
            }
            checked++;
        }
        assertTrue(checked > 400, "maps checked: " + checked);
    }

    @Test
    void arrivalsAndMoveZones() {
        golden.path("arrivals").properties().forEach(e -> {
            String[] sd = e.getKey().split(",");
            MapState.Placement p = nav.arrivalPos(Long.parseLong(sd[0]), Long.parseLong(sd[1]));
            assertClose(json3(e.getValue()), pos3(p.pos()), "arrival " + e.getKey());
        });
        long pid = golden.path("playerId").asLong();
        golden.path("moveZone").properties().forEach(e -> {
            String[] k = e.getKey().split(",");
            long dst = Long.parseLong(k[0]);
            Navigation.Move mv = k[1].equals("entry")
                    ? nav.buildMoveZone(dst, null, true, new double[] {65.1, 285.9, -3.3}, pid, 0)
                    : nav.buildMoveZone(dst, Long.parseLong(k[1]), false, null, pid, 0);
            String want = e.getValue().isNull() ? null : e.getValue().asText();
            String got = mv.moveZone() == null ? null : HexFormat.of().formatHex(withField2Zero(mv.moveZone()));
            assertEquals(want == null ? null : HexFormat.of().formatHex(withField2Zero(HexFormat.of().parseHex(want))), got, "move zone " + e.getKey());
        });
    }

    /** field2 is the zone tick of each server: compared as 0. */
    private static byte[] withField2Zero(byte[] mz) {
        byte[] b = mz.clone();
        for (int i = 24; i < 28; i++) {
            b[i] = 0;
        }
        return b;
    }

    @Test
    void idsAndMonsterHp() {
        golden.path("zoneKey").properties().forEach(e ->
                assertEquals(e.getValue().asText(), HexFormat.of().formatHex(MapIds.zoneKey(Long.parseLong(e.getKey())))));
        golden.path("objInst").properties().forEach(e -> {
            String[] k = e.getKey().split(",");
            assertEquals(e.getValue().asLong(), MapIds.objectInstance(Long.parseLong(k[0]), Integer.parseInt(k[1])), e.getKey());
        });
        golden.path("monsterMaxHp").properties().forEach(e -> {
            String[] k = e.getKey().split(",");
            Integer hp = world.data().combat().monsterMaxHp(Long.parseLong(k[0]), Integer.parseInt(k[1]), Integer.parseInt(k[2]));
            assertEquals(e.getValue().isNull() ? null : e.getValue().asInt(), hp, "max hp " + e.getKey());
        });
    }
}
