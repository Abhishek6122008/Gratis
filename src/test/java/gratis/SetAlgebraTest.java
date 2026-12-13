package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** SUNION and SINTER, as Redis answers them, on one shard and across several. */
class SetAlgebraTest extends ServerTest {

    @Test
    void unionAndIntersection() throws Exception {
        RespClient a = client();
        a.call("SADD", "today", "s1", "s2", "s3");
        a.call("SADD", "yesterday", "s3", "s4");
        assertEquals("*4\r\n$2\r\ns1\r\n$2\r\ns2\r\n$2\r\ns3\r\n$2\r\ns4\r\n", a.call("SUNION", "today", "yesterday"));
        assertEquals("*1\r\n$2\r\ns3\r\n", a.call("SINTER", "today", "yesterday"));
        assertEquals("*2\r\n$2\r\ns3\r\n$2\r\ns4\r\n", a.call("SUNION", "yesterday", "missing"));
        assertEquals("*0\r\n", a.call("SINTER", "today", "missing"), "a missing key is an empty set");
        a.call("SET", "str", "v");
        assertEquals("-WRONGTYPE Operation against a key holding the wrong kind of value\r\n", a.call("SUNION", "today", "str"));
        assertEquals("-ERR wrong number of arguments for 'sunion' command\r\n", a.call("SUNION"));
    }

    // Keys hash to different shards; the union still sees all of them.
    @Test
    void acrossShards() throws Exception {
        try (GratisServer sharded = GratisServer.start(4); RespClient a = sharded.client()) {
            StringBuilder expected = new StringBuilder("*20\r\n");
            for (int i = 0; i < 20; i++) {
                a.call("SADD", "day" + i, "m" + i);
                expected.append("$").append(("m" + i).length()).append("\r\n").append("m").append(i).append("\r\n");
            }
            String[] keys = new String[21];
            keys[0] = "SUNION";
            for (int i = 0; i < 20; i++) keys[i + 1] = "day" + i;
            assertEquals(expected.toString(), a.call(keys));
        }
    }

    @Test
    void storeWritesTheResultAndCardCountsIt() throws Exception {
        RespClient a = client();
        a.call("SADD", "a", "1", "2", "3");
        a.call("SADD", "b", "2", "3", "4");
        assertEquals(integer(4), a.call("SUNIONSTORE", "u", "a", "b"));
        assertEquals(integer(4), a.call("SCARD", "u"));
        a.call("SET", "i", "a string, replaced");
        assertEquals(integer(2), a.call("SINTERSTORE", "i", "a", "b"));
        assertEquals("+set\r\n", a.call("TYPE", "i"));
        assertEquals(integer(0), a.call("SINTERSTORE", "i", "a", "missing"));
        assertEquals(integer(0), a.call("EXISTS", "i"), "an empty result deletes the destination");
        assertEquals(integer(2), a.call("SINTERCARD", "2", "a", "b"));
        assertEquals(integer(1), a.call("SINTERCARD", "2", "a", "b", "LIMIT", "1"));
        assertEquals(integer(2), a.call("SINTERCARD", "2", "a", "b", "LIMIT", "0"));
        assertEquals("-ERR numkeys should be greater than 0\r\n", a.call("SINTERCARD", "0", "a"));
        assertEquals("-ERR Number of keys can't be greater than number of args\r\n", a.call("SINTERCARD", "3", "a", "b"));
        assertEquals("-ERR syntax error\r\n", a.call("SINTERCARD", "1", "a", "b"));
    }

    @Test
    void storeAcrossShards() throws Exception {
        try (GratisServer sharded = GratisServer.start(4); RespClient a = sharded.client()) {
            for (int i = 0; i < 12; i++) a.call("SADD", "k" + i, "m" + (i % 5));
            String[] cmd = new String[14];
            cmd[0] = "SUNIONSTORE";
            cmd[1] = "all";
            for (int i = 0; i < 12; i++) cmd[i + 2] = "k" + i;
            assertEquals(integer(5), a.call(cmd));
            assertEquals(integer(5), a.call("SCARD", "all"));
            assertEquals(integer(1), a.call("SINTERCARD", "2", "k0", "k5"));
        }
    }
}
