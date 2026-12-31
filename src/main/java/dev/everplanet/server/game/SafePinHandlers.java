package dev.everplanet.server.game;

import dev.everplanet.server.character.CharacterIdCodec;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketWriter;

import java.util.Arrays;
import java.util.HexFormat;

/**
 * 금고 비밀번호 (bank / vault PIN, WORK.md 4.105; K static analysis, no capture).
 * <pre>
 * PqSafePinRegister / Check / Unregister [32 B]   PqSafePinChange [32 B old][32 B new]   PqSafePinInit []
 * -> PrSafePin* [u32 code][u8 S-box n][3 B][4 B S-box u32]    (K handlers 0x7a5860 / 0x7a5950 / 0x7a5a40 / 0x7a5b30 / 0x7a5c20:
 *    +0xc code, +0x10 u8 decoded through the inverse table 0xe615c0, +0x14 u32 through 0x7551f0; the same 12 bytes as the
 *    captured PrUserPin2Check '00000000 7c000000 ba7c7089' = code 0, n 1, 0)
 * </pre>
 * Codes (K table): 0, 170 safePinMismatch, 171 NotReady, 172 Already. The check window 0x7f0940 shows
 * 'BankPin.SafePinMismatchLocked' for 170 with n = 5, so n = the wrong tries. The 32 bytes are kept as hex in the save; the
 * init request (real server: reset two days later) clears the PIN at once.
 */
public final class SafePinHandlers {

    static final int MISMATCH = 170;
    static final int NOT_READY = 171;
    static final int ALREADY = 172;
    /** wrong tries at which the K check window 0x7f0940 says 'BankPin.SafePinMismatchLocked' (code 170, n = 5). */
    static final int LOCK_TRIES = 5;

    public void register(MessageDispatcher d) {
        d.register("PqSafePinRegister", (c, b) -> {
            PlayerCharacter pc = c.game().player();
            String pin = pin(b, 4);
            int code = pin == null ? NOT_READY : pc.safePin() != null ? ALREADY : 0;
            if (code == 0) {
                pc.setSafePin(pin);
                c.game().save("safe pin");
            }
            answer(c.game(), "PrSafePinRegister", code, 0, "register");
        }).register("PqSafePinCheck", (c, b) -> check(c.game(), "PrSafePinCheck", pin(b, 4), null))
                .register("PqSafePinUnregister", (c, b) -> check(c.game(), "PrSafePinUnregister", pin(b, 4), "unregister"))
                .register("PqSafePinChange", (c, b) -> {
                    String nw = pin(b, 36);
                    if (nw == null) {
                        answer(c.game(), "PrSafePinChange", NOT_READY, 0, "change: short request");
                        return;
                    }
                    check(c.game(), "PrSafePinChange", pin(b, 4), nw);
                })
                .register("PqSafePinInit", (c, b) -> {
                    c.game().player().setSafePin(null);
                    c.game().save("safe pin init");
                    answer(c.game(), "PrSafePinInit", 0, 0, "init: cleared at once (real server: two days later)");
                });
    }

    /** check / unregister ({@code then} "unregister") / change ({@code then} = the new PIN); no PIN registered = 0 (open). */
    private static void check(GameSession s, String cls, String given, String then) {
        PlayerCharacter pc = s.player();
        String have = pc.safePin();
        if (have == null) {
            answer(s, cls, cls.equals("PrSafePinCheck") ? 0 : NOT_READY, 0, "no PIN registered");
            return;
        }
        if (pc.safePinFails() >= LOCK_TRIES) {
            // the client already showed 'SafePinMismatchLocked' (170 with n = 5, K 0x7f0940): a locked PIN stays locked until
            // PqSafePinInit - a right PIN after the lock message must not open the vault
            answer(s, cls, MISMATCH, LOCK_TRIES, "locked after " + pc.safePinFails() + " wrong tries");
            return;
        }
        boolean ok = have.equals(given);
        int fails = pc.safePinFailed(!ok);
        if (!ok) {
            s.save("safe pin wrong try");                   // the count is kept with the PIN (a relog does not unlock)
            answer(s, cls, MISMATCH, Math.min(fails, LOCK_TRIES), "wrong PIN (" + fails + ")");
            return;
        }
        if ("unregister".equals(then)) {
            pc.setSafePin(null);
            s.save("safe pin unregister");
        } else if (then != null) {
            pc.setSafePin(then);
            s.save("safe pin change");
        }
        answer(s, cls, 0, 0, then == null ? "check ok" : then.equals("unregister") ? "unregistered" : "changed");
    }

    private static void answer(GameSession s, String cls, int code, int n, String why) {
        PacketWriter w = PacketWriter.message(cls).u32(code).bytes(CharacterIdCodec.encodeU8(n)).zeros(3).bytes(CharacterIdCodec.encode(0));
        s.send(cls, w.toBytes(), "gen(safe PIN " + why + ": code " + code + ")");
    }

    private static String pin(byte[] b, int from) {
        return b.length >= from + 32 ? HexFormat.of().formatHex(Arrays.copyOfRange(b, from, from + 32)) : null;
    }
}
