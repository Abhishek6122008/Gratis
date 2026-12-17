package gratis;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class S3FifoTest {
    private final S3Fifo cache = new S3Fifo(100);
    private final Key a = Key.of("a"), b = Key.of("b"), c = Key.of("c");

    private void eject(Key expected) {
        Key victim = cache.victim();
        assertEquals(expected, victim);
        cache.remove(victim);
    }

    @Test void promoteAfterTwoHitsAndRotateMainOnReuse() {
        for (int i = 0; i < 3; i++) cache.record(a, 50);
        cache.record(b, 51);
        eject(b);
        cache.record(a, 50);
        cache.record(b, 51); // ghost hit enters main directly
        eject(b); // a gets another chance
        assertEquals(50, cache.used);
        assertEquals(2, cache.evicted);
        cache.record(a, 101);
        eject(a);
        assertEquals(0, cache.used);
    }

    @Test void boundGhostByOldWeightsAndForgetDeletedEntries() {
        cache.record(a, 60);
        cache.record(b, 60);
        eject(a);
        cache.record(c, 60);
        eject(b); // ghost can no longer hold a
        cache.record(c, 0);
        cache.record(a, 60);
        cache.record(a, 55);
        cache.record(c, 50);
        eject(a); // one hit is not enough
        assertEquals(50, cache.used);
    }
}
