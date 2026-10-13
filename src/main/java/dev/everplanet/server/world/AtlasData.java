package dev.everplanet.server.world;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.HashMap;
import java.util.Map;

/**
 * Balloon / airship routes (NPC service 9) from the K AtlasDb (Python reference transport.py; packet forms
 * T1-20261004-013539). T1 checks: line 2-3 cost 82, line 8-9 cost 540; landing = the stop map's MoDummy posDummy.
 * <pre>
 * PqChaTransport [from stop][to stop] -> PrChaTransport [20 B 0], PdChangeLevel (fare), PdChaMoveScene [player][from][to][dir]
 * PuChaMoveSceneProgress 1.0 -> PdChaMoveSceneEnd [player][departure stop] + PdChaMoveZone 62 B [from][to][dir + 1][0][0][0]
 * progress 1.0 in the new map -> PdChaMoveSceneEnd [player][destination stop]
 * </pre>
 */
public final class AtlasData {

    /** a ride: fare and direction (0 = stopId0 -> stopId1, 2 = the other way, T1 3/3). */
    public record Route(long cost, int dir) {
    }

    /** where a stop is: map id and the landing position (either may be null). */
    public record StopTarget(Long mapId, double[] pos) {
    }

    private record Stop(String mapKey, String dummy) {
    }

    private record Atlas(Map<Long, Stop> stops, Map<String, long[]> lines) {
    }

    private final Lazy<Atlas> atlas;

    public AtlasData(DataRoot root) {
        this.atlas = Lazy.of(() -> load(root));
    }

    private static Atlas load(DataRoot root) {
        Map<Long, Stop> stops = new HashMap<>();
        Map<String, long[]> lines = new HashMap<>();
        if (root.exists(DataRoot.GAMEDB_K + "AtlasDb.bml.xml")) {
            XmlFile x = root.kGameDb("AtlasDb");
            for (Element s : x.all("Stop")) {
                if (s.hasAttribute("stopId")) {
                    stops.put(Long.parseLong(s.getAttribute("stopId")), new Stop(XmlFile.attr(s, "mapId"), XmlFile.attr(s, "posDummy")));
                }
            }
            for (Element l : x.all("Line")) {
                if (l.hasAttribute("cost")) {
                    long a = Long.parseLong(l.getAttribute("stopId0"));
                    long b = Long.parseLong(l.getAttribute("stopId1"));
                    lines.put(a + ":" + b, new long[] {Long.parseLong(l.getAttribute("cost")), a, b});
                }
            }
        }
        return new Atlas(stops, lines);
    }

    public Route route(long from, long to) {
        long[] ln = atlas.get().lines().get(from + ":" + to);
        if (ln == null) {
            ln = atlas.get().lines().get(to + ":" + from);
        }
        return ln == null ? null : new Route(ln[0], ln[1] == from ? 0 : 2);
    }

    /** map and position of a stop: its map's MoDummy posDummy; null for an unknown stop. */
    public StopTarget stopTarget(World world, long stopId) {
        Stop st = atlas.get().stops().get(stopId);
        if (st == null) {
            return null;
        }
        Long m = world.mapByKey(st.mapKey());
        MapState ms = m == null ? null : world.map(m);
        double[] pos = ms == null || st.dummy() == null ? null : ms.dummyPos(st.dummy());
        return new StopTarget(m, pos);
    }
}
