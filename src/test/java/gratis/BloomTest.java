package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The filter itself, without a server: sizing, no false negatives, and the measured false-positive rate. */
class BloomTest {

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void sizedByTheTextbookFormulas() {
        Bloom f = new Bloom(0.01, 1000);
        assertEquals(9586, f.bits);   // -1000 ln 0.01 / (ln 2)^2
        assertEquals(7, f.hashes);    // 9.586 ln 2
    }

    @Test
    void neverForgetsAnItem() {
        Bloom f = new Bloom(0.01, 10_000);
        for (int i = 0; i < 10_000; i++) f.add(b("vpa-" + i), 0, b("vpa-" + i).length);
        for (int i = 0; i < 10_000; i++) assertTrue(f.mightContain(b("vpa-" + i), 0, b("vpa-" + i).length), "vpa-" + i);
    }

    // Filled to capacity, the share of never-added items it claims to hold stays near the rate asked for.
    @Test
    void theFalsePositiveRateIsAboutWhatWasAskedFor() {
        for (double p : new double[] {0.01, 0.001}) {
            Bloom f = new Bloom(p, 20_000);
            for (int i = 0; i < 20_000; i++) {
                byte[] item = b("in-" + i);
                f.add(item, 0, item.length);
            }
            int falsePositives = 0, probes = 200_000;
            for (int i = 0; i < probes; i++) {
                byte[] item = b("out-" + i);
                if (f.mightContain(item, 0, item.length)) falsePositives++;
            }
            double rate = (double) falsePositives / probes;
            assertTrue(rate < p * 1.5, "asked for " + p + ", measured " + rate);
        }
    }

    @Test
    void addSaysWhetherTheItemWasNew() {
        Bloom f = new Bloom(0.01, 100);
        assertTrue(f.add(b("x"), 0, 1));
        assertEquals(false, f.add(b("x"), 0, 1));
        assertEquals(1, f.added);
    }
}
