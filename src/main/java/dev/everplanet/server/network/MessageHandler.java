package dev.everplanet.server.network;

import java.io.IOException;

/**
 * Handles one client request. {@code body} is the whole message body including its class hash.
 *
 * <p>A functional interface, so handlers are registered as method references
 * ({@code dispatcher.register("PqLogin", this::onLogin)}) instead of one class per message.
 * {@link IOException} = the connection itself failed (sending the answer); it ends the connection.
 */
@FunctionalInterface
public interface MessageHandler {
    void handle(ClientConnection connection, byte[] body) throws IOException;
}
