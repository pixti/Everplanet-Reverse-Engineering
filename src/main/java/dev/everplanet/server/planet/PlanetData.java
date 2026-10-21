package dev.everplanet.server.planet;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.w3c.dom.Element;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * My planet - own planet only (Python reference planet.py; packet forms T1-20261003-201302 / T1-20261004-013539, data
 * K PlanetDb).
 * <pre>
 * enter    PuPlanetEnter [owner][0] -> PdChaMoveZone 157 B: zoneKey [u32 3][u32 owner][8 B 0], map 0, (34, 39, 0), tail =
 *          the T1 bytes with the planet block [owner][wstr owner name][wstr planet name][50 B settings] spliced in;
 *          after the ack: 7 PdNpcAppear (0x701FE000..) + the spring reactor 15000007 (0x701FE006)
 * spring   PiPlanetDailyGift once a day (refused with message 437 = T1); idx -1 = WellList item of the planet level,
 *          idx 0.. = WellAdditionalList (pb roll)
 * board    record [kind][wstr body][author][wstr name][u32 unix time][u16 secret] (original reader checked)
 * </pre>
 */
public final class PlanetData {

    private static final byte[] T1_ENTER = HexFormat.of().parseHex(
            "057a6e6b03000000ff08000000000000000000000000000000000000ff080000000000000000084200001c4200000000ffffffff0000000000"
            + "000000000000000000000000000150000000ff0800000300000088d798b0e5b00600000088d798b0e5b00cd598b7dbb20501000000000000"
            + "0000000000000000000000000200000001010003040002020001010000000000000000000000000000000000");
    private static final byte[] BLOCK_MARK = HexFormat.of().parseHex("50000000ff08000003000000");
    private static final int BLOCK_AT = indexOf(T1_ENTER, BLOCK_MARK) + 4;
    private static final int BLOCK_LEN = 80;
    private static final byte[] SETTINGS = Arrays.copyOfRange(T1_ENTER, BLOCK_AT + 4 + 4 + 6 + 4 + 12, BLOCK_AT + BLOCK_LEN);
    private static final byte[] T1_SPRING_APPEAR = HexFormat.of().parseHex(
            "c3039c3d06e01f70c7e1e40000000000ffffffffd252e141d4c41c42000000000000803f0000000000000000000000"
            + "000000803f000000005977087c00000000000000000000");
    private static final int SPRING_CLOCK_AT = 56;
    private static final int SPRING_POS_AT = 20;

    public static final double[] ENTER_POS = {34.0, 39.0, 0.0};
    /** planet objects (T1 6604.37, identical on every entry): {slot, NPC id, x4, y4}. */
    public static final long[][] NPCS = {{0, 4000029, 157, 143}, {1, 4000001, 152, 149}, {2, 4000002, 137, 176}, {3, 4000008, 127, 154},
            {4, 4000012, 111, 173}, {5, 4000013, 169, 146}, {7, 4000004, 65, 64}};
    public static final long SPRING_INST = 0x701FE006L;
    public static final long SPRING_ID = 15000007;
    public static final long DAILY_REFUSED = 437;
    public static final long ENTRY_BUFF_SERIAL = 0x0D1F2A;

    private record Db(List<long[]> wells, List<double[]> extra, List<String> extraExpire, int initialLevel, Map<Integer, Long> buffs, Map<Integer, Level> levels,
                      int maxLevel, Map<Integer, List<int[]>> acquire, List<Grade> grades, int maxGrade) {
    }

    /**
     * a PlanetDb PlanetGrade row (grade = row number from 1): what growing past it costs (planet level, star seeds) and the
     * area the next grade brings ({type, x, y}, or null). Grade 1 -> 2: level 40, 400 star seeds, a lake at chunk (9, 3).
     */
    public record Grade(int grade, int upLevel, int upSeeds, long seedItem, int[] bonusArea) {
    }

    /** area type numbers of the info record (K 0x4e4cb0 sizes: 1 3x3, 2 2x2, 3 / 4 1x1, 5 4x4) = PlanetDb AreaTemplate order. */
    public static final List<String> AREA_TYPES = List.of("", "house", "hill", "field", "lava", "lake");

    /** a PlanetDb PlanetLevel xp row: star seeds (item) of that row, furniture limit, star blessing. */
    public record Level(int level, int seeds, long seedItem, int maxFurniture, Long buff) {
    }

    private final Lazy<Db> db;

