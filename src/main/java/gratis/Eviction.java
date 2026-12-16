package gratis;

/** Owned by one shard. The caller removes the selected victim before the next access. */
abstract class Eviction {
    final long limit;
    long used;
    long evicted;

    Eviction(long limit) { this.limit = limit; }

    abstract void record(Key key, long bytes);
    abstract void remove(Key key);
    abstract Key victim();
}
