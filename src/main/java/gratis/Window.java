package gratis;

import java.util.Map;
import java.util.TreeMap;

/**
 * A windowed counter: how many events happened at each millisecond, by event time rather than arrival time. Offline
 * payments arrive late, so counting them when they arrive would smear a burst into a trickle; here a late event lands
 * where it happened. The window keeps {@link #retain} ms behind the newest event it has seen and forgets the rest, so
 * a key's memory is bounded however long it lives. An event already older than that is refused, not silently dropped.
 */
final class Window implements Counter {
    static final long DEFAULT_RETAIN = 24 * 60 * 60 * 1000L;

    long retain = DEFAULT_RETAIN;
    long total;
    private long newest = Long.MIN_VALUE;
    private final TreeMap<Long, Long> counts = new TreeMap<>();

    /** Adds n events at time at, then forgets what fell out of the window. False if at is already outside it. */
    boolean add(long at, long n) {
        if (newest != Long.MIN_VALUE && at < newest - retain) return false;
        counts.merge(at, n, Long::sum);
        total += n;
        if (at > newest) newest = at;
        long cutoff = newest - retain;
        while (!counts.isEmpty() && counts.firstKey() < cutoff) total -= counts.pollFirstEntry().getValue();
        return true;
    }

    public long weight() { return 32L * counts.size(); }

    /** Events that happened in [from, to], both ends included. */
    long count(long from, long to) {
        if (from > to) return 0;
        long sum = 0;
        for (Map.Entry<Long, Long> e : counts.subMap(from, true, to, true).entrySet()) sum += e.getValue();
        return sum;
    }
}