    public PlanetData(DataRoot root) {
        this.db = Lazy.of(() -> load(root));
    }

    private static Db load(DataRoot root) {
        List<long[]> wells = new ArrayList<>();
        List<double[]> extra = new ArrayList<>();
        List<String> extraExpire = new ArrayList<>();
        Map<Integer, Long> buffs = new HashMap<>();
        Map<Integer, Level> levels = new HashMap<>();
        Map<Integer, List<int[]>> acquire = new HashMap<>();
        List<Grade> grades = new ArrayList<>();
        int maxGrade = 1;
        int initial = 1;
        int max = 1;
        if (root.exists(DataRoot.GAMEDB_K + "PlanetDb.bml.xml")) {
            XmlFile x = root.kGameDb("PlanetDb");
            for (Element e : x.all("WellLevel")) {
                if (e.hasAttribute("level") && e.hasAttribute("wellItemId")) {
                    wells.add(new long[] {Long.parseLong(e.getAttribute("level")), Long.parseLong(e.getAttribute("wellItemId"))});
                }
            }
            for (Element e : x.all("WellItem")) {
                extra.add(new double[] {XmlFile.number(e.hasAttribute("pb") ? e.getAttribute("pb") : "F1"), Double.parseDouble(e.getAttribute("itemId")),
                        e.hasAttribute("count") ? Double.parseDouble(e.getAttribute("count")) : 1});
                extraExpire.add(e.getAttribute("expireDateDelta"));
            }
            Element lv = x.first("PlanetLevel");
            if (lv != null && lv.hasAttribute("initialLevel")) {
                initial = Integer.parseInt(lv.getAttribute("initialLevel"));
            }
            if (lv != null && lv.hasAttribute("maxLevel")) {
                max = Integer.parseInt(lv.getAttribute("maxLevel"));
            }
            for (Element e : x.all("xp")) {
                int l = Integer.parseInt(e.getAttribute("level"));
                Long buff = e.hasAttribute("bonusBuffId") ? Long.parseLong(e.getAttribute("bonusBuffId")) : null;
                if (buff != null) {
                    buffs.put(l, buff);
                }
                levels.put(l, new Level(l, e.hasAttribute("seedCount") ? Integer.parseInt(e.getAttribute("seedCount")) : 0,
                        e.hasAttribute("seedItemId") ? Long.parseLong(e.getAttribute("seedItemId")) : 0,
                        e.hasAttribute("maxFurniCount") ? Integer.parseInt(e.getAttribute("maxFurniCount")) : 0, buff));
            }
            for (Element a : x.all("PlanetAreaAcquire")) {
                List<int[]> ps = new ArrayList<>();
                for (Element p : XmlFile.all(a, "Param")) {
                    ps.add(new int[] {Integer.parseInt(p.getAttribute("seedCount")), Integer.parseInt(p.getAttribute("requiredLevel"))});
                }
                acquire.put(AREA_TYPES.indexOf(a.getAttribute("type")), ps);
            }
            Element gl = x.first("PlanetGradeList");
            if (gl != null && gl.hasAttribute("maxGrade")) {
                maxGrade = Integer.parseInt(gl.getAttribute("maxGrade"));
            }
            for (Element g : x.all("PlanetGrade")) {
                int[] bonus = null;
                if (g.hasAttribute("bonusAreaType") && g.hasAttribute("bonusAreaChunkPos")) {
                    String[] p = g.getAttribute("bonusAreaChunkPos").trim().split("\s+");
                    bonus = new int[] {AREA_TYPES.indexOf(g.getAttribute("bonusAreaType")), Integer.parseInt(p[0]), Integer.parseInt(p[1])};
                }
                grades.add(new Grade(grades.size() + 1, g.hasAttribute("gradeUpLevel") ? Integer.parseInt(g.getAttribute("gradeUpLevel")) : 0,
                        g.hasAttribute("gradeUpSeedCount") ? Integer.parseInt(g.getAttribute("gradeUpSeedCount")) : 0,
                        g.hasAttribute("gradeUpSeedItemId") ? Long.parseLong(g.getAttribute("gradeUpSeedItemId")) : 0, bonus));
            }
        }
        return new Db(wells, extra, extraExpire, initial, buffs, levels, max, acquire, grades, maxGrade);
    }

    private static int indexOf(byte[] data, byte[] pat) {
        outer:
        for (int i = 0; i <= data.length - pat.length; i++) {
            for (int j = 0; j < pat.length; j++) {
                if (data[i + j] != pat[j]) {
                    continue outer;
                }
            }
            return i;
        }
        throw new IllegalStateException("planet block marker missing");
    }

