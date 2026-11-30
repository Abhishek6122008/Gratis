package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class KeysTest extends ServerTest {

    // KEYS gives no order, so compare sorted.
    private static List<String> sorted(String reply) {
        String[] lines = reply.split("\r\n");
        String[] names = new String[Integer.parseInt(lines[0].substring(1))];
        for (int i = 0; i < names.length; i++) names[i] = lines[2 + 2 * i];
        Arrays.sort(names);
        return List.of(names);
    }

    @Test
    void findsMatchingKeysOfEveryTypeOnEveryShard() throws Exception {
        RespClient a = client();
        for (int shard = 0; shard < 4; shard++) a.call("SET", ShardsTest.keyOn(shard, "claim:"), "1");
        a.call("RPUSH", "claim:list", "x");
        a.call("XADD", "claim:stream", "1-1", "f", "v");
        a.call("SET", "other", "v");
        List<String> found = sorted(a.call("KEYS", "claim:*"));
        assertEquals(6, found.size(), found.toString());
        assertEquals(List.of("other"), sorted(a.call("KEYS", "o*")));
    }

    @Test
    void skipsExpiredKeys() throws Exception {
        RespClient a = client();
        a.call("SET", "k1", "v", "PX", "50");
        a.call("SET", "k2", "v");
        Thread.sleep(100);
        assertEquals(List.of("k2"), sorted(a.call("KEYS", "k*")));
    }

    @Test
    void nothingMatchingIsAnEmptyArray() throws Exception {
        assertEquals("*0\r\n", client().call("KEYS", "nope*"));
    }

    @Test
    void withoutAPatternIsAnError() throws Exception {
        assertEquals("-ERR wrong number of arguments for 'keys' command\r\n", client().call("KEYS"));
    }

    @Test
    void dbsizeCountsKeysOnEveryShard() throws Exception {
        RespClient a = client();
        assertEquals(integer(0), a.call("DBSIZE"));
        for (int shard = 0; shard < 4; shard++) a.call("SET", ShardsTest.keyOn(shard, "k"), "1");
        a.call("RPUSH", "l", "x");
        assertEquals(integer(5), a.call("DBSIZE"));
        a.call("DEL", "l");
        assertEquals(integer(4), client().call("DBSIZE"));
    }
}
