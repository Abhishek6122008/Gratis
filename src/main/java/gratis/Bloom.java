package gratis;

/**
 * A Bloom filter: a set that can say "definitely not in it" or "probably in it", in a fixed number of bits. Sized
 * from the expected item count n and the false-positive rate p wanted: m = -n ln p / (ln 2)^2 bits and
 * k = (m / n) ln 2 hash functions, the textbook optimum. Once more than n items are added, the false-positive rate
 * climbs past p; this filter doesn't grow to stop that.
 *
 * The k bit positions come from two 64-bit hashes of the item (Kirsch and Mitzenmacher: h1 + i * h2), which is as
 * good as k independent hashes for a Bloom filter and needs only one pass over the item.
 */
final class Bloom {
    final double errorRate;
    final long capacity;
    final long bits;
    final int hashes;
    private final long[] words;
    long added;

    Bloom(double errorRate, long capacity) {
        this.errorRate = errorRate;
        this.capacity = capacity;
        double ln2 = Math.log(2);
        this.bits = Math.max(64, (long) Math.ceil(-capacity * Math.log(errorRate) / (ln2 * ln2)));
        this.hashes = Math.max(1, (int) Math.round((double) bits / capacity * ln2));
        this.words = new long[(int) ((bits + 63) / 64)];
    }

    /** Adds the item; true if it was (definitely) not there before. */
    boolean add(byte[] item, int offset, int length) {
        long h1 = hash(item, offset, length, 0x9E3779B97F4A7C15L);
        long h2 = hash(item, offset, length, 0xC2B2AE3D27D4EB4FL) | 1;
        boolean changed = false;
        for (int i = 0; i < hashes; i++) {
            long bit = Long.remainderUnsigned(h1 + i * h2, bits);
            long mask = 1L << (bit & 63);
            int word = (int) (bit >>> 6);
            if ((words[word] & mask) == 0) {
                words[word] |= mask;
                changed = true;
            }
        }
        if (changed) added++;
        return changed;
    }

    /** False means the item was never added; true means it probably was. */
    boolean mightContain(byte[] item, int offset, int length) {
        long h1 = hash(item, offset, length, 0x9E3779B97F4A7C15L);
        long h2 = hash(item, offset, length, 0xC2B2AE3D27D4EB4FL) | 1;
        for (int i = 0; i < hashes; i++) {
            long bit = Long.remainderUnsigned(h1 + i * h2, bits);
            if ((words[(int) (bit >>> 6)] & (1L << (bit & 63))) == 0) return false;
        }
        return true;
    }

    long sizeInBytes() {
        return words.length * 8L;
    }

    // FNV-1a over the bytes from a seeded start, then the SplitMix64 finalizer so every input bit reaches every
    // output bit; two seeds give the two hashes double hashing needs.
    private static long hash(byte[] a, int offset, int length, long seed) {
        long h = seed ^ 0xCBF29CE484222325L;
        for (int i = offset; i < offset + length; i++) {
            h ^= a[i] & 0xff;
            h *= 0x100000001B3L;
        }
        h ^= length;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }
}
