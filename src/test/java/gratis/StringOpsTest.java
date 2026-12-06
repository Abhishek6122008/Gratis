package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** APPEND, STRLEN and GETDEL, as Redis answers them. */
class StringOpsTest extends ServerTest {
    static final String WRONG_TYPE = "-WRONGTYPE Operation against a key holding the wrong kind of value\r\n";

    @Test
    void appendGrowsAStringAndAnswersItsLength() throws Exception {
        RespClient a = client();
        assertEquals(integer(5), a.call("APPEND", "k", "hello"));
        assertEquals(integer(11), a.call("APPEND", "k", " world"));
        assertEquals(bulk("hello world"), a.call("GET", "k"));
        assertEquals(integer(11), a.call("STRLEN", "k"));
    }

    @Test
    void appendKeepsTheExpiry() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "a", "EX", "100");
        a.call("APPEND", "k", "b");
        assertEquals(integer(100), a.call("TTL", "k"));
    }

    @Test
    void strlenOfAMissingKeyIsZeroAndCountsBytes() throws Exception {
        RespClient a = client();
        assertEquals(integer(0), a.call("STRLEN", "nope"));
        a.call("SET", "k", "a\u0000b\r\nc");
        assertEquals(integer(6), a.call("STRLEN", "k"));
    }

    @Test
    void getdelReturnsTheValueAndRemovesTheKey() throws Exception {
        RespClient a = client();
        a.call("SET", "k", "v", "EX", "100");
        assertEquals(bulk("v"), a.call("GETDEL", "k"));
        assertEquals(integer(0), a.call("EXISTS", "k"));
        assertEquals(NIL, a.call("GETDEL", "k"));
        a.call("SET", "k", "again");
        assertEquals(integer(-1), a.call("TTL", "k")); // the old expiry went with the key
    }

    @Test
    void wrongTypesAndArguments() throws Exception {
        RespClient a = client();
        a.call("RPUSH", "l", "x");
        assertEquals(WRONG_TYPE, a.call("APPEND", "l", "y"));
        assertEquals(WRONG_TYPE, a.call("STRLEN", "l"));
        assertEquals(WRONG_TYPE, a.call("GETDEL", "l"));
        assertEquals("-ERR wrong number of arguments for 'append' command\r\n", a.call("APPEND", "k"));
        assertEquals("-ERR wrong number of arguments for 'getdel' command\r\n", a.call("GETDEL", "k", "j"));
    }
}
