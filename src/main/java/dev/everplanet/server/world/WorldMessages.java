package dev.everplanet.server.world;

import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.util.HexFormat;

/**
 * Map entry / object appear messages serialized from the world state (Python reference world_state.py serializers;
 * analysis/reports/appear-generation.md). Positions are doubles from the map file text, written as float32.
 */
public final class WorldMessages {

    /** tail of the game-server entry form (62 B) and the portal / move form (73 B). */
    public static final byte[] MZ_TAIL_ENTRY = {1, 0, 0, 0, 0, 0};
    public static final byte[] MZ_TAIL_PORTAL = new byte[17];
    private static final float[] ORIENT_IDENTITY = {1f, 0f, 0f, 0f};
    private static final byte[] MONSTER_MASK = HexFormat.of().parseHex("070000000000000000000400000000");
    private static final byte[] BREAKABLE_MASK = HexFormat.of().parseHex("030000000000000000000400000000");

    private WorldMessages() {
    }

    /**
     * PdChaMoveZone [zoneKey 16][u32 map][u32 field2][u32 player][u32 0][f32 x,y,z][i32 -1][u32 0][tail]
     * field2 = the zone's creation server tick (same clock as PrSyncTick) - CONFIRMED (collision-k-vs-t1.md 15).
     */
    public static byte[] moveZone(long mapId, long playerId, double[] pos, long field2, byte[] tail) {
        return PacketWriter.message("PdChaMoveZone").bytes(MapIds.zoneKey(mapId)).u32(mapId).u32(field2).u32(playerId).u32(0)
                .f32((float) pos[0]).f32((float) pos[1]).f32((float) pos[2]).i32(-1).u32(0).bytes(tail).toBytes();
    }

    /**
     * PdNpcAppear (45 B, standing NPC) [u32 inst][u32 npc][u16 x4][u16 y4][f32 x4 orient][u8 0][u8 0][u32 0][u8 0][u8 0]
     * [u32 state 1][u8 0]; x, y = round(pos x 4), orient absent -> 16 zero bytes. CONFIRMED 50/50.
     */
    public static byte[] npcAppear(long inst, long npcId, int x4, int y4, float[] orient) {
        PacketWriter w = PacketWriter.message("PdNpcAppear").u32(inst).u32(npcId).u16(x4).u16(y4);
        if (orient != null) {
            for (float f : orient) {
                w.f32(f);
            }
        } else {
            w.zeros(16);
        }
        return w.u8(0).u8(0).u32(0).u8(0).u8(0).u32(1).u8(0).toBytes();
    }

    /**
     * PdNpcAppear of a path NPC (65 B, T1 8/8 for 2 walkers): the standing form with state 3, then [u8 3][x][y][8 x 0]
     * [x][y][x][y] (a move block at the spawn point; T1 repeated the spawn point even while the NPC walked).
     */
    public static byte[] npcAppearPath(long inst, long npcId, int x4, int y4, float[] orient) {
        PacketWriter w = PacketWriter.message("PdNpcAppear").u32(inst).u32(npcId).u16(x4).u16(y4);
        if (orient != null) {
            for (float f : orient) {
                w.f32(f);
            }
        } else {
            w.zeros(16);
        }
        return w.u8(0).u8(0).u32(0).u8(0).u8(0).u32(3).u8(3).u16(x4).u16(y4).zeros(8).u16(x4).u16(y4).u16(x4).u16(y4).toBytes();
    }

    /** PdNpcIdlePathMove [inst][x0][y0][x1][y1][u32 sequence][f32 speed] (T1 94 / 94, the sequence counts up per NPC). */
    public static byte[] npcIdlePathMove(long inst, int x0, int y0, int x1, int y1, long seq, double speed) {
        return PacketWriter.message("PdNpcIdlePathMove").u32(inst).u16(x0).u16(y0).u16(x1).u16(y1).u32(seq).f32((float) speed).toBytes();
    }

    /**
     * PdPortalAppear [u32 inst][u16 0][u16 0][u8 1][f32 x,y,z][f32 x4 orient (1,0,0,0)][u32 target code][u32 0]
     * [u8 isInvisible][u8 1][wstr modelPath] - CONFIRMED 13/13.
     */
    public static byte[] portalAppear(long inst, double[] pos, float[] orient, long targetCode, int invisible, String model) {
        PacketWriter w = PacketWriter.message("PdPortalAppear").u32(inst).u16(0).u16(0).u8(1)
                .f32((float) pos[0]).f32((float) pos[1]).f32((float) pos[2]);
        for (float f : orient != null ? orient : ORIENT_IDENTITY) {
            w.f32(f);
        }
        return w.u32(targetCode).u32(0).u8(invisible).u8(1).wstr(model == null ? "" : model).toBytes();
    }

