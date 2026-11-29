package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** DEL and EXISTS, with keys on one shard and across all four. */
class DelExistsTest extends ServerTest {

    @Test
    void existsCountsTheKeysThatAreThere() throws Exception {
        RespClient a = client();
        a.call("SET", "s", "v");
        a.call("RPUSH", "l", "x");
        a.call("XADD", "x", "1-1", "f", "v");
        assertEquals(integer(3), a.call("EXISTS", "s", "l", "x", "missing"));
        assertEquals(integer(2), a.call("EXISTS", "s", "s"));
    }

    @Test
    void delRemovesKeysOfEveryTypeAndCountsThem() throws Exception {
        RespClient a = client();
        a.call("SET", "s", "v", "EX", "100");
        a.call("RPUSH", "l", "x");
        a.call("XADD", "x", "1-1", "f", "v");
        assertEquals(integer(3), a.call("DEL", "s", "l", "x", "missing"));
        assertEquals(integer(0), a.call("EXISTS", "s", "l", "x"));
        assertEquals(integer(-2), a.call("TTL", "s"));
        assertEquals(integer(0), a.call("DEL", "s"));
    }

    @Test
    void anExpiredKeyDoesNotCount() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v", "PX", "50");
        Thread.sleep(100);
        assertEquals(integer(0), a.call("EXISTS", "k"));
        assertEquals(integer(0), a.call("DEL", "k"));
    }

    @Test
    void keysOnEveryShard() throws Exception {
        RespClient a = client();
        String[] keys = new String[4];
        for (int shard = 0; shard < 4; shard++) {
            keys[shard] = ShardsTest.keyOn(shard, "k");
            a.call("SET", keys[shard], "v");
        }
        assertEquals(integer(4), a.call("EXISTS", keys[0], keys[1], keys[2], keys[3]));
        assertEquals(integer(2), client().call("DEL", keys[1], keys[3]));
        assertEquals(integer(2), a.call("EXISTS", keys[0], keys[1], keys[2], keys[3]));
        assertEquals(bulk("v"), a.call("GET", keys[2]));
        assertEquals(NIL, a.call("GET", keys[3]));
    }

    @Test
    void delInsideATransactionOverSeveralShards() throws Exception {
        RespClient a = client();
        String x = ShardsTest.keyOn(1, "x");
        String y = ShardsTest.keyOn(2, "y");
        a.call("SET", x, "1");
        a.call("MULTI");
        a.call("SET", y, "2");
        a.call("DEL", x, y);
        assertEquals(array(OK, integer(2)), a.call("EXEC"));
        assertEquals(integer(0), a.call("EXISTS", x, y));
    }

    @Test
    void withoutKeysIsAnError() throws Exception {
        RespClient a = client();
        assertEquals("-ERR wrong number of arguments for 'del' command\r\n", a.call("DEL"));
        assertEquals("-ERR wrong number of arguments for 'exists' command\r\n", a.call("EXISTS"));
    }
}
