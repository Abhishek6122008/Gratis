package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** SADD, SREM, SCARD, SMEMBERS, SISMEMBER and SMISMEMBER, as Redis answers them. */
class SetsTest extends ServerTest {

    @Test
    void addCountAndList() throws Exception {
        RespClient a = client();
        assertEquals(integer(2), a.call("SADD", "s", "x", "y"));
        assertEquals(integer(1), a.call("SADD", "s", "y", "z")); // y was already there
        assertEquals(integer(3), a.call("SCARD", "s"));
        assertEquals("*3\r\n$1\r\nx\r\n$1\r\ny\r\n$1\r\nz\r\n", a.call("SMEMBERS", "s"));
        assertEquals(integer(1), a.call("SISMEMBER", "s", "y"));
        assertEquals(integer(0), a.call("SISMEMBER", "s", "w"));
        assertEquals("*2\r\n:1\r\n:0\r\n", a.call("SMISMEMBER", "s", "x", "w"));
        assertEquals("+set\r\n", a.call("TYPE", "s"));
    }

    @Test
    void aMissingSetIsEmpty() throws Exception {
        RespClient a = client();
        assertEquals(integer(0), a.call("SCARD", "nope"));
        assertEquals("*0\r\n", a.call("SMEMBERS", "nope"));
        assertEquals(integer(0), a.call("SISMEMBER", "nope", "x"));
        assertEquals(integer(0), a.call("SREM", "nope", "x"));
        assertEquals(integer(0), a.call("EXISTS", "nope"));
    }

    // A set that empties is deleted, and its expiry with it: a new set under the name starts without one.
    @Test
    void removingTheLastMemberDeletesTheSet() throws Exception {
        RespClient a = client();
        a.call("SADD", "s", "x", "y");
        a.call("EXPIRE", "s", "100");
        assertEquals(integer(1), a.call("SREM", "s", "x", "w"));
        assertEquals(integer(100), a.call("TTL", "s"));
        assertEquals(integer(1), a.call("SREM", "s", "y"));
        assertEquals(integer(0), a.call("EXISTS", "s"));
        a.call("SADD", "s", "z");
        assertEquals(integer(-1), a.call("TTL", "s"));
    }

    // How MeshLedger counts fan-in: one set of senders per receiver per day, which expires on its own.
    @Test
    void aSetExpiresAndCountsInKeysAndDel() throws Exception {
        RespClient a = client();
        a.call("SADD", "fanin:m:day1", "s1", "s2");
        assertEquals(integer(1), a.call("PEXPIRE", "fanin:m:day1", "300"));
        assertEquals("*1\r\n$12\r\nfanin:m:day1\r\n", a.call("KEYS", "fanin:*"));
        Thread.sleep(1000);
        assertEquals(integer(0), a.call("SCARD", "fanin:m:day1"));
        a.call("SADD", "t", "x");
        assertEquals(integer(1), a.call("DEL", "t"));
        assertEquals(integer(0), a.call("EXISTS", "t"));
    }

    @Test
    void wrongTypeAndBadArguments() throws Exception {
        RespClient a = client();
        a.call("SET", "str", "v");
        a.call("SADD", "s", "x");
        String wrongType = "-WRONGTYPE Operation against a key holding the wrong kind of value\r\n";
        assertEquals(wrongType, a.call("SADD", "str", "x"));
        assertEquals(wrongType, a.call("SCARD", "str"));
        assertEquals(wrongType, a.call("SISMEMBER", "str", "x"));
        assertEquals(wrongType, a.call("SREM", "str", "x"));
        assertEquals(wrongType, a.call("GET", "s"));
        assertEquals("-ERR wrong number of arguments for 'sadd' command\r\n", a.call("SADD", "s"));
        assertEquals("-ERR wrong number of arguments for 'sismember' command\r\n", a.call("SISMEMBER", "s", "x", "y"));
        assertEquals("-ERR wrong number of arguments for 'scard' command\r\n", a.call("SCARD", "s", "t"));
    }
}