    /**
     * PdReactorAppear (70 B) [u32 inst][u32 reactorId][u32 ordinal][i32 -1][f32 x,y,z][f32 x4 orient][f32 scale][u32 0]
     * [u32 clock][wstr ""][u32 0][u8 0][u8 0]; clock = server tick at sending. CONFIRMED 144/144.
     */
    public static byte[] reactorAppear(long inst, long reactorId, int ordinal, double[] pos, float[] orient, float scale, long clock) {
        return reactorBody("PdReactorAppear", inst, reactorId, ordinal, pos, orient, scale, clock);
    }

    /** PdReactorSpawn: the PdReactorAppear body for a reactor created now (T3 29 spawns, T1 1 by a quest item). */
    public static byte[] reactorSpawn(long inst, long reactorId, double[] pos, long clock) {
        return reactorBody("PdReactorSpawn", inst, reactorId, 0, pos, null, 1f, clock);
    }

    private static byte[] reactorBody(String cls, long inst, long reactorId, int ordinal, double[] pos, float[] orient, float scale, long clock) {
        PacketWriter w = PacketWriter.message(cls).u32(inst).u32(reactorId).u32(ordinal).i32(-1)
                .f32((float) pos[0]).f32((float) pos[1]).f32((float) pos[2]);
        for (float f : orient != null ? orient : ORIENT_IDENTITY) {
            w.f32(f);
        }
        return w.f32(scale).u32(0).u32(clock).wstr("").u32(0).u8(0).u8(0).toBytes();
    }

    /**
     * PcMonsterAppear (93 B) [u32 inst][u32 monster][u8 rank][mask][u8 0][u8 1][u8 2][u8 level][vint HP][u8 0][u32 0]
     * [xy][u32 state 2][3 x u32 0][xy][xy][u32 0][u8 3][xy][u32 0][u32 0][xy][xy][u8 0] - xy = [u16 x4][u16 y4].
     * Level is a u8 (a 2-byte vint breaks the original reader at L57). CONFIRMED 532/532 rolls, 664/667 HP.
     */
    public static byte[] monsterAppear(long inst, long monsterId, int level, int hp, int x4, int y4, int rank) {
        PacketWriter w = PacketWriter.message("PcMonsterAppear").u32(inst).u32(monsterId).u8(rank).bytes(MONSTER_MASK)
                .u8(0).u8(1).u8(2).u8(level).vint(hp).u8(0).u32(0);
        xy(w, x4, y4).u32(2).u32(0).u32(0).u32(0);
        xy(xy(w, x4, y4), x4, y4).u32(0).u8(3);
        xy(w, x4, y4).u32(0).u32(0);
        return xy(xy(w, x4, y4), x4, y4).u8(0).toBytes();
    }

    private static PacketWriter xy(PacketWriter w, int x4, int y4) {
        return w.u16(x4 & 0xffff).u16(y4 & 0xffff);
    }

    /** fields of a captured PcMonsterAppear (layout of {@link #monsterAppear}). */
    public record MonsterAppear(long inst, long monster, int rank, int level, int hp, int x, int y, int length) {
    }

    public static MonsterAppear parseMonsterAppear(byte[] b) {
        PacketReader r = new PacketReader(b, 4);
        long inst = r.u32();
        long mid = r.u32();
        int level = b[31] & 0xff;
        PacketReader h = new PacketReader(b, 32);
        int hp = h.vint();
        PacketReader p = new PacketReader(b, h.position() + 5);
        int x = p.u16();
        int y = p.u16();
        return new MonsterAppear(inst, mid, b[12] & 0xff, level, hp, x, y, b.length);
    }

    /**
     * PdBreakableAppear 68 B (T1 513 100/100) [u32 inst][u32 id][15 B mask][u8 0][u8 1][u8 5][u8 1][u8 flag][u16 x4]
     * [u16 y4][f32 x,y,z][f32 x4 rotation][f32 scale]; flag 0x01 regenerating, 0x10 fixed, | 0x02 orient.
     */
    public static byte[] breakableAppear(long inst, long id, double[] pos, float[] orient, float scale, boolean regenerates) {
        int fl = (regenerates ? 0x01 : 0x10) | (orient != null ? 0x02 : 0);
        PacketWriter w = PacketWriter.message("PdBreakableAppear").u32(inst).u32(id).bytes(BREAKABLE_MASK).u8(0).u8(1).u8(5).u8(1).u8(fl)
                .u16((int) Math.rint(pos[0] * 4)).u16((int) Math.rint(pos[1] * 4))
                .f32((float) pos[0]).f32((float) pos[1]).f32((float) pos[2]);
        for (float f : orient != null ? orient : ORIENT_IDENTITY) {
            w.f32(f);
        }
        return w.f32(scale).toBytes();
    }
}
