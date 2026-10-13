package dev.everplanet.server.protocol;

/**
 * A message body does not have the layout its reader expects (too short, impossible length...).
 *
 * <p>Unchecked on purpose: a malformed request is a defect of one message, not something every caller
 * can recover from. The connection's dispatch loop catches it per message, logs it and keeps the
 * connection (same policy as the Python reference: "one bad request must not drop the client").
 */
public class PacketFormatException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PacketFormatException(String message) {
        super(message);
    }
}
