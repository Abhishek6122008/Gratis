package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** SET's options, as Redis reads them. */
class SetOptionsTest extends ServerTest {
    static final String SYNTAX_ERROR = "-ERR syntax error\r\n";
    static final String INVALID_EXPIRE = "-ERR invalid expire time in 'set' command\r\n";

    @Test
    void anUnknownOptionIsASyntaxErrorAndLeavesTheKey() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v"));
        assertEquals(SYNTAX_ERROR, a.call("SET", "k", "w", "SOON"));
        assertEquals(SYNTAX_ERROR, a.call("SET", "k", "w", "EX"));
        assertEquals(bulk("v"), a.call("GET", "k"));
    }

    @Test
    void twoExpiriesAreASyntaxError() throws Exception {
        RespClient a = client();
        assertEquals(SYNTAX_ERROR, a.call("SET", "k", "v", "EX", "10", "PX", "100"));
        assertEquals(SYNTAX_ERROR, a.call("SET", "k", "v", "ex", "10", "EX", "10"));
        assertEquals(NIL, a.call("GET", "k"));
    }

    @Test
    void anExpiryMustBePositive() throws Exception {
        RespClient a = client();
        assertEquals(INVALID_EXPIRE, a.call("SET", "k", "v", "EX", "0"));
        assertEquals(INVALID_EXPIRE, a.call("SET", "k", "v", "PX", "-5"));
        assertEquals(INVALID_EXPIRE, a.call("SET", "k", "v", "EX", "9223372036854775807"));
        assertEquals(NIL, a.call("GET", "k"));
    }

    @Test
    void optionsAreCaseInsensitive() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v", "px", "100"));
        Thread.sleep(200);
        assertEquals(NIL, a.call("GET", "k"));
    }
}
