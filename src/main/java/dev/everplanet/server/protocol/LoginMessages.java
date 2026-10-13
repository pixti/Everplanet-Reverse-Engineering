package dev.everplanet.server.protocol;

/**
 * Messages of the connection / login phase that the server <em>generates</em> (every other login-phase
 * answer is original captured bytes, see {@code fixture.T1LoginProfile}).
 *
 * <p>Layouts: Python reference tools/local_server/messages.py, analysis/reports/net-message-schema.md and
 * t1-server-state-machine.md of the reference project. Byte equality with the Python builders is checked
 * by {@code LoginMessagesTest} (golden values exported from Python).
 */
public final class LoginMessages {

    public static final int TOKEN_LENGTH = 32;

    private LoginMessages() {
    }

    /**
     * PcFirstMessage, sent by the server first on every connection:
     * [u32 0][u16 0][u8 country][u16 patchVer][wstr patchInfo][u32 keyA][u32 keyB][32 B].
     * keyA == keyB makes the client use connection key 0 = plaintext.
     * country: 209 = T1/T2 value; the Korean client compares it with its own byte (118 used with K, LIKELY).
     */
    public static byte[] pcFirstMessage(int country) {
        return PacketWriter.message("PcFirstMessage")
                .u32(0).u16(0).u8(country).u16(0).wstr("")
                .u32(0).u32(0).zeros(32)
                .toBytes();
    }

    /** client tick inside PqSyncTick [u32 hash][u32 client tick]; 0 when the request is too short (Python: same). */
    public static long syncTickClientTick(byte[] body) {
        return body.length >= 8 ? new PacketReader(body, 4).u32() : 0;
    }

    /**
     * PrSyncTick = [u32 echo of the PqSyncTick client tick][u32 server tick ms]. The client derives
     * rtt / clock offset from it (T1 0x6582e3); a wrong high dword puts the map props "in the future"
     * (reference collision-k-vs-t1.md 15).
     */
    public static byte[] prSyncTick(long clientTick, long serverTick) {
        return PacketWriter.message("PrSyncTick").u32(clientTick).u32(serverTick).toBytes();
    }

    /** u64 server address: ip[4] in network order + port u16 LE + u16 tail (T1: 0). CONFIRMED on T1-1. */
    static PacketWriter address(PacketWriter w, String ipv4, int port) {
        String[] parts = ipv4.split("\\.");
        if (parts.length != 4) {
            throw new IllegalArgumentException("not an IPv4 address: " + ipv4);
        }
        for (String p : parts) {
            int v = Integer.parseInt(p);
            if (v < 0 || v > 255) {
                throw new IllegalArgumentException("not an IPv4 address: " + ipv4);
            }
            w.u8(v);
        }
        return w.u16(port).u16(0);
    }

    /** token block [u8 1][u32 32][32 raw bytes]; the client echoes the 32 bytes in the next connection's first request. */
    static PacketWriter tokenBlock(PacketWriter w, byte[] token) {
        if (token.length != TOKEN_LENGTH) {
            throw new IllegalArgumentException("token must be 32 bytes, got " + token.length);
        }
        return w.u8(1).u32(TOKEN_LENGTH).bytes(token);
    }

    /** PrWorldSelect, T1 real-server form (53 B): [i32 result][u64 world server address][token block]. */
    public static byte[] prWorldSelect(String ipv4, int port, byte[] token) {
        PacketWriter w = PacketWriter.message("PrWorldSelect").i32(0);
        return tokenBlock(address(w, ipv4, port), token).toBytes();
    }

    /** PdChaMoveServer (49 B), sent right after PrChaSelect: [u64 game server address][token block]. */
    public static byte[] pdChaMoveServer(String ipv4, int port, byte[] token) {
        return tokenBlock(address(PacketWriter.message("PdChaMoveServer"), ipv4, port), token).toBytes();
    }
}
