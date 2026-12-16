package gratis;

/** Each slot stores its absolute epoch so a jump over many rotations needs no clearing loop. */
final class Ring implements Counter {
    private final long width;
    private final long[] epochs, counts;
    private long newest = -1;

    Ring(long window, int buckets) {
        if (buckets < 1 || buckets > 65536 || window <= 0 || window % buckets != 0)
            throw new IllegalArgumentException("window must divide evenly into 1..65536 buckets");
        width = window / buckets;
        epochs = new long[buckets];
        counts = new long[buckets];
    }

    public long weight() { return 16L * counts.length; }

    boolean matches(long window, int buckets) {
        return counts.length == buckets && width * buckets == window;
    }

    long add(long at, long by) {
        long epoch = at / width;
        if (epoch <= newest - counts.length) throw new IllegalArgumentException("event is older than the window keeps");
        int i = (int) (epoch % counts.length);
        long previous = epochs[i] == epoch ? counts[i] : 0;
        long end = Math.max(newest, epoch);
        long total = Math.addExact(sum(end), by);
        counts[i] = previous + by;
        epochs[i] = epoch;
        newest = end;
        return total;
    }

    long count(long at) { return sum(at / width); }

    private long sum(long end) {
        long lower = Math.max(end, newest) - counts.length;
        long total = 0;
        for (int i = 0; i < counts.length; i++) {
            if (epochs[i] > lower && epochs[i] <= end) total += counts[i];
        }
        return total;
    }
}
