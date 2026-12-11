package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** BF.INFO and BF.CARD, as RedisBloom answers them, for a filter that doesn't grow. */
class BloomInfoTest extends ServerTest {

    @Test
    void infoAndCardDescribeAFilter() throws Exception {
        RespClient a = client();
        a.call("BF.RESERVE", "f", "0.01", "1000");
        a.call("BF.MADD", "f", "x", "y", "z");
        a.call("BF.ADD", "f", "x"); // already in: not counted twice
        assertEquals(integer(3), a.call("BF.CARD", "f"));
        assertEquals(integer(1000), a.call("BF.INFO", "f", "CAPACITY"));
        assertEquals(integer(1200), a.call("BF.INFO", "f", "size")); // 9,586 bits in 150 longs
        assertEquals(integer(1), a.call("BF.INFO", "f", "FILTERS"));
        assertEquals(integer(3), a.call("BF.INFO", "f", "ITEMS"));
        assertEquals(NIL, a.call("BF.INFO", "f", "EXPANSION"));
        assertEquals("*10\r\n+Capacity\r\n:1000\r\n+Size\r\n:1200\r\n+Number of filters\r\n:1\r\n"
                + "+Number of items inserted\r\n:3\r\n+Expansion rate\r\n$-1\r\n", a.call("BF.INFO", "f"));
    }

    @Test
    void missingWrongTypeAndBadArguments() throws Exception {
        RespClient a = client();
        assertEquals(integer(0), a.call("BF.CARD", "nope"));
        assertEquals("-ERR not found\r\n", a.call("BF.INFO", "nope"));
        a.call("SET", "s", "v");
        assertEquals("-WRONGTYPE Operation against a key holding the wrong kind of value\r\n", a.call("BF.CARD", "s"));
        a.call("BF.ADD", "f", "x");
        assertEquals("-ERR Invalid information value\r\n", a.call("BF.INFO", "f", "COLOUR"));
        assertEquals("-ERR wrong number of arguments for 'bf.card' command\r\n", a.call("BF.CARD", "f", "x"));
    }
}
