package dev.everplanet.server.protocol;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.XmlFile;
import dev.everplanet.server.world.MapIds;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The country content block of PrLogin (object +0x38, reader T1 0x5b5e00): the server tells the client which NPCs,
 * quests, maps and achievements its country hides - the client has no ContentDb loader of its own (no attribute names
 * in the T1 or K exe). The T1-1 PrLogin carries Thailand's lists (hiddenNpc 9 with 4081011 / 4081028, 175 quests, 168
 * achievements), so the Korean client showed NPCs Korea hides (T3 #13: 'the same NPC several times').
 * <pre>
 * [list i-maps][u32 maxLevel][u32 worldDropItemMaxLevel][u32 maxUsableChaCount][list hiddenNpc][list hiddenQuest]
 * [list hiddenStar][list n-maps][pairs hiddenRoom][pairs][list][u32 100][u8 x5][u8 f (f -> u32)][u8 x3]
 * [list hiddenAchv][list][u32][list][list hiddenJobClass job ids][u8 x5][u8 flags (1 -> u8, 2 -> u8)][u8 x5]
 * </pre>
 * Lists = [u32 n][u32 x n], pairs = [u32 n][(u32, u32) x n]. Field names by the T1 (th) / T3 (kr) values against the
 * two ContentDb rows: hiddenMap splits into dungeon ids (0x400000 | N << 10) and field ids (n8:6 = 2054). CONFIRMED
 * layout (both captures end exactly on the trailing u32); the u8 switches stay as captured (names UNKNOWN).
 */
public final class LoginContent {

    /** the lists of one ContentDb row. */
    public record Lists(List<Long> dungeonMaps, List<Long> fieldMaps, List<Long> npcs, List<Long> quests, List<Long> stars,
                        List<long[]> rooms, List<Long> achievements) {
    }

    private LoginContent() {
    }

    /** the Korean row (countryCode kr) of the client's ContentDb. */
    public static Lists korean(DataRoot root) {
        XmlFile db = root.kGameDb("ContentDb");
        for (Element e : XmlFile.all(db.root(), "Content")) {
            if ("kr".equals(e.getAttribute("countryCode"))) {
                List<Long> dm = new ArrayList<>();
                List<Long> fm = new ArrayList<>();
                for (String k : split(e.getAttribute("hiddenMap"))) {
                    Integer n = MapIds.targetMapNumeric(k);
                    if (n != null) {
                        fm.add((long) n);
                    } else if (k.startsWith("i")) {
                        dm.add(MapIds.portalTargetCode(k));
                    }
                }
                List<long[]> rooms = new ArrayList<>();
                for (String r : split(e.getAttribute("hiddenRoom"))) {
                    String[] ab = r.split(":", 2);
                    if (ab.length == 2) {
                        rooms.add(new long[] {Long.parseLong(ab[0].trim()), Long.parseLong(ab[1].trim())});
                    }
                }
                return new Lists(dm, fm, numbers(e.getAttribute("hiddenNpc")), numbers(e.getAttribute("hiddenQuest")),
                        numbers(e.getAttribute("hiddenStar")), rooms, numbers(e.getAttribute("hiddenAchv")));
            }
        }
        throw new IllegalStateException("ContentDb has no countryCode kr row");
    }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        for (String x : (s == null ? "" : s).split(",")) {
            if (!x.isBlank()) {
                out.add(x.trim());
            }
        }
        return out;
    }

    private static List<Long> numbers(String s) {
        return split(s).stream().map(Long::parseLong).toList();
    }

    /** a PrLogin with its content lists replaced; the rest (account, flags, switches) is kept byte for byte. */
    public static byte[] withLists(byte[] prLogin, Lists kr) {
        PacketReader r = new PacketReader(prLogin, 4);
        r.u32();
        r.u32();
        r.u16();
        r.u32();
        r.u32();
        r.wstr();
        r.u8();
        r.u16();
        r.u8();
        r.u32();
        r.u8();
        r.u32();
        r.u8();
        r.u8();
        int start = r.position();
        list(r);
        long maxLevel = r.u32();
        long dropMax = r.u32();
        long chaCount = r.u32();
        list(r);
        list(r);
        list(r);
        list(r);
        pairs(r);
        int keepFrom = r.position();                  // pairs +0x6c onwards up to hiddenAchv: copied
        pairs(r);
        list(r);
        r.u32();
        for (int i = 0; i < 5; i++) {
            r.u8();
        }
        if (r.u8() != 0) {
            r.u32();
        }
        for (int i = 0; i < 3; i++) {
            r.u8();
        }
        int keepTo = r.position();
        list(r);                                      // hiddenAchv
        int restFrom = r.position();
        PacketWriter w = new PacketWriter(prLogin.length + 256).bytes(Arrays.copyOfRange(prLogin, 0, start));
        writeList(w, kr.dungeonMaps());
        w.u32(maxLevel).u32(dropMax).u32(chaCount);
        writeList(w, kr.npcs());
        writeList(w, kr.quests());
        writeList(w, kr.stars());
        writeList(w, kr.fieldMaps());
        w.u32(kr.rooms().size());
        kr.rooms().forEach(p -> w.u32(p[0]).u32(p[1]));
        w.bytes(Arrays.copyOfRange(prLogin, keepFrom, keepTo));
        writeList(w, kr.achievements());
        w.bytes(Arrays.copyOfRange(prLogin, restFrom, prLogin.length));
        return w.toBytes();
    }

    private static void list(PacketReader r) {
        long n = r.u32();
        for (long i = 0; i < n; i++) {
            r.u32();
        }
    }

    private static void pairs(PacketReader r) {
        long n = r.u32();
        for (long i = 0; i < n; i++) {
            r.u32();
            r.u32();
        }
    }

    private static void writeList(PacketWriter w, List<Long> xs) {
        w.u32(xs.size());
        xs.forEach(w::u32);
    }
}
