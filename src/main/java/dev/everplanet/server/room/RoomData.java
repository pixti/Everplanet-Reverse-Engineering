package dev.everplanet.server.room;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import dev.everplanet.server.world.MapFile;
import org.w3c.dom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Room content of the K GameDb: RdZombieTable (room type 1 = 좀비 모드, its RoomMapData 1..6 = the stages the room
 * master picks with PuRoomTryChangeMap; T3 2nd capture 2666 .. 3054). Positions = the stage map's MoDummy '#start'
 * (Zombi04 (60.07776, 55.83779) = the T3 entry position).
 */
public final class RoomData {

    /** one stage map of a room type. */
    public record Stage(int id, String name, String mapPath, double[] start) {
    }

    private final Lazy<Map<Integer, List<Stage>>> rooms;

    public RoomData(DataRoot root) {
        this.rooms = Lazy.of(() -> load(root));
    }

    /** stages of a room type, empty when the type has no data. */
    public List<Stage> stages(int type) {
        return rooms.get().getOrDefault(type, List.of());
    }

    public Stage stage(int type, int id) {
        for (Stage s : stages(type)) {
            if (s.id() == id) {
                return s;
            }
        }
        return null;
    }

    private static Map<Integer, List<Stage>> load(DataRoot root) {
        Map<Integer, List<Stage>> out = new HashMap<>();
        if (!root.exists("extracted/official/GameDb/@kr/RdZombieTable.bml.xml")) {
            return out;
        }
        XmlFile x = root.kGameDb("RdZombieTable");
        for (Element z : x.all("RdZombie")) {
            int type = Integer.parseInt(z.getAttribute("id"));
            List<Stage> st = new ArrayList<>();
            for (Element m : XmlFile.all(z, "RoomMapData")) {
                String path = m.getAttribute("mapPath");
                Path file = root.resolve("extracted/official/" + path + ".bml.xml");
                double[] start = Files.isRegularFile(file) ? MapFile.of(file).dummy("#start") : null;
                st.add(new Stage(Integer.parseInt(m.getAttribute("id")), m.getAttribute("name"), path, start));
            }
            out.put(type, List.copyOf(st));
        }
        return out;
    }
}
