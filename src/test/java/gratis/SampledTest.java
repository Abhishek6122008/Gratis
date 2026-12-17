package gratis;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SampledTest {
    @Test void learnPastTwoRefreshesWithBorrowedKeysAndDeletes() {
        Eviction cache = Eviction.Policy.parse("learned").create(100);
        Key view = new Key();
        byte[] bytes = new byte[1];
        for (int i = 0; i < 5000; i++) {
            bytes[0] = (byte) (i % 40);
            cache.record(view.set(bytes, 0, 1), 5);
            if (cache.used > cache.limit) cache.remove(cache.victim());
            assertTrue(cache.used <= cache.limit);
        }
        assertTrue(cache.evicted > 0);
        for (int i = 0; i < 40; i++) {
            bytes[0] = (byte) i;
            cache.remove(view.set(bytes, 0, 1));
        }
        assertEquals(0, cache.used);
    }
}
