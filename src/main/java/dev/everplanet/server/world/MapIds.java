package dev.everplanet.server.world;

import dev.everplanet.server.protocol.PacketWriter;

/**
 * Map / object id rules (Python reference world_state.py, CONFIRMED on captures unless noted).
 *
 * <pre>
 * field map id        = MapDb group * 256 + map ('n1:1' -> 257)
 * dungeon map id      = 0x400000 | N << 10 | layer << 3 | variant ('i1' L1V1 0x00400409; layer/variant split LIKELY)
 * zoneKey (16 B)      = field [u32 1][u16 map][10 B 0]; dungeon [u32 2][u32 map][u32 0][u32 1]; planet [u32 3][u32 owner][8 B]
 * object instance     = 0x70000000 | map << 12 | slot (field), 0x70000000 | N << 20 | slot (dungeon L1V1)
 *                       slot order: NPCs, spawned monsters, portals, reactors, breakables (map file order)
 * </pre>
 */
public final class MapIds {

    public static final int DUNGEON_BIT = 0x400000;

    private MapIds() {
    }

    public static boolean isDungeon(long mapId) {
        return (mapId & DUNGEON_BIT) != 0;
    }

    public static long dungeonMapId(int n, int layer, int variant) {
        return DUNGEON_BIT | ((long) n << 10) | ((long) layer << 3) | variant;
    }

    /** {N, layer, variant} of a dungeon map id. */
    public static int[] dungeonParts(long mapId) {
        return new int[] {(int) (mapId >> 10) & 0xff, (int) (mapId >> 3) & 0x7f, (int) mapId & 7};
    }

    public static byte[] zoneKey(long mapId) {
        if (isDungeon(mapId)) {
            return new PacketWriter(16).u32(2).u32(mapId).u32(0).u32(1).toBytes();
        }
        return new PacketWriter(16).u32(1).u16((int) mapId).zeros(10).toBytes();
    }

    /** object instance of a map slot. Dungeon layer / variant > 1: this server's band choice (UNKNOWN, no capture). */
    public static long objectInstance(long mapId, int slot) {
        if (isDungeon(mapId)) {
            int[] p = dungeonParts(mapId);
            return 0x70000000L | ((long) p[0] << 20) | ((long) (p[1] - 1) << 16) | ((long) (p[2] - 1) << 14) | slot;
        }
        return 0x70000000L | (mapId << 12) | slot;
    }

    /** 'iN' / 'iN:...' -> N, else null. */
    public static Integer targetDungeon(String targetRaw) {
        String t = targetRaw == null ? "" : targetRaw.replace(" ", "");
        if (t.startsWith("i")) {
            String n = t.substring(1).split(":")[0];
            if (!n.isEmpty() && n.chars().allMatch(Character::isDigit)) {
                return Integer.parseInt(n);
            }
        }
        return null;
    }

    /** 'nG:M' -> G * 256 + M; dungeons / other kinds -> null. */
    public static Integer targetMapNumeric(String targetRaw) {
        String t = targetRaw == null ? "" : targetRaw.replace(" ", "");
        if (t.startsWith("n") && t.contains(":")) {
            String[] gm = t.substring(1).split(":", 2);
            if (isNum(gm[0]) && isNum(gm[1])) {
                return Integer.parseInt(gm[0]) * 256 + Integer.parseInt(gm[1]);
            }
        }
        return null;
    }

    /**
     * PdPortalAppear target code: 0 for a field map (CONFIRMED 11/11); dungeon 'iN' -> 0x400000 | N << 10 (LIKELY 2/2);
     * other kinds UNKNOWN -> 0.
     */
    public static long portalTargetCode(String targetRaw) {
        Integer n = targetDungeon(targetRaw);
        return n == null ? 0 : DUNGEON_BIT | ((long) n << 10);
    }

    private static boolean isNum(String s) {
        return !s.isEmpty() && s.chars().allMatch(Character::isDigit);
    }
}
