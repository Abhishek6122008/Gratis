package gratis;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Chronological holdout with no training labels crossing the split. */
public class Reuse {
    public static void main(String[] args) throws Exception {
        List<Trace.Read> reads;
        try (var lines = Files.lines(Path.of(args[0]))) {
            reads = lines.limit(100000).map(Trace::parse).filter(Objects::nonNull).toList();
        }
        for (int seed = 1; seed <= 5; seed++) run(reads, seed);
    }

    static void run(List<Trace.Read> reads, int seed) {
        int split = reads.size() * 7 / 10, horizon = ReuseModel.HORIZON;
        var keys = new ArrayList<Key>();
        var history = new HashMap<Key, ReuseModel.History>();
        var random = new Random(seed);
        var model = new ReuseModel();
        double one = 0, five = 0;
        int tests = 0;
        for (int i = 0; i < reads.size() - horizon; i++) {
            var read = reads.get(i);
            if (!history.containsKey(read.key())) {
                keys.add(read.key());
                history.put(read.key(), new ReuseModel.History(i));
            }
            history.get(read.key()).touch(i, read.bytes());
            if (i == split) model.refresh();
            if (i % 8 != 0 || (i < split && i + horizon >= split)) continue;
            Key key = keys.get(random.nextInt(keys.size()));
            int features = history.get(key).features(i);
            int distance = 1;
            while (distance < horizon && !reads.get(i + distance).key().equals(key)) distance++;
            if (i < split) model.train(features, distance);
            else {
                tests++;
                one += Math.pow(model.predict(features, 1) - distance, 2);
                five += Math.pow(model.predict(features, 5) - distance, 2);
            }
        }
        System.out.printf(Locale.ROOT, "seed=%d n=%d recency=%.2f five=%.2f%n",
                seed, tests, Math.sqrt(one / tests), Math.sqrt(five / tests));
    }
}
