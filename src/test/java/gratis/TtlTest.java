package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TtlTest extends ServerTest {

    @Test
    void aMissingKeyIsMinusTwo() throws Exception {
        RespClient a = client();
        assertEquals(integer(-2), a.call("TTL", "k"));
        assertEquals(integer(-2), a.call("PTTL", "k"));
    }

    @Test
    void aKeyWithoutAnExpiryIsMinusOne() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v");
        a.call("RPUSH", "l", "x");
        assertEquals(integer(-1), a.call("TTL", "k"));
        assertEquals(integer(-1), a.call("PTTL", "l"));
    }

    @Test
    void aKeyWithAnExpiryCountsDown() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v", "EX", "100");
        assertEquals(integer(100), a.call("TTL", "k"));
        long ms = Long.parseLong(a.call("PTTL", "k").substring(1).trim());
        assertTrue(ms > 99_000 && ms <= 100_000, "PTTL was " + ms);
    }

    @Test
    void anExpiredKeyIsMissing() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v", "PX", "50");
        Thread.sleep(100);
        assertEquals(integer(-2), a.call("TTL", "k"));
    }

    @Test
    void setWithoutAnExpiryClearsIt() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v", "EX", "100");
        a.call("SET", "k", "w");
        assertEquals(integer(-1), a.call("TTL", "k"));
    }
}
