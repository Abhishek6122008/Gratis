package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** WINCR and WCOUNT: counting events by when they happened. */
class WindowTest extends ServerTest {
    static final long T = 1_765_000_000_000L; // some moment, in ms

    private static String t(long offsetMs) {
        return Long.toString(T + offsetMs);
    }

    @Test
    void countsEventsInARangeOfEventTime() throws Exception {
        RespClient a = client();
        assertEquals(integer(1), a.call("WINCR", "sender", t(0)));
        assertEquals(integer(2), a.call("WINCR", "sender", t(1_000)));
        assertEquals(integer(5), a.call("WINCR", "sender", t(60_000), "BY", "3"));
        assertEquals(integer(2), a.call("WCOUNT", "sender", t(0), t(59_999)));
        assertEquals(integer(5), a.call("WCOUNT", "sender", t(0), t(60_000)));
        assertEquals(integer(4), a.call("WCOUNT", "sender", t(1_000), t(60_000)));
        assertEquals(integer(0), a.call("WCOUNT", "sender", t(60_001), t(90_000)));
        assertEquals(integer(0), a.call("WCOUNT", "nobody", t(0), t(60_000)));
    }

    // The point of event time: a payment that arrives an hour late still counts in the minute it happened.
    @Test
    void aLateEventCountsWhenItHappenedNotWhenItArrived() throws Exception {
        RespClient a = client();
        a.call("WINCR", "sender", t(3_600_000));
        a.call("WINCR", "sender", t(10_000)); // arrives last, happened first
        assertEquals(integer(1), a.call("WCOUNT", "sender", t(0), t(60_000)));
        assertEquals(integer(1), a.call("WCOUNT", "sender", t(3_600_000), t(3_600_000)));
    }

    @Test
    void itKeepsOnlyTheRetainedSpanBehindTheNewestEvent() throws Exception {
        RespClient a = client();
        a.call("WINCR", "k", t(0), "RETAIN", "10000");
        a.call("WINCR", "k", t(5_000));
        assertEquals(integer(3), a.call("WINCR", "k", t(10_000))); // t(0) is exactly at the edge: kept
        assertEquals(integer(3), a.call("WINCR", "k", t(12_000))); // t(0) falls out, t(12_000) comes in
        assertEquals(integer(0), a.call("WCOUNT", "k", t(0), t(0)));
        assertEquals("-ERR event is older than the window keeps\r\n", a.call("WINCR", "k", t(1_000)));
        assertEquals(integer(3), a.call("WCOUNT", "k", t(0), t(20_000)));
    }

    @Test
    void theDefaultWindowIs24Hours() throws Exception {
        RespClient a = client();
        a.call("WINCR", "k", t(0));
        a.call("WINCR", "k", t(24 * 3_600_000L));
        assertEquals(integer(2), a.call("WCOUNT", "k", t(0), t(24 * 3_600_000L)));
        a.call("WINCR", "k", t(24 * 3_600_000L + 1));
        assertEquals(integer(0), a.call("WCOUNT", "k", t(0), t(0)));
    }

    @Test
    void aWindowIsItsOwnType() throws Exception {
        RespClient a = client();
        a.call("WINCR", "w", t(0));
        a.call("SET", "s", "v");
        assertEquals("+window\r\n", a.call("TYPE", "w"));
        String wrongType = "-WRONGTYPE Operation against a key holding the wrong kind of value\r\n";
        assertEquals(wrongType, a.call("WINCR", "s", t(0)));
        assertEquals(wrongType, a.call("WCOUNT", "s", t(0), t(1)));
    }

    @Test
    void badArguments() throws Exception {
        RespClient a = client();
        assertEquals(NOT_AN_INTEGER, a.call("WINCR", "k", "now"));
        assertEquals("-ERR syntax error\r\n", a.call("WINCR", "k", t(0), "BY"));
        assertEquals("-ERR syntax error\r\n", a.call("WINCR", "k", t(0), "SOON", "1"));
        assertEquals("-ERR BY must be positive\r\n", a.call("WINCR", "k", t(0), "BY", "0"));
        assertEquals("-ERR event time must not be negative\r\n", a.call("WINCR", "k", "-1"));
        assertEquals("-ERR wrong number of arguments for 'wcount' command\r\n", a.call("WCOUNT", "k", t(0)));
        assertEquals(integer(0), a.call("EXISTS", "k"));
    }

    @Test
    void theKeyCommandsSeeWindows() throws Exception {
        RespClient a = client();
        a.call("WINCR", "velocity:alice", t(0));
        assertEquals(integer(1), a.call("EXISTS", "velocity:alice"));
        assertEquals(integer(1), a.call("DBSIZE"));
        assertEquals(array(bulk("velocity:alice")), a.call("KEYS", "velocity:*"));
        assertEquals(integer(1), a.call("DEL", "velocity:alice"));
        assertEquals(integer(0), a.call("WCOUNT", "velocity:alice", t(0), t(0)));
        assertEquals(integer(0), a.call("DBSIZE"));
    }
}
