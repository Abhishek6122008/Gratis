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

    @Test
    void nxSetsOnlyAMissingKey() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v", "NX"));
        assertEquals(NIL, a.call("SET", "k", "w", "NX"));
        assertEquals(bulk("v"), a.call("GET", "k"));
    }

    @Test
    void xxSetsOnlyAnExistingKey() throws Exception {
        RespClient a = client();
        assertEquals(NIL, a.call("SET", "k", "v", "XX"));
        assertEquals(NIL, a.call("GET", "k"));
        assertEquals(OK, a.call("SET", "k", "v"));
        assertEquals(OK, a.call("SET", "k", "w", "XX"));
        assertEquals(bulk("w"), a.call("GET", "k"));
    }

    @Test
    void nxAndXxTogetherAreASyntaxError() throws Exception {
        assertEquals(SYNTAX_ERROR, client().call("SET", "k", "v", "NX", "XX"));
    }

    // The claim MeshLedger sends: the first SET NX EX wins, and the key frees itself when its time is up.
    @Test
    void nxWithAnExpiryIsAClaimThatLapses() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "claim", "1", "NX", "PX", "100"));
        assertEquals(NIL, client().call("SET", "claim", "2", "PX", "100", "NX"));
        Thread.sleep(200);
        assertEquals(OK, a.call("SET", "claim", "3", "NX", "EX", "60"));
        assertEquals(bulk("3"), a.call("GET", "claim"));
    }

    @Test
    void aRefusedNxLeavesTheExpiry() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v", "PX", "100"));
        assertEquals(NIL, a.call("SET", "k", "w", "NX"));
        Thread.sleep(200);
        assertEquals(NIL, a.call("GET", "k"));
    }

    @Test
    void keepTtlKeepsTheExpiry() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v", "EX", "100"));
        assertEquals(OK, a.call("SET", "k", "w", "KEEPTTL"));
        assertEquals(integer(100), a.call("TTL", "k"));
        assertEquals(bulk("w"), a.call("GET", "k"));
        assertEquals(OK, a.call("SET", "k", "x", "XX", "KEEPTTL"));
        assertEquals(integer(100), a.call("TTL", "k"));
    }

    @Test
    void keepTtlOnAKeyWithoutOneLeavesItWithout() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v", "KEEPTTL"));
        assertEquals(integer(-1), a.call("TTL", "k"));
    }

    // The expiry still fires afterwards: KEEPTTL must not lose the key's place in the background sweep.
    @Test
    void aKeptExpiryStillFires() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v", "PX", "500")); // long enough that KEEPTTL meets a live key on slow CI
        assertEquals(OK, a.call("SET", "k", "w", "KEEPTTL"));
        Thread.sleep(800);
        assertEquals(integer(0), a.call("DBSIZE"));
    }

    @Test
    void keepTtlWithAnExpiryIsASyntaxError() throws Exception {
        RespClient a = client();
        assertEquals(SYNTAX_ERROR, a.call("SET", "k", "v", "KEEPTTL", "EX", "10"));
        assertEquals(SYNTAX_ERROR, a.call("SET", "k", "v", "PX", "10", "KEEPTTL"));
        assertEquals(NIL, a.call("GET", "k"));
    }

    @Test
    void getReturnsTheOldValue() throws Exception {
        RespClient a = client();
        assertEquals(NIL, a.call("SET", "k", "one", "GET"));
        assertEquals(bulk("one"), a.call("SET", "k", "two", "GET"));
        assertEquals(bulk("two"), a.call("SET", "k", "six", "GET")); // same length: the old value is still sent
        assertEquals(bulk("six"), a.call("GET", "k"));
    }

    @Test
    void getWithNxAnswersTheValueThatWon() throws Exception {
        RespClient a = client();
        assertEquals(NIL, a.call("SET", "claim", "first", "NX", "GET"));
        assertEquals(bulk("first"), a.call("SET", "claim", "second", "NX", "GET"));
        assertEquals(bulk("first"), a.call("GET", "claim"));
    }

    @Test
    void getWithXxOnAMissingKeySetsNothing() throws Exception {
        RespClient a = client();
        assertEquals(NIL, a.call("SET", "k", "v", "XX", "GET"));
        assertEquals(integer(0), a.call("EXISTS", "k"));
    }

    @Test
    void exatAndPxatSetAnAbsoluteTime() throws Exception {
        RespClient a = client();
        long inAMinute = System.currentTimeMillis() + 60_000;
        assertEquals(OK, a.call("SET", "s", "v", "EXAT", Long.toString(inAMinute / 1000)));
        assertEquals(OK, a.call("SET", "p", "v", "PXAT", Long.toString(inAMinute)));
        long s = Long.parseLong(a.call("TTL", "s").substring(1).trim());
        long p = Long.parseLong(a.call("PTTL", "p").substring(1).trim());
        org.junit.jupiter.api.Assertions.assertTrue(s >= 58 && s <= 60, "TTL " + s);
        org.junit.jupiter.api.Assertions.assertTrue(p > 59_000 && p <= 60_000, "PTTL " + p);
    }

    @Test
    void aTimeAlreadyPastExpiresAtOnce() throws Exception {
        RespClient a = client();
        assertEquals(OK, a.call("SET", "k", "v", "PXAT", "1000"));
        assertEquals(NIL, a.call("GET", "k"));
        assertEquals(INVALID_EXPIRE, a.call("SET", "k", "v", "EXAT", "0"));
        assertEquals(SYNTAX_ERROR, a.call("SET", "k", "v", "EXAT", "100", "PX", "100"));
    }
}
