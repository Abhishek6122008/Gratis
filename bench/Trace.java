package gratis;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

/** Replay a read-only projection against the same eviction code as Shard. */
public class Trace {
    record Read(Key key, long bytes) {}

    static Read parse(String line) {
        String[] fields = line.split(",", -1);
        if (fields.length != 7) throw new IllegalArgumentException("expected seven trace fields");
        if (!fields[5].equals("get") && !fields[5].equals("gets")) return null;
        long size = Long.parseLong(fields[3]);
        if (size <= 0) return null;
        Key key = Key.of(fields[1]);
        return new Read(key, 64L + key.length() + size);
    }

    static int replay(List<Read> reads, long limit, Eviction.Policy policy) {
        Eviction cache = policy.create(limit);
        var resident = new HashSet<Key>();
        int hits = 0;
        for (Read read : reads) {
            if (!resident.add(read.key)) hits++;
            cache.record(read.key, read.bytes);
            while (cache.used > limit) {
                Key victim = cache.victim();
                if (!resident.remove(victim)) throw new IllegalStateException("missing victim");
                cache.remove(victim);
            }
        }
        return hits;
    }

    public static void main(String[] args) throws Exception {
        var a = parse("0,a,1,1,1,get,0");
        var b = parse("0,b,1,1,1,gets,0");
        var fixture = List.of(a, a, b, a);
        var policy = Eviction.Policy.parse(args[1]);
        if (parse("0,a,1,1,1,set,0") != null || parse("0,a,1,0,1,get,0") != null
                || replay(fixture, 65, policy) != 0 || replay(fixture, 66, policy) != 1 || replay(fixture, 132, policy) != 2)
            throw new AssertionError("read projection or cache-aside accounting");
        List<Read> reads;
        try (var lines = Files.lines(Path.of(args[0]))) {
            reads = lines.limit(100000).map(Trace::parse).filter(java.util.Objects::nonNull).toList();
        }
        if (reads.isEmpty()) throw new IllegalArgumentException("empty sample");
        System.out.println("KiB,reads,medianHits,minHits,maxHits,medianReadsPerSec,minRate,maxRate");
        for (int i = 0; i < 5; i++) replay(reads, 262144, policy);
        for (int kib = 32; kib <= 2048; kib *= 2) {
            int[] hits = new int[5];
            long[] rates = new long[5];
            for (int i = 0; i < hits.length; i++) {
                long start = System.nanoTime();
                hits[i] = replay(reads, kib * 1024L, policy);
                rates[i] = reads.size() * 1_000_000_000L / (System.nanoTime() - start);
            }
            java.util.Arrays.sort(hits);
            java.util.Arrays.sort(rates);
            System.out.printf("%d,%d,%d,%d,%d,%d,%d,%d%n", kib, reads.size(), hits[2], hits[0], hits[4],
                    rates[2], rates[0], rates[4]);
        }
    }
}
