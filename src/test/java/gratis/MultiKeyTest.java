package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** MGET and MSET, with keys on every shard (ServerTest runs four). */
class MultiKeyTest extends ServerTest {

    @Test
    void setAndGetKeysOnEveryShardInOneCommand() throws Exception {
        RespClient a = client();
        String k0 = ShardsTest.keyOn(0, "k"), k1 = ShardsTest.keyOn(1, "k"), k2 = ShardsTest.keyOn(2, "k"),
                k3 = ShardsTest.keyOn(3, "k");
        assertEquals(OK, a.call("MSET", k0, "a", k1, "b", k2, "c", k3, "d"));
        assertEquals(array(bulk("a"), bulk("b"), bulk("c"), bulk("d"), NIL), a.call("MGET", k0, k1, k2, k3, "missing"));
        assertEquals(bulk("c"), client().call("GET", k2));
    }

    @Test
    void msetDropsAnExpiryAndReplacesAnyType() throws Exception {
        RespClient a = client();
        a.call("SET", "s", "old", "EX", "100");
        a.call("RPUSH", "l", "x");
        assertEquals(OK, a.call("MSET", "s", "new", "l", "now a string"));
        assertEquals(integer(-1), a.call("TTL", "s"));
        assertEquals("+string\r\n", a.call("TYPE", "l"));
        assertEquals(array(bulk("new"), bulk("now a string")), a.call("MGET", "s", "l"));
    }

    @Test
    void mgetReadsANonStringAsNil() throws Exception {
        RespClient a = client();
        a.call("RPUSH", "l", "x");
        a.call("SET", "s", "v");
        assertEquals(array(NIL, bulk("v")), a.call("MGET", "l", "s"));
    }

    @Test
    void valuesAreBytes() throws Exception {
        RespClient a = client();
        a.call("MSET", "k", "a\u0000b\r\nc"); // a NUL and a CRLF inside the value: only a byte-exact reader survives
        assertEquals(bulk("a\u0000b\r\nc"), a.call("GET", "k"));
    }

    @Test
    void badArguments() throws Exception {
        RespClient a = client();
        assertEquals("-ERR wrong number of arguments for 'mset' command\r\n", a.call("MSET", "k"));
        assertEquals("-ERR wrong number of arguments for 'mset' command\r\n", a.call("MSET", "k", "v", "j"));
        assertEquals("-ERR wrong number of arguments for 'mget' command\r\n", a.call("MGET"));
    }
}
