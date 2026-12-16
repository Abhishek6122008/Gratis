package gratis;

import java.util.LinkedHashMap;

/** Byte-weighted S3-FIFO. Hits increment a capped counter without moving the key. */
final class S3Fifo extends Eviction {
    private static final class Entry {
        long bytes;
        int hits;
    }

    private final LinkedHashMap<Key, Entry> small = new LinkedHashMap<>();
    private final LinkedHashMap<Key, Entry> main = new LinkedHashMap<>();
    private final LinkedHashMap<Key, Long> ghost = new LinkedHashMap<>();
    private long smallBytes;
    private long ghostBytes;

    S3Fifo(long limit) { super(limit); }

    void record(Key key, long bytes) {
        if (bytes == 0) {
            remove(key);
            return;
        }
        Entry entry = small.get(key);
        boolean probation = entry != null;
        if (!probation) entry = main.get(key);
        if (entry == null) {
            entry = new Entry();
            Long previous = ghost.remove(key);
            probation = previous == null;
            if (!probation) ghostBytes -= previous;
            (probation ? small : main).put(key.copy(), entry);
        } else {
            entry.hits = Math.min(3, entry.hits + 1);
        }
        if (probation) smallBytes += bytes - entry.bytes;
        used += bytes - entry.bytes;
        entry.bytes = bytes;
    }

    void remove(Key key) {
        Entry entry = small.remove(key);
        if (entry != null) smallBytes -= entry.bytes;
        else entry = main.remove(key);
        if (entry != null) used -= entry.bytes;
    }

    Key victim() {
        evicted++;
        while (smallBytes > limit / 10 || main.isEmpty()) {
            var head = small.firstEntry();
            Entry entry = head.getValue();
            if (entry.hits < 2) {
                ghost.put(head.getKey(), entry.bytes);
                ghostBytes += entry.bytes;
                while (ghostBytes > limit - limit / 10) ghostBytes -= ghost.pollFirstEntry().getValue();
                return head.getKey();
            }
            small.pollFirstEntry();
            smallBytes -= entry.bytes;
            entry.hits = 0;
            main.put(head.getKey(), entry);
        }
        while (true) {
            var head = main.firstEntry();
            Entry entry = head.getValue();
            if (entry.hits == 0) return head.getKey();
            entry.hits--;
            main.putLast(head.getKey(), entry);
        }
    }
}
