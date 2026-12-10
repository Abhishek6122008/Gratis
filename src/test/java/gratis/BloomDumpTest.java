package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** BF.SCANDUMP and BF.LOADCHUNK: a filter copied chunk by chunk answers exactly as the original. */
class BloomDumpTest extends ServerTest {

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    record Chunk(long next, byte[] data) {}

    // A SCANDUMP reply: *2, :<next>, $<n> then n bytes.
    private static Chunk parse(byte[] reply) {
        String head = new String(reply, 0, Math.min(reply.length, 64), StandardCharsets.ISO_8859_1);
        String[] lines = head.split("\r\n");
        assertEquals("*2", lines[0]);
        long next = Long.parseLong(lines[1].substring(1));
        int length = Integer.parseInt(lines[2].substring(1));
        int start = lines[0].length() + lines[1].length() + lines[2].length() + 6;
        return new Chunk(next, Arrays.copyOfRange(reply, start, start + length));
    }

    private static List<Chunk> dump(RespClient a, String key) throws Exception {
        List<Chunk> chunks = new ArrayList<>();
        long iterator = 0;
        while (true) {
            a.send(RespClient.encode(ascii("BF.SCANDUMP"), ascii(key), ascii(Long.toString(iterator))));
            Chunk c = parse(a.replyBytes());
            if (c.next() == 0) return chunks;
            chunks.add(c);
            iterator = c.next();
        }
    }

    private static void load(RespClient a, String key, List<Chunk> chunks) throws Exception {
        for (Chunk c : chunks) {
            a.send(RespClient.encode(ascii("BF.LOADCHUNK"), ascii(key), ascii(Long.toString(c.next())), c.data()));
            assertEquals(OK, a.reply());
        }
    }

    @Test
    void aCopyAnswersExactlyAsTheOriginal() throws Exception {
        RespClient a = client();
        a.call("BF.RESERVE", "blocked", "0.01", "1000");
        for (int i = 0; i < 500; i++) a.call("BF.ADD", "blocked", "acct" + i);
        List<Chunk> chunks = dump(a, "blocked");
        assertEquals(2, chunks.size(), "the header and one chunk of bits");
        load(a, "copy", chunks);
        for (int i = 0; i < 2000; i++) {
            String item = "acct" + i;
            assertEquals(a.call("BF.EXISTS", "blocked", item), a.call("BF.EXISTS", "copy", item), item);
        }
        assertEquals("+MBbloom--\r\n", a.call("TYPE", "copy"));
    }

    // Over 8 Mbit of filter is more than one 1 MiB chunk of bits.
    @Test
    void aBigFilterComesInSeveralChunks() throws Exception {
        RespClient a = client();
        a.call("BF.RESERVE", "big", "0.01", "1000000");
        a.call("BF.MADD", "big", "x", "y", "z");
        List<Chunk> chunks = dump(a, "big");
        assertTrue(chunks.size() >= 3, "chunks: " + chunks.size());
        load(a, "big-copy", chunks);
        assertEquals("*4\r\n:1\r\n:1\r\n:1\r\n:0\r\n", a.call("BF.MEXISTS", "big-copy", "x", "y", "z", "never-added"));
    }

    @Test
    void badDumpsAndLoadsAreRefused() throws Exception {
        RespClient a = client();
        assertEquals("-ERR not found\r\n", a.call("BF.SCANDUMP", "nope", "0"));
        a.call("SET", "s", "v");
        assertEquals("-WRONGTYPE Operation against a key holding the wrong kind of value\r\n", a.call("BF.SCANDUMP", "s", "0"));
        assertEquals("-ERR invalid header\r\n", a.call("BF.LOADCHUNK", "f", "1", "not a header"));
        assertEquals("-ERR not found\r\n", a.call("BF.LOADCHUNK", "f", "2", "xxxxxxxx"));
        a.call("BF.RESERVE", "g", "0.01", "100");
        List<Chunk> chunks = dump(a, "g");
        assertEquals("-ERR item exists\r\n", a.call("BF.LOADCHUNK", "s", "1", "x"));
        load(a, "h", chunks.subList(0, 1));
        assertEquals("-ERR invalid chunk\r\n", a.call("BF.LOADCHUNK", "h", "2", "short"));
        assertEquals("-ERR invalid chunk\r\n", a.call("BF.LOADCHUNK", "h", "9", "xxxxxxxx"));
    }
}
