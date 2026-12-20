package gratis;

import java.util.HashMap;
import java.util.UUID;
import java.util.function.Supplier;

/** Server-issued bearer capabilities. Access only under the endpoint lock. */
final class Sessions<T> {
    record Entry<T>(String token, long end, T state) {}
    private final HashMap<String, Entry<T>> active = new HashMap<>();

    Entry<T> open(String token, Supplier<T> factory) {
        long now = System.currentTimeMillis();
        active.values().removeIf(entry -> entry.end <= now);
        if (!token.equals("-")) return active.get(token);
        if (active.size() >= 64) return null;
        String id = UUID.randomUUID().toString();
        var entry = new Entry<>(id, now + 600_000, factory.get());
        active.put(id, entry);
        return entry;
    }
}
