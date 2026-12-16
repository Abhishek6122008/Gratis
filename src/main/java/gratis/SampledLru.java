package gratis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.ThreadLocalRandom;

/** One dense sample pool per shard. Swap the tail into a removed slot to avoid scanning sparse hash tables. */
final class SampledLru {
    private static final int SAMPLES = 5;
    private static final class Slot {
        final Key key;
        int index;
        long bytes;
        long last;

        Slot(Key key, int index) {
            this.key = key.copy();
            this.index = index;
        }
    }

    private final HashMap<Key, Slot> index = new HashMap<>();
    private final ArrayList<Slot> pool = new ArrayList<>();
    private long clock;
    final long limit;
    long used;
    long evicted;

    SampledLru(long limit) {
        this.limit = limit;
    }

    void record(Key key, long bytes) {
        if (bytes == 0) {
            remove(key);
            return;
        }
        Slot slot = index.get(key);
        if (slot == null) {
            slot = new Slot(key, pool.size());
            pool.add(slot);
            index.put(slot.key, slot);
        }
        used += bytes - slot.bytes;
        slot.bytes = bytes;
        slot.last = ++clock;
    }

    void remove(Key key) {
        Slot slot = index.remove(key);
        if (slot == null) return;
        used -= slot.bytes;
        Slot tail = pool.removeLast();
        if (tail != slot) {
            pool.set(slot.index, tail);
            tail.index = slot.index;
        }
    }

    Key victim() {
        Slot oldest = null;
        int n = pool.size();
        for (int i = 0; i < Math.min(n, SAMPLES); i++) {
            Slot sample = pool.get(n <= SAMPLES ? i : ThreadLocalRandom.current().nextInt(n));
            if (oldest == null || sample.last < oldest.last) oldest = sample;
        }
        evicted++;
        return oldest.key;
    }
}
