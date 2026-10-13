package dev.everplanet.server.network;

import dev.everplanet.server.protocol.ClassHash;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Class hash -> handler. Filled once at start-up, then only read (by many connection threads): registration
 * after {@link #freeze()} is rejected, which keeps the plain {@link HashMap} safe to share.
 *
 * <p>Python reference: {@code getattr(self, 'on_' + name)}. A map lookup replaces reflection and an unknown
 * name becomes a start-up error instead of a silently unused method.
 */
public final class MessageDispatcher {

    private final Map<Integer, MessageHandler> handlers = new HashMap<>();
    private final Map<Integer, String> names = new HashMap<>();
    private boolean frozen;

    public MessageDispatcher register(String className, MessageHandler handler) {
        if (frozen) {
            throw new IllegalStateException("dispatcher already in use");
        }
        int hash = ClassHash.of(className);
        if (handlers.putIfAbsent(hash, handler) != null) {
            throw new IllegalArgumentException("handler for " + className + " registered twice");
        }
        names.put(hash, className);
        return this;
    }

    public MessageDispatcher freeze() {
        frozen = true;
        return this;
    }

    /** handler for a class hash, or {@code null} when the request is not handled. */
    public MessageHandler handlerFor(int classHash) {
        return handlers.get(classHash);
    }

    /** names of the handled classes (for the log name table). */
    public Set<String> handledNames() {
        return Set.copyOf(names.values());
    }
}
