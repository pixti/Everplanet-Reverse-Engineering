package dev.everplanet.server.game;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.world.MapState;
import org.w3c.dom.Element;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 몬스터 침공 (K MonsterInvasionTable 21 field maps; T3 notice 2026-10-10 '하루 최대 2번 (10~13시, 14~17시) 필드에 보스가 침공
 * (전체 공지)', T3 fix #304: reactors at the place, monsters 5 minutes later by the data's reactor chain, cleanup after 17 minutes).
 * <pre>
 * schedule  each window (10:00 - 13:00, 14:00 - 17:00 local time) holds one invasion at a random minute with 3/4 chance
 *           (GUESS - T3: 0 .. 2 a day), at a random table row
 * start     banner invasionStartMsg_s '%s 지역에 비린내의 기운이 감돌고 있습니다.' (row name; the banner form is GUESS)
 * place     the player in that map (or entering it while it lasts): the fx / boss / mini boss / veteran summoner reactors
 *           (spawnFxReactorId, spawnBossReactorId ..) at spawonPos (world units, the nearest map object's height); their own
 *           Birth timers (300 s) spawn the monsters, life 17 minutes
 * </pre>
 * One player on localhost: the 'count by players' of T3 is one set.
 */
public final class Invasions {

    /** one MonsterInvasionTable row. */
    public record Invasion(long id, String name, String mapKey, int difficulty, long boss, long miniBoss, long veteran, long fx, double x, double y) {
    }

    private static final long LIFE_MS = 17 * 60_000L;

    private final GameSession s;
    private Invasion active;
    private long activeUntil;
    private int placedGen = -1;

    Invasions(GameSession s) {
        this.s = s;
    }

    /** the table (shared through GameData would be nicer; it is 21 rows). */
    private static final java.util.concurrent.ConcurrentHashMap<DataRoot, Lazy<List<Invasion>>> TABLES = new java.util.concurrent.ConcurrentHashMap<>();

    static List<Invasion> table(DataRoot root) {
        return TABLES.computeIfAbsent(root, r -> Lazy.of(() -> load(r))).get();
    }

    private static List<Invasion> load(DataRoot root) {
        List<Invasion> out = new ArrayList<>();
        if (!root.exists(DataRoot.GAMEDB_K + "MonsterInvasionTable.bml.xml")) {
            return out;
        }
        for (Element e : root.kGameDb("MonsterInvasionTable").all("MonsterInvasion")) {
            String[] p = e.getAttribute("spawonPos").trim().split("\\s+");
            if (p.length < 2) {
                continue;
            }
            out.add(new Invasion(Long.parseLong(e.getAttribute("id")), e.getAttribute("name"), e.getAttribute("mapId"),
                    Integer.parseInt(e.getAttribute("difficulty")), num(e, "spawnBossReactorId"), num(e, "spawnMiniBossReactorId"),
                    num(e, "spawnVeteranReactorId"), num(e, "spawnFxReactorId"), Double.parseDouble(p[0]), Double.parseDouble(p[1])));
        }
        return out;
    }

    private static long num(Element e, String a) {
        String v = e.getAttribute(a);
        return v.isEmpty() ? 0 : Long.parseLong(v);
    }

    /** at login: today's windows that have not passed yet. */
    void schedule() {
        LocalDateTime now = LocalDateTime.now();
        for (int[] w : new int[][] {{10, 13}, {14, 17}}) {
            java.util.concurrent.ThreadLocalRandom rnd = java.util.concurrent.ThreadLocalRandom.current();      // not the session rng (seeded tests)
            if (rnd.nextDouble() >= 0.75) {
                continue;
            }
            LocalDateTime at = now.toLocalDate().atTime(w[0], 0).plusMinutes(rnd.nextInt((w[1] - w[0]) * 60));
            double secs = Duration.between(now, at).toMillis() / 1000.0;
            if (secs > 0) {
                s.after(secs, () -> {
                    if (!s.closed()) {
                        start(null);
                    }
                });
            }
        }
    }

    /** starts an invasion now (row id, or a random row when null); the row or null when the table is empty. */
    public Invasion start(Long id) {
        List<Invasion> t = table(s.data().root());
        if (t.isEmpty()) {
            return null;
        }
        Invasion inv = id == null ? t.get(s.rng().nextInt(t.size())) : t.stream().filter(i -> i.id() == id).findFirst().orElse(null);
        if (inv == null) {
            return null;
        }
        active = inv;
        activeUntil = System.currentTimeMillis() + LIFE_MS;
        placedGen = -1;
        String msg = s.data().stringBag().text("invasionStartMsg_s");
        String text = msg == null ? inv.name() : msg.replace("%1$s", inv.name());
        s.send("PdZoneEffect", GameMessages.zoneEffect(0, text, ""), "gen(monster invasion " + inv.id() + " " + inv.mapKey() + ": notice, GUESS form)");
        zoneEntered();
        return inv;
    }

    /** a zone ack (and the start): the summoners go into the invaded map once per zone visit while the invasion lasts. */
    void zoneEntered() {
        Invasion inv = active;
        if (inv == null || System.currentTimeMillis() > activeUntil || s.curMap() == null || placedGen == s.zoneGen()) {
            return;
        }
        MapState ms = s.services().world().map(s.curMap());
        if (ms == null || !inv.mapKey().equals(ms.key())) {
            return;
        }
        placedGen = s.zoneGen();
        double z = groundZ(ms, inv.x(), inv.y());
        long life = Math.max(1000, activeUntil - System.currentTimeMillis());
        int n = 0;
        for (long rid : new long[] {inv.fx(), inv.boss(), inv.miniBoss(), inv.veteran()}) {
            if (rid != 0) {
                long inst = s.reactors().spawnReactorAt(rid, new double[] {inv.x() * 4 + 8 * n, inv.y() * 4}, z, life);
                s.reactors().startTimer(inst);
                n++;
            }
        }
        s.log("monster invasion " + inv.id() + " (" + inv.name() + "): " + n + " summoner reactors at " + inv.x() + "," + inv.y() + " for " + life / 1000 + " s");
    }

    /** the height of the map object (reactor / NPC) nearest a world position, else 0. */
    private static double groundZ(MapState ms, double x, double y) {
        double best = Double.MAX_VALUE;
        double z = 0;
        for (var r : ms.reactors().values()) {
            double d = Math.hypot(r.pos()[0] - x, r.pos()[1] - y);
            if (d < best && r.pos().length > 2) {
                best = d;
                z = r.pos()[2];
            }
        }
        return z;
    }
}
