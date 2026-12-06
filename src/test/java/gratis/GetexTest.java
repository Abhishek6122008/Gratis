package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** GETEX, EXPIRETIME and PEXPIRETIME, as Redis answers them. */
class GetexTest extends ServerTest {

    private static long number(String reply) {
        return Long.parseLong(reply.substring(1).trim());
    }

    @Test
    void getexReadsAndChangesTheExpiry() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v");
        assertEquals(bulk("v"), a.call("GETEX", "k", "EX", "100"));
        assertEquals(integer(100), a.call("TTL", "k"));
        assertEquals(bulk("v"), a.call("GETEX", "k", "PERSIST"));
        assertEquals(integer(-1), a.call("TTL", "k"));
        assertEquals(bulk("v"), a.call("GETEX", "k")); // no option: just GET
        long inAMinute = System.currentTimeMillis() + 60_000;
        assertEquals(bulk("v"), a.call("GETEX", "k", "PXAT", Long.toString(inAMinute)));
        assertEquals(integer(inAMinute), a.call("PEXPIRETIME", "k"));
        assertEquals(integer(inAMinute / 1000), a.call("EXPIRETIME", "k"));
    }

    @Test
    void getexOnAMissingKeyIsNilAndChangesNothing() throws Exception {
        RespClient a = client();
        assertEquals(NIL, a.call("GETEX", "nope", "EX", "10"));
        assertEquals(integer(0), a.call("EXISTS", "nope"));
    }

    @Test
    void expiretimeOfAMissingKeyOrOneWithoutAnExpiry() throws Exception {
        RespClient a = client();
        assertEquals(integer(-2), a.call("EXPIRETIME", "nope"));
        a.call("SET", "k", "v");
        assertEquals(integer(-1), a.call("PEXPIRETIME", "k"));
        a.call("PEXPIRE", "k", "5000");
        long at = number(a.call("PEXPIRETIME", "k"));
        assertTrue(at > System.currentTimeMillis() && at <= System.currentTimeMillis() + 5000, "PEXPIRETIME " + at);
    }

    @Test
    void badArguments() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v");
        a.call("RPUSH", "l", "x");
        assertEquals("-ERR syntax error\r\n", a.call("GETEX", "k", "SOON", "10"));
        assertEquals("-ERR syntax error\r\n", a.call("GETEX", "k", "EX"));
        assertEquals("-ERR invalid expire time in 'getex' command\r\n", a.call("GETEX", "k", "EX", "0"));
        assertEquals("-WRONGTYPE Operation against a key holding the wrong kind of value\r\n", a.call("GETEX", "l"));
        assertEquals(integer(-1), a.call("TTL", "k"), "a refused GETEX leaves the expiry alone");
    }
}
