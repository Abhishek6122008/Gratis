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

    // --- Dump and load (BF.SCANDUMP / BF.LOADCHUNK) -------------------------------------------------------------
    // Chunk 0 is a header: magic, error rate, capacity, bits, hashes, items added. Chunks 1.. are the bit array, at
    // most CHUNK_WORDS longs each, big-endian. The format is Gratis's own, not RedisBloom's: a dump loads into Gratis.

    static final int CHUNK_WORDS = 128 * 1024; // 1 MiB of bits per chunk
    private static final int MAGIC = 0x47424631; // "GBF1"
    static final int HEADER_BYTES = 4 + 8 + 8 + 8 + 4 + 8;

    private Bloom(double errorRate, long capacity, long bits, int hashes, long added) {
        this.errorRate = errorRate;
        this.capacity = capacity;
        this.bits = bits;
        this.hashes = hashes;
        this.added = added;
        this.words = new long[(int) ((bits + 63) / 64)];
    }

    /** How many chunks a dump has, the header included. */
    int chunks() {
        return 1 + (words.length + CHUNK_WORDS - 1) / CHUNK_WORDS;
    }

    byte[] chunk(int i) {
        java.nio.ByteBuffer out;
        if (i == 0) {
            out = java.nio.ByteBuffer.allocate(HEADER_BYTES);
            out.putInt(MAGIC).putDouble(errorRate).putLong(capacity).putLong(bits).putInt(hashes).putLong(added);
        } else {
            int from = (i - 1) * CHUNK_WORDS, to = Math.min(words.length, from + CHUNK_WORDS);
            out = java.nio.ByteBuffer.allocate((to - from) * 8);
            for (int w = from; w < to; w++) out.putLong(words[w]);
        }
        return out.array();
    }

    /** A filter from a dump's header, with no bits set yet; null if the header isn't one. */
    static Bloom fromHeader(byte[] header) {
        if (header.length != HEADER_BYTES) return null;
        java.nio.ByteBuffer in = java.nio.ByteBuffer.wrap(header);
        if (in.getInt() != MAGIC) return null;
        double rate = in.getDouble();
        long capacity = in.getLong(), bits = in.getLong();
        int hashes = in.getInt();
        long added = in.getLong();
        if (!(rate > 0 && rate < 1) || capacity <= 0 || bits < 64 || bits > (long) Integer.MAX_VALUE * 64 || hashes < 1
                || hashes > 64 || added < 0) {
            return null;
        }
        return new Bloom(rate, capacity, bits, hashes, added);
    }

    /** Writes bit-array chunk {@code i} (1 or more) from a dump; false if it doesn't fit this filter. */
    boolean load(int i, byte[] data) {
        int from = (i - 1) * CHUNK_WORDS;
        if (i < 1 || from >= words.length || data.length % 8 != 0) return false;
        int count = data.length / 8;
        if (count != Math.min(CHUNK_WORDS, words.length - from)) return false;
        java.nio.ByteBuffer in = java.nio.ByteBuffer.wrap(data);
        for (int w = 0; w < count; w++) words[from + w] = in.getLong();
        return true;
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
