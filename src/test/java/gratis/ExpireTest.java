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
    void keysOfEveryTypeCanExpire() throws Exception {
        RespClient a = client();
        a.call("RPUSH", "l", "x");
        a.call("XADD", "x", "1-1", "f", "v");
        a.call("WINCR", "w", "1000");
        a.call("BF.ADD", "b", "item");
        for (String k : new String[] {"l", "x", "w", "b"}) assertEquals(integer(1), a.call("PEXPIRE", k, "300"));
        assertEquals(integer(4), a.call("DBSIZE"));
        Thread.sleep(600);
        assertEquals(integer(0), a.call("DBSIZE")); // freed by the sweep, without being read
        assertEquals(integer(0), a.call("LLEN", "l"));
        assertEquals(integer(0), a.call("BF.EXISTS", "b", "item"));
    }

    @Test
    void anExpiredListIsGoneWhenReadEvenBeforeTheSweep() throws Exception {
        RespClient a = client();
        a.call("RPUSH", "l", "x", "y");
        assertEquals(integer(1), a.call("PEXPIRE", "l", "200"));
        org.junit.jupiter.api.Assertions.assertTrue(Long.parseLong(a.call("PTTL", "l").substring(1).trim()) > 0);
        Thread.sleep(400);
        assertEquals(NIL, a.call("LPOP", "l"));
        assertEquals("+none\r\n", a.call("TYPE", "l"));
    }

    // As in Redis: a list that empties is deleted, and its expiry with it.
    @Test
    void aListThatEmptiesLosesItsExpiry() throws Exception {
        RespClient a = client();
        a.call("RPUSH", "l", "x");
        a.call("PEXPIRE", "l", "300");
        a.call("LPOP", "l");
        a.call("RPUSH", "l", "y");
        assertEquals(integer(-1), a.call("TTL", "l"));
        Thread.sleep(500);
        assertEquals(integer(1), a.call("LLEN", "l"));
    }

    @Test
    void persistAndAPastTimeWorkOnEveryType() throws Exception {
        RespClient a = client();
        a.call("RPUSH", "l", "x");
        a.call("EXPIRE", "l", "100");
        assertEquals(integer(1), a.call("PERSIST", "l"));
        assertEquals(integer(-1), a.call("TTL", "l"));
        assertEquals(integer(1), a.call("EXPIRE", "l", "0"));
        assertEquals(integer(0), a.call("EXISTS", "l"));
    }

    // Nobody reads these keys again, so only the background sweep can free them.
    @Test
    void expiredKeysAreFreedWithoutBeingRead() throws Exception {
        RespClient a = client();
        // 1 s to live, not 50 ms: on a slow CI runner the 200 SETs alone took longer than 50 ms, so the sweep had
        // freed some before the first DBSIZE and the test failed for the wrong reason.
        for (int i = 0; i < 200; i++) a.call("SET", "claim:" + i, "1", "PX", "1000");
        a.call("SET", "kept", "v", "EX", "100");
        a.call("SET", "k", "v");
        a.call("PEXPIRE", "k", "1000");
        assertEquals(integer(202), a.call("DBSIZE"));
        Thread.sleep(1500);
        assertEquals(integer(1), a.call("DBSIZE"));
        assertEquals(bulk("v"), a.call("GET", "kept"));
    }

    @Test
    void aKeySetAgainWithoutAnExpiryIsNotFreed() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v", "PX", "50");
        a.call("SET", "k", "w");
        a.call("SET", "p", "v", "PX", "50");
        a.call("PERSIST", "p");
        Thread.sleep(200);
        assertEquals(integer(2), a.call("DBSIZE"));
        assertEquals(bulk("w"), a.call("GET", "k"));
    }
}
