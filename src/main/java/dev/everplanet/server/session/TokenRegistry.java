package dev.everplanet.server.session;

import dev.everplanet.server.protocol.LoginMessages;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 32-byte hand-over tokens: PrWorldSelect issues a WORLD token (echoed in PqWorldMoveIn on the next
 * connection), PdChaMoveServer a GAME token (echoed in PuChaEnterServer).
 *
 * <p>The Python reference only logs a mismatch and answers anyway (localhost, single user); this class keeps
 * that behaviour - {@link #check} reports, the flow decides.
 *
 * <p>Keys are hex strings because {@code byte[]} uses identity equals/hashCode and cannot be a map key.
 */
public final class TokenRegistry {

    public enum Kind { WORLD, GAME }

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Kind> tokens = new ConcurrentHashMap<>();

    public byte[] issue(Kind kind) {
        byte[] token = new byte[LoginMessages.TOKEN_LENGTH];
        random.nextBytes(token);
        tokens.put(HexFormat.of().formatHex(token), kind);
        return token;
    }

    public boolean check(byte[] token, Kind kind) {
        return token != null && kind == tokens.get(HexFormat.of().formatHex(token));
    }
}
