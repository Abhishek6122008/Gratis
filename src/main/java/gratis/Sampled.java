package gratis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.ThreadLocalRandom;

/** One dense sample pool per shard. Swap the tail into a removed slot to avoid scanning sparse hash tables. */
final class Sampled extends Eviction {
    private final ReuseModel model;
    private final int samples;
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

    Sampled(long limit, boolean learned) {
        super(limit);
        model = learned ? new ReuseModel() : null;
        samples = learned ? 16 : 5;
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
        if (model != null) {
            model.observe(key, clock);
            if (clock % 8 == 0) {
                Slot candidate = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                model.sample(candidate.key, clock, ReuseModel.History.bucket(clock - candidate.last));
            }
        }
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
        Slot victim = null;
        double longest = -1;
        int n = pool.size();
        for (int i = 0; i < Math.min(n, samples); i++) {
            Slot sample = pool.get(n <= samples ? i : ThreadLocalRandom.current().nextInt(n));
            double distance = model == null ? 0 : model.predict(ReuseModel.History.bucket(clock - sample.last), 1);
            if (distance > longest || (distance == longest && sample.last < victim.last)) {
                longest = distance;
                victim = sample;
            }
        }
        evicted++;
        return victim.key;
    }
}
