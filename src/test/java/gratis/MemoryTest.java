package gratis;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class MemoryTest {
    @Test
    void readPromotesAndEvictionForgetsExpiry() throws Exception {
        try (var server = GratisServer.start(1, 132); var c = server.client()) {
            c.call("SET", "a", "1");
            c.call("SET", "b", "2", "PX", "60000");
            assertEquals("$1\r\n1\r\n", c.call("GET", "a"));
            c.call("SET", "c", "3");
            assertEquals("$-1\r\n", c.call("GET", "b"));
            assertEquals(":2\r\n", c.call("EXISTS", "a", "c"));
            assertTrue(c.call("INFO", "memory").contains("used_memory_dataset:132\r\nmaxmemory:132\r\nevicted_keys:1"));
            assertFalse(c.call("INFO", "keyspace").contains("expires=1"));
        }
    }

    @Test
    void replacementDeletionExpiryAndAggregates() throws Exception {
        try (var server = GratisServer.start(1, 500); var c = server.client()) {
            c.call("SET", "k", "abc");
            c.call("APPEND", "k", "d");
            assertTrue(c.call("INFO", "memory").contains("used_memory_dataset:69\r\n"));
            c.call("SET", "k", "x", "PXAT", "1");
            c.call("GET", "k");
            assertTrue(c.call("INFO", "memory").contains("used_memory_dataset:0\r\n"));
            c.call("SADD", "s", "x", "x");
            c.call("LPUSH", "l", "y");
            c.call("WINCR", "w", "100");
            assertTrue(c.call("INFO", "memory").contains("used_memory_dataset:263\r\n"));
            c.call("DEL", "s", "w");
            c.call("LPOP", "l");
            assertTrue(c.call("INFO", "memory").contains("used_memory_dataset:0\r\n"));
        }
    }

    @Test
    void transactionsChargeOwnersAndOversizeWritesAreEvictable() throws Exception {
        try (var server = GratisServer.start(4, 800); var c = server.client()) {
            c.call("MULTI");
            c.call("MSET", "a", "x", "b", "y");
            assertTrue(c.call("INFO", "memory").contains("QUEUED"));
            assertTrue(c.call("EXEC").contains("used_memory_dataset:132\r\n"));
            c.call("SET", "big", "z".repeat(200));
            assertEquals("$-1\r\n", c.call("GET", "big"));
            c.call("DEL", "a", "b");
            assertTrue(c.call("INFO", "memory").contains("used_memory_dataset:0\r\n"));
        }
    }
}
