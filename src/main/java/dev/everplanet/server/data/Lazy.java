package dev.everplanet.server.data;

import java.util.function.Supplier;

/**
 * A value computed on first use and then kept (thread-safe memoization).
 *
 * <p>Game tables are large (the item catalog alone is 55 MB of JSON) and most features need only a few of them, so
 * each table is loaded the first time something asks for it - like the Python reference's module-level caches.
 * {@code volatile} + double-checked locking guarantees every thread sees the fully built value exactly once.
 */
public final class Lazy<T> implements Supplier<T> {

    private final Supplier<T> loader;
    private volatile T value;

    private Lazy(Supplier<T> loader) {
        this.loader = loader;
    }

    public static <T> Lazy<T> of(Supplier<T> loader) {
        return new Lazy<>(loader);
    }

    @Override
    public T get() {
        T v = value;
        if (v == null) {
            synchronized (this) {
                v = value;
                if (v == null) {
                    v = loader.get();
                    if (v == null) {
                        throw new IllegalStateException("lazy loader returned null");
                    }
                    value = v;
                }
            }
        }
        return v;
    }
}
