package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** BF.* as RedisBloom answers them, which is what MeshLedger's blocklist client will send. */
class BloomCommandsTest extends ServerTest {

    @Test
    void reserveAddAndExists() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("BF.RESERVE", "blocklist", "0.001", "10000"));
        assertEquals(integer(1), a.call("BF.ADD", "blocklist", "mule@demo"));
        assertEquals(integer(0), a.call("BF.ADD", "blocklist", "mule@demo"));
        assertEquals(integer(1), a.call("BF.EXISTS", "blocklist", "mule@demo"));
        assertEquals(integer(0), a.call("BF.EXISTS", "blocklist", "alice@demo"));
        assertEquals("+MBbloom--\r\n", a.call("TYPE", "blocklist"));
    }

    @Test
    void manyAtOnce() throws Exception {
        RespClient a = client();
        assertEquals(array(integer(1), integer(1), integer(0)), a.call("BF.MADD", "f", "x", "y", "x"));
        assertEquals(array(integer(1), integer(0), integer(1)), a.call("BF.MEXISTS", "f", "x", "z", "y"));
    }

    @Test
    void addMakesAFilterAndExistsOnAMissingKeyIsNo() throws Exception {
        RespClient a = client();
        assertEquals(integer(0), a.call("BF.EXISTS", "nothing", "x"));
        assertEquals(integer(0), a.call("EXISTS", "nothing"));
        assertEquals(integer(1), a.call("BF.ADD", "auto", "x"));
        assertEquals(integer(1), a.call("EXISTS", "auto"));
    }

    @Test
    void itemsAreBytes() throws Exception {
        RespClient a = client();
        a.call("BF.ADD", "f", "é");
        assertEquals(integer(1), a.call("BF.EXISTS", "f", "é"));
        assertEquals(integer(0), a.call("BF.EXISTS", "f", "e"));
    }

    @Test
    void theKeyCommandsSeeFilters() throws Exception {
        RespClient a = client();
        a.call("BF.ADD", "bf:1", "x");
        assertEquals(array(bulk("bf:1")), a.call("KEYS", "bf:*"));
        assertEquals(integer(1), a.call("DBSIZE"));
        assertEquals(integer(1), a.call("DEL", "bf:1"));
        assertEquals(integer(0), a.call("BF.EXISTS", "bf:1", "x"));
    }

    @Test
    void badArguments() throws Exception {
        RespClient a = client();
        a.call("SET", "s", "v");
        assertEquals("-ERR item exists\r\n", a.call("BF.RESERVE", "s", "0.01", "100"));
        assertEquals("-WRONGTYPE Operation against a key holding the wrong kind of value\r\n", a.call("BF.ADD", "s", "x"));
        assertEquals("-ERR (0 < error rate range < 1)\r\n", a.call("BF.RESERVE", "f", "1.5", "100"));
        assertEquals("-ERR (capacity should be larger than 0)\r\n", a.call("BF.RESERVE", "f", "0.01", "0"));
        assertEquals("-ERR bad error rate or capacity\r\n", a.call("BF.RESERVE", "f", "often", "100"));
        assertEquals("-ERR wrong number of arguments for 'bf.add' command\r\n", a.call("BF.ADD", "f"));
        assertEquals("-ERR wrong number of arguments for 'bf.exists' command\r\n", a.call("BF.EXISTS", "f", "x", "y"));
        assertEquals(OK, a.call("BF.RESERVE", "f", "0.01", "100"));
        assertEquals("-ERR item exists\r\n", a.call("BF.RESERVE", "f", "0.01", "100"));
    }
}
