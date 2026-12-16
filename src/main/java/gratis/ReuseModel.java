package gratis;

import java.util.ArrayDeque;
import java.util.HashMap;

/** Estimate capped next-access distance from a random resident's current state. */
final class ReuseModel {
    static final int HORIZON = 1024;
    static final class History {
        final long born;
        long last, gap, count, size;

        History(long now) { born = now; }

        void touch(long now, long bytes) {
            gap = count == 0 ? 0 : now - last;
            last = now;
            count++;
            size = bytes;
        }

        int features(long now) {
            return bucket(now - last) | bucket(count) << 4 | bucket(now - born) << 8
                    | bucket(size) << 12 | bucket(gap) << 16;
        }

        private static int bucket(long value) {
            return Math.min(15, 64 - Long.numberOfLeadingZeros(value));
        }
    }

    private static final class Sample {
        final Key key;
        final long time;
        final int features;
        long distance;

        Sample(Key key, long time, int features) {
            this.key = key.copy();
            this.time = time;
            this.features = features;
        }
    }
    private final ArrayDeque<Sample> pending = new ArrayDeque<>();
    private final HashMap<Key, ArrayDeque<Sample>> byKey = new HashMap<>();
    private final long[] sums = new long[80], counts = new long[80];
    private final double[] means = new double[80];
    private int labels;

    void sample(Key key, long now, int features) {
        var sample = new Sample(key, now, features);
        pending.add(sample);
        byKey.computeIfAbsent(sample.key, k -> new ArrayDeque<>()).add(sample);
    }

    // Delay publication until the whole cohort has had the same observation window.

    void observe(Key key, long now) {
        var waiting = byKey.remove(key);
        if (waiting != null) {
            for (Sample sample : waiting) sample.distance = Math.min(HORIZON, now - sample.time);
        }
        while (!pending.isEmpty() && now - pending.peek().time >= HORIZON) {
            Sample sample = pending.remove();
            long distance = sample.distance;
            if (distance == 0) {
                var queue = byKey.get(sample.key);
                queue.remove();
                if (queue.isEmpty()) byKey.remove(sample.key);
            }
            train(sample.features, distance == 0 ? HORIZON : distance);
        }
    }

    void train(int features, long distance) {
        for (int i = 0; i < 5; i++) {
            int slot = 16 * i + ((features >> (4 * i)) & 15);
            sums[slot] += distance;
            counts[slot]++;
        }
        if (++labels % 128 == 0) refresh();
    }

    void refresh() {
        for (int i = 0; i < means.length; i++)
            means[i] = (sums[i] + 4.0 * HORIZON) / (counts[i] + 4);
    }

    double predict(int features, int dimensions) {
        double total = 0;
        for (int i = 0; i < dimensions; i++) total += means[16 * i + ((features >> (4 * i)) & 15)];
        return total / dimensions;
    }
}