    public static long inst(int slot) {
        return 0x701FE000L | slot;
    }

    public int initialLevel() {
        return db.get().initialLevel();
    }

    /** {star seeds, required planet level} of the n-th (0-based) added area of a type (PlanetAreaAcquire Param), or null. */
    public int[] acquireCost(int type, int nth) {
        List<int[]> ps = db.get().acquire().get(type);
        return ps == null || nth < 0 || nth >= ps.size() ? null : ps.get(nth);
    }

    /** the PlanetGrade row of a grade, or null. */
    public Grade grade(int grade) {
        List<Grade> gs = db.get().grades();
        return grade < 1 || grade > gs.size() ? null : gs.get(grade - 1);
    }

    public int maxGrade() {
        return db.get().maxGrade();
    }

    public int maxLevel() {
        return db.get().maxLevel();
    }

    /** the PlanetLevel xp row of a level, or null. */
    public Level level(int level) {
        return db.get().levels().get(level);
    }

    /** star blessing of a planet level (PlanetDb xp bonusBuffId), or null. */
    public Long levelBuff(int level) {
        return db.get().buffs().get(level);
    }

    /** the PdChaMoveZone into an owner's planet. */
    public static byte[] enterMoveZone(long owner, String ownerName, String planetName, long player, long field2) {
        return enterMoveZone(owner, ownerName, planetName, player, field2, 0);
    }

    /** ... with the planet flag (PqPlanetChangeFlag; settings byte 2: T1 0, T3 03 / 20 after its flag changes). */
    public static byte[] enterMoveZone(long owner, String ownerName, String planetName, long player, long field2, int flag) {
        return enterMoveZone(owner, ownerName, planetName, player, field2, flag, SETTINGS[0]);
    }

    /** ... with the planet level (settings byte 0 = info b4, PdPlanetOp 0x4; T1 5 = PlanetDb initialLevel). */
    public static byte[] enterMoveZone(long owner, String ownerName, String planetName, long player, long field2, int flag, int level) {
        return enterMoveZone(owner, ownerName, planetName, player, field2, flag, level, null);
    }

    /** the hill area record without a payload in the settings: [2][type 2][0][x 1][y 1][L 0] (T1, the far lower-left corner). */
    private static final byte[] HILL_RECORD = {2, 2, 0, 1, 1, 0};

    /** ... with the planet BGM in the hill area payload [u8 1][u8 PlanetBgm id] (K reader 0x4e4d20, BGM window 0x985a80). */
    public static byte[] enterMoveZone(long owner, String ownerName, String planetName, long player, long field2, int flag, int level, Long bgm) {
        return enterMoveZone(owner, ownerName, planetName, player, field2, flag, level, bgm, AREA_HOME[1], AREA_HOME[2], List.of());
    }

    /** default chunk of the house (area 1) and the hill (area 2) - T1; index = area number. */
    public static final int[][] AREA_HOME = {null, {3, 4}, {1, 1}};
    /** NPC slots standing in an area: slot -> area number (house: post, safe, redleaf, plant seller, mover, board; hill: menu). */
    private static final int[] NPC_AREA = {1, 1, 1, 1, 1, 1, 0, 2};

    /** an NPC slot's position (packet units) with its area at chunk {x, y}: the T1 place moved by 8 world units per chunk. */
    public static int[] npcPos(long[] npc, int[] area) {
        int a = NPC_AREA[(int) npc[0]];
        int[] home = AREA_HOME[a];
        return new int[] {(int) npc[2] + 32 * (area[0] - home[0]), (int) npc[3] + 32 * (area[1] - home[1])};
    }

    public static int npcArea(int slot) {
        return NPC_AREA[slot];
    }

    /** ... with the house / hill chunks of the saved planet (PuPlanetAreaChange). */
    public static byte[] enterMoveZone(long owner, String ownerName, String planetName, long player, long field2, int flag, int level, Long bgm,
                                       int[] house, int[] hill, List<int[]> added) {
        return enterMoveZone(owner, ownerName, planetName, player, field2, flag, level, SETTINGS[1], bgm, house, hill, added);
    }

