package dev.everplanet.server.protocol;

import java.util.Arrays;

/**
 * Fields of a PdChaMoveZone body the server reads or patches (offsets include the 4-byte class hash).
 *
 * <pre>
 *  +4  .. +19  zoneKey (16 B, echoed by the client in PuChaMoveZoneAck)
 *  +20         u32 map id
 *  +24         u32 field2 = zone creation server tick
 * </pre>
 *
 * field2 must be on the same clock as the PrSyncTick high dword: a captured T1 value puts the Korean
 * client's static map props in the future and they lose collision (reference collision-k-vs-t1.md 15-16).
 */
public final class MoveZone {

    private MoveZone() {
    }

    public static long mapId(byte[] moveZone) {
        return new PacketReader(moveZone, 20).u32();
    }

    public static byte[] zoneKey(byte[] moveZone) {
        return Arrays.copyOfRange(moveZone, 4, 20);
    }

    /** a copy of {@code moveZone} with field2 replaced. */
    public static byte[] withField2(byte[] moveZone, long field2) {
        byte[] out = moveZone.clone();
        byte[] v = new PacketWriter(4).u32(field2).toBytes();
        System.arraycopy(v, 0, out, 24, 4);
        return out;
    }

    /** arrival position (world units) of the form without a buff list ([u32 0] at 32, f32 x, y, z at 36), else null. */
    public static double[] pos(byte[] moveZone) {
        if (moveZone == null || moveZone.length < 48 || new PacketReader(moveZone, 32).u32() != 0) {
            return null;
        }
        PacketReader r = new PacketReader(moveZone, 36);
        double x = r.f32();
        double y = r.f32();
        double z = r.f32();
        return Double.isFinite(x) && Double.isFinite(y) && Math.abs(x) < 10000 && Math.abs(y) < 10000 ? new double[] {x, y, z} : null;
    }

    public static long field2(byte[] moveZone) {
        return new PacketReader(moveZone, 24).u32();
    }
}
