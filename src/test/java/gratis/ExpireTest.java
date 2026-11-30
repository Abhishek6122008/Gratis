package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ExpireTest extends ServerTest {

    @Test
    void expireGivesAKeyATime() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v");
        assertEquals(integer(1), a.call("EXPIRE", "k", "100"));
        assertEquals(integer(100), a.call("TTL", "k"));
        assertEquals(integer(1), a.call("PEXPIRE", "k", "50"));
        Thread.sleep(100);
        assertEquals(NIL, a.call("GET", "k"));
    }

    @Test
    void aMissingKeyIsZero() throws Exception {
        RespClient a = client();
        assertEquals(integer(0), a.call("EXPIRE", "k", "100"));
        assertEquals(integer(0), a.call("PERSIST", "k"));
        assertEquals(integer(-2), a.call("TTL", "k"));
    }

    @Test
    void aTimeAlreadyPastDeletesTheKey() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v");
        assertEquals(integer(1), a.call("EXPIRE", "k", "0"));
        assertEquals(integer(0), a.call("EXISTS", "k"));
        a.call("SET", "k", "v");
        assertEquals(integer(1), a.call("PEXPIRE", "k", "-1"));
        assertEquals(NIL, a.call("GET", "k"));
    }

    @Test
    void persistRemovesTheExpiry() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v", "PX", "100");
        assertEquals(integer(1), a.call("PERSIST", "k"));
        assertEquals(integer(0), a.call("PERSIST", "k"));
        Thread.sleep(200);
        assertEquals(bulk("v"), a.call("GET", "k"));
        assertEquals(integer(-1), a.call("TTL", "k"));
    }

    @Test
    void badArguments() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v");
        assertEquals(NOT_AN_INTEGER, a.call("EXPIRE", "k", "soon"));
        assertEquals("-ERR invalid expire time in 'expire' command\r\n",
                a.call("EXPIRE", "k", "9223372036854775807"));
        assertEquals("-ERR syntax error\r\n", a.call("EXPIRE", "k", "10", "NX"));
        assertEquals(integer(-1), a.call("TTL", "k"));
    }

    @Test
    void onlyStringKeysCanExpire() throws Exception {
        RespClient a = client();
        a.call("RPUSH", "l", "x");
        assertEquals("-ERR only string keys can expire for now\r\n", a.call("EXPIRE", "l", "10"));
    }
}
