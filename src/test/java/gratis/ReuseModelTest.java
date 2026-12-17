package gratis;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReuseModelTest {
    @Test void firstReuseWinsAndLabelsWaitForTheHorizon() {
        var model = new ReuseModel();
        var a = Key.of("a");
        var b = Key.of("b");
        model.sample(a, 0, 1);
        model.sample(b, 8, 2);
        model.observe(a, 10);
        model.observe(a, 50);
        model.refresh();
        assertEquals(1024, model.predict(1, 1));
        model.observe(a, 1032);
        model.refresh();
        assertEquals((4096 + 10) / 5.0, model.predict(1, 1));
        assertEquals(1024, model.predict(2, 1));
    }

    @Test void periodicUpdateAndLogBuckets() {
        var h = new ReuseModel.History(1);
        h.touch(1, 8);
        h.touch(3, 16);
        assertEquals(0x25221, h.features(4));
        var model = new ReuseModel();
        for (int i = 0; i < 128; i++) model.train(h.features(4), 34);
        assertEquals(64, model.predict(h.features(4), 5));
    }
}
