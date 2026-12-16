package gratis;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RingTest extends ServerTest {
    @Test void alignedBoundariesLateEventsAndLongJumps() throws Exception {
        var c = client();
        assertEquals(integer(1), c.call("WINCR", "w", "100", "10", "AT", "9"));
        assertEquals(integer(3), c.call("WINCR", "w", "100", "10", "BY", "2", "AT", "99"));
        assertEquals(integer(3), c.call("WINCR", "w", "100", "10", "AT", "100"));
        assertEquals(integer(4), c.call("WINCR", "w", "100", "10", "AT", "10"));
        assertEquals(integer(1), c.call("WCOUNT", "w", "AT", "10"));
        assertEquals(integer(4), c.call("WCOUNT", "w", "AT", "109"));
        assertEquals(integer(3), c.call("WCOUNT", "w", "AT", "110"));
        assertTrue(c.call("WINCR", "w", "100", "10", "AT", "9").startsWith("-ERR"));
        assertEquals(integer(1), c.call("WINCR", "w", "100", "10", "AT", "99999"));
        assertEquals(integer(0), c.call("WCOUNT", "w", "AT", "99"));
    }

    @Test void configurationAndModeAreFixedUntilDeletion() throws Exception {
        var c = client();
        assertTrue(c.call("WINCR", "w", "10", "3").startsWith("-ERR"));
        assertEquals(integer(0), c.call("EXISTS", "w"));
        assertEquals(integer(1), c.call("WINCR", "w", "60000", "60"));
        assertEquals(integer(1), c.call("WCOUNT", "w"));
        assertTrue(c.call("WINCR", "w", "60000", "30").startsWith("-ERR"));
        assertTrue(c.call("WINCR", "w", "1").startsWith("-WRONGTYPE"));
        assertTrue(c.call("WCOUNT", "w", "0", "9").startsWith("-WRONGTYPE"));
        c.call("DEL", "w");
        assertEquals(integer(1), c.call("WINCR", "w", "1"));
        assertTrue(c.call("WINCR", "w", "100", "10").startsWith("-WRONGTYPE"));
    }
}
