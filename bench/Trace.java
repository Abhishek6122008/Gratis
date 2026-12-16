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

    static int replay(List<Read> reads, long limit, boolean fifo) {
        Eviction cache = fifo ? new S3Fifo(limit) : new SampledLru(limit);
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
        boolean fifo = args.length > 1 && args[1].equals("s3fifo");
        if (parse("0,a,1,1,1,set,0") != null || parse("0,a,1,0,1,get,0") != null
                || replay(fixture, 65, fifo) != 0 || replay(fixture, 66, fifo) != 1 || replay(fixture, 132, fifo) != 2)
            throw new AssertionError("read projection or cache-aside accounting");
        List<Read> reads;
        try (var lines = Files.lines(Path.of(args[0]))) {
            reads = lines.limit(100000).map(Trace::parse).filter(java.util.Objects::nonNull).toList();
        }
        if (reads.isEmpty()) throw new IllegalArgumentException("empty sample");
        System.out.println("KiB,reads,medianHits,minHits,maxHits");
        for (int kib = 32; kib <= 2048; kib *= 2) {
            int[] hits = new int[5];
            for (int i = 0; i < hits.length; i++) hits[i] = replay(reads, kib * 1024L, fifo);
            java.util.Arrays.sort(hits);
            System.out.printf("%d,%d,%d,%d,%d%n", kib, reads.size(), hits[2], hits[0], hits[4]);
        }
    }
}
