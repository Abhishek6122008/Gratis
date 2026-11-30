package gratis;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class GlobTest {

    private static boolean match(String pattern, String text) {
        return Glob.matches(pattern.getBytes(StandardCharsets.UTF_8), text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void starMatchesAnyRun() {
        assertTrue(match("*", ""));
        assertTrue(match("*", "anything"));
        assertTrue(match("claim:*", "claim:abc"));
        assertTrue(match("*:abc", "claim:abc"));
        assertTrue(match("c**m", "claim"));
        assertFalse(match("claim:*", "lease:abc"));
    }

    @Test
    void questionMarkMatchesOneByte() {
        assertTrue(match("h?llo", "hello"));
        assertFalse(match("h?llo", "hllo"));
        assertFalse(match("h?llo", "heello"));
    }

    @Test
    void classesRangesAndNegation() {
        assertTrue(match("h[ae]llo", "hallo"));
        assertFalse(match("h[ae]llo", "hillo"));
        assertTrue(match("h[^e]llo", "hallo"));
        assertFalse(match("h[^e]llo", "hello"));
        assertTrue(match("k[0-9]", "k7"));
        assertTrue(match("k[9-0]", "k7"));
        assertFalse(match("k[0-9]", "kx"));
    }

    @Test
    void backslashMakesTheNextByteLiteral() {
        assertTrue(match("a\\*b", "a*b"));
        assertFalse(match("a\\*b", "axb"));
        assertTrue(match("[\\]]", "]"));
    }

    @Test
    void anUnclosedBracketIsLiteral() {
        assertTrue(match("a[b", "a[b"));
        assertFalse(match("a[b", "ab"));
    }
}
