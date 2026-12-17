package gratis;

/** Owned by one shard. The caller removes the selected victim before the next access. */
abstract class Eviction {
    enum Policy {
        LRU, S3FIFO, LEARNED;

        static Policy parse(String name) {
            return valueOf(name.toUpperCase(java.util.Locale.ROOT));
        }

        Eviction create(long limit) {
            return this == S3FIFO ? new S3Fifo(limit) : new Sampled(limit, this == LEARNED);
        }
    }

    final long limit;
    long used;
    long evicted;

    Eviction(long limit) { this.limit = limit; }

    abstract void record(Key key, long bytes);
    abstract void remove(Key key);
    abstract Key victim();
}