    /** ... with the planet grade (settings byte 1 = info b5: the planet's size, K 0x74657d; T1 1, PuPlanetGradeUp). */
    public static byte[] enterMoveZone(long owner, String ownerName, String planetName, long player, long field2, int flag, int level, int grade,
                                       Long bgm, int[] house, int[] hill, List<int[]> added) {
        byte[] settings = SETTINGS.clone();
        settings[0] = (byte) level;
        settings[1] = (byte) grade;
        settings[2] = (byte) flag;
        int h = indexOf(settings, new byte[] {1, 1, 0, 3, 4, 0});
        settings[h + 3] = (byte) house[0];
        settings[h + 4] = (byte) house[1];
        int k = indexOf(settings, HILL_RECORD);
        settings[k + 3] = (byte) hill[0];
        settings[k + 4] = (byte) hill[1];
        if (bgm != null) {
            int at = k;
            byte[] withBgm = new byte[settings.length + 2];
            System.arraycopy(settings, 0, withBgm, 0, at + 5);
            withBgm[at + 5] = 2;
            withBgm[at + 6] = 1;
            withBgm[at + 7] = (byte) (long) bgm;
            System.arraycopy(settings, at + 6, withBgm, at + 8, settings.length - at - 6);
            settings = withBgm;
        }
        if (!added.isEmpty()) {
            // added areas ({number, type, x, y}, no payload) after the hill record; the area count before the house record
            int end = k + 6 + (bgm != null ? 2 : 0);
            byte[] grown = new byte[settings.length + 6 * added.size()];
            System.arraycopy(settings, 0, grown, 0, end);
            int p = end;
            for (int[] a : added) {
                grown[p++] = (byte) a[0];
                grown[p++] = (byte) a[1];
                grown[p++] = 0;
                grown[p++] = (byte) a[2];
                grown[p++] = (byte) a[3];
                grown[p++] = 0;
            }
            System.arraycopy(settings, end, grown, p, settings.length - end);
            grown[h - 4] = (byte) (2 + added.size());
            settings = grown;
        }
        byte[] block = new PacketWriter(128).u32(owner).wstr(ownerName).wstr(planetName).bytes(settings).toBytes();
        return PacketWriter.message("PdChaMoveZone").u32(3).u32(owner).zeros(8).u32(0).u32(field2).u32(player).u32(0)
                .f32((float) ENTER_POS[0]).f32((float) ENTER_POS[1]).f32((float) ENTER_POS[2])
                .bytes(Arrays.copyOfRange(T1_ENTER, 48, BLOCK_AT - 4)).u32(block.length).bytes(block)
                .bytes(Arrays.copyOfRange(T1_ENTER, BLOCK_AT + BLOCK_LEN, T1_ENTER.length)).toBytes();
    }

    /**
     * PdPlanetOp [u32 owner][u32 1][u32 op] + payload (T3: op 16 flag [u8], 0x0800 furniture, 0x8000 field, 0x400 [u8 0]).
     * The first u32 is the planet's OWNER: the K handler 0x7a8370 applies the elements only when it equals the owner of
     * the planet zone the player is in (T3's owner was character 1, hence its 1; Java sent 1 for every owner until
     * 2026-10-21, so the K client dropped every furniture / field / flag / level op - WORK.md 4.80).
     */
    public static PacketWriter planetOp(long owner, long op) {
        return PacketWriter.message("PdPlanetOp").u32(owner).u32(1).u32(op);
    }

    /** op 0x4: the planet level (info b4, merge 0x4ed400). */
    public static byte[] levelOp(long owner, int level) {
        return planetOp(owner, 0x4).u8(level).toBytes();
    }

    /** op 0x8000 on the hill area: the same record with the BGM payload [u8 1][u8 id] (overwrite by area number). */
    public static byte[] hillOp(long owner, long bgm, int[] hill) {
        return planetOp(owner, 0x8000).u8(2).u8(2).u8(0).u8(hill[0]).u8(hill[1]).u8(2).u8(1).u8((int) bgm).toBytes();
    }

    /** op 0x0800: furniture [u16 index][u32 item][16 B 0][u16 x][u16 y][u16 0][u16 dir] (T3 2/2). */
    public static byte[] furnitureOp(long owner, int index, long item, int x, int y, int dir) {
        return furnitureOp(owner, FURNI_INSERT, index, item, x, y, dir);
    }

