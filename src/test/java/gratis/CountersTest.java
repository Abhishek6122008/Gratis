package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** INCR, DECR, INCRBY and DECRBY, as Redis answers them. */
class CountersTest extends ServerTest {
    static final String OVERFLOW = "-ERR increment or decrement would overflow\r\n";

    @Test
    void stepUpAndDown() throws Exception {
        RespClient a = client();
        assertEquals(integer(1), a.call("INCR", "n"));
        assertEquals(integer(11), a.call("INCRBY", "n", "10"));
        assertEquals(integer(10), a.call("DECR", "n"));
        assertEquals(integer(-5), a.call("DECRBY", "n", "15"));
        assertEquals(integer(-7), a.call("INCRBY", "n", "-2"));
        assertEquals(bulk("-7"), a.call("GET", "n"));
        assertEquals(integer(-1), a.call("DECR", "fresh"));
    }

    @Test
    void anExpiryIsKept() throws Exception {
        RespClient a = client();
        a.call("SET", "n", "1", "EX", "100");
        a.call("INCRBY", "n", "4");
        assertEquals(integer(100), a.call("TTL", "n"));
    }

    @Test
    void overflowIsAnErrorAndLeavesTheValue() throws Exception {
        RespClient a = client();
        a.call("SET", "n", Long.toString(Long.MAX_VALUE));
        assertEquals(OVERFLOW, a.call("INCR", "n"));
        assertEquals(integer(Long.MAX_VALUE), a.call("INCRBY", "m", Long.toString(Long.MAX_VALUE)));
        assertEquals(OVERFLOW, a.call("INCRBY", "m", "1"));
        a.call("SET", "low", Long.toString(Long.MIN_VALUE));
        assertEquals(OVERFLOW, a.call("DECR", "low"));
        assertEquals(bulk(Long.toString(Long.MAX_VALUE)), a.call("GET", "n"));
    }

    @Test
    void notANumberOrNotAStringIsAnError() throws Exception {
        RespClient a = client();
        a.call("SET", "word", "hello");
        assertEquals(NOT_AN_INTEGER, a.call("INCR", "word"));
        assertEquals(NOT_AN_INTEGER, a.call("INCRBY", "n", "lots"));
        a.call("RPUSH", "list", "x");
        assertEquals("-WRONGTYPE Operation against a key holding the wrong kind of value\r\n", a.call("INCR", "list"));
        assertEquals("-ERR wrong number of arguments for 'incrby' command\r\n", a.call("INCRBY", "n"));
        assertEquals("-ERR wrong number of arguments for 'incr' command\r\n", a.call("INCR", "n", "2"));
    }
}
