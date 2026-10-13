package dev.everplanet.server.data;

/**
 * Required game data is missing or malformed. Thrown while loading, never swallowed: a server that silently runs with
 * a default instead of the original table would send wrong values to the client.
 */
public class DataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DataException(String message) {
        super(message);
    }

    public DataException(String message, Throwable cause) {
        super(message, cause);
    }
}