    /**
     * furniture element masks (K merge 0x4ed400 + apply 0x746ed0, 2026-10-21): 0x800 insert at number - 1 (clamped to the
     * list end) + show, 0x1000 hide only (the list keeps it: lifted), 0x2000 delete by number + hide, 0x4000 x / y / +0x1c /
     * rotation / size by number + show again. All carry the 30 B furniture record.
     */
    public static final int FURNI_INSERT = 0x0800;
    public static final int FURNI_HIDE = 0x1000;
    public static final int FURNI_DELETE = 0x2000;
    public static final int FURNI_UPDATE = 0x4000;

    public static byte[] furnitureOp(long owner, int mask, int index, long item, int x, int y, int dir) {
        return planetOp(owner, mask).u16(index).u32(item).zeros(16).u16(x).u16(y).u16(0).u16(dir).toBytes();
    }

    /** op 0x8: the planet grade (info b5). */
    public static byte[] gradeOp(long owner, int grade) {
        return planetOp(owner, 0x8).u8(grade).toBytes();
    }

    /** the field soil of a new planet (T3 entry block: e8 03). */
    public static final int FIELD_SOIL = 1000;

    /**
     * op 0x8000: the field [u8 3][u8 3][u16 0][u8 5][u8 0x1b][u8 2][u32 crop][u32 wire time][u32 watered wire time]
     * [u32 0][u32 0][u16 soil][u16 0][u16 0] (T3 3/3: planted, watered, harvested; the leading bytes as T3 sent them -
     * field number 3 of a level 1 planet LIKELY, the others UNKNOWN).
     */
    public static byte[] fieldOp(long owner, long crop, long time, long watered, int soil) {
        return planetOp(owner, 0x8000).u8(3).u8(3).u16(0).u8(5).u8(0x1b).u8(2).u32(crop).u32(time).u32(watered).u32(0).u32(0)
                .u16(soil).u16(0).u16(0).toBytes();
    }

    /** the captured spring appear with this server's clock. */
    public static byte[] springAppear(long clock) {
        return springAppear(clock, AREA_HOME[1]);
    }

    /** ... with the house at chunk {x, y}: the well (#well of the house template) moves 8 world units per chunk. */
    public static byte[] springAppear(long clock, int[] house) {
        byte[] b = T1_SPRING_APPEAR.clone();
        PacketReader r = new PacketReader(b, SPRING_POS_AT);
        float x = r.f32();
        float y = r.f32();
        byte[] p = new PacketWriter(8).f32(x + 8 * (house[0] - AREA_HOME[1][0])).f32(y + 8 * (house[1] - AREA_HOME[1][1])).toBytes();
        System.arraycopy(p, 0, b, SPRING_POS_AT, 8);
        byte[] c = new PacketWriter(4).u32(clock).toBytes();
        System.arraycopy(c, 0, b, SPRING_CLOCK_AT, 4);
        return b;
    }

    /** the well item of a planet level. */
    public Long wellItem(int level) {
        Long it = null;
        for (long[] w : db.get().wells()) {
            if (level >= w[0]) {
                it = w[1];
            }
        }
        return it;
    }

    /** the WellItem expireDateDelta of a PiPlanetDailyGift index (d+5T00:00:00 for 별빛 담은 이슬), or "" (ItemExpiry). */
    public String dailyGiftExpire(int idx) {
        List<String> ex = db.get().extraExpire();
        return idx >= 0 && idx < ex.size() ? ex.get(idx) : "";
    }

    /** {item, count} of one PiPlanetDailyGift index, or null. */
    public long[] dailyGift(int idx, int level, RandomGenerator rng) {
        if (idx < 0) {
            Long it = wellItem(level);
            return it == null ? null : new long[] {it, 1};
        }
        List<double[]> ex = db.get().extra();
        if (idx >= ex.size()) {
            return null;
        }
        double[] e = ex.get(idx);
        return rng.nextDouble() < e[0] ? new long[] {(long) e[1], (long) e[2]} : null;
    }

    /** PlanetDb resetHour 0: the local day. */
    public static String today() {
        return LocalDate.now().toString();
    }

    public static byte[] boardRecord(Map<String, Object> post) {
        return new PacketWriter(64).u32(((Number) post.get("kind")).longValue()).wstr(String.valueOf(post.get("body")))
                .u32(((Number) post.get("author")).longValue()).wstr(String.valueOf(post.get("author_name")))
                .u32(((Number) post.get("time")).longValue()).u16(((Number) post.getOrDefault("secret", 0)).intValue()).toBytes();
    }

    /** owner id of a PuPlanetEnter. */
    public static long enterOwner(byte[] body) {
        return body.length >= 8 ? new PacketReader(body, 4).u32() : 0;
    }
}
