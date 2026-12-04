package gratis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** INFO, summed over every shard (ServerTest runs four). */
class InfoTest extends ServerTest {

    // INFO's reply is a bulk string of "field:value" lines; this reads them into a map.
    private static Map<String, String> fields(String reply) {
        Map<String, String> out = new HashMap<>();
        for (String line : reply.substring(reply.indexOf("\r\n") + 2).split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && !line.startsWith("#")) out.put(line.substring(0, colon), line.substring(colon + 1));
        }
        return out;
    }

    @Test
    void itCountsClientsCommandsAndKeysOnEveryShard() throws Exception {
        RespClient a = client(), b = client(), c = client();
        for (int shard = 0; shard < 4; shard++) a.call("SET", ShardsTest.keyOn(shard, "k"), "v", "EX", "100");
        b.call("RPUSH", "l", "x");
        Map<String, String> info = fields(c.call("INFO"));
        assertEquals("3", info.get("connected_clients"));
        assertEquals("keys=5,expires=4", info.get("db0"));
        assertEquals("4", info.get("shards"));
        long before = Long.parseLong(info.get("total_commands_processed"));
        a.call("PING");
        a.call("PING");
        long after = Long.parseLong(fields(c.call("INFO", "stats")).get("total_commands_processed"));
        assertEquals(before + 3, after); // two PINGs and the first INFO
    }

    @Test
    void aSectionNarrowsTheReply() throws Exception {
        String reply = client().call("INFO", "CLIENTS");
        assertTrue(reply.contains("# Clients"));
        assertFalse(reply.contains("# Server"));
        assertFalse(reply.contains("# Stats"));
    }

    @Test
    void aClosedClientIsNoLongerConnected() throws Exception {
        RespClient watcher = client();
        RespClient leaving = client();
        leaving.call("PING");
        assertEquals("2", fields(watcher.call("INFO", "clients")).get("connected_clients"));
        leaving.close();
        for (int i = 0; i < 50 && !"1".equals(fields(watcher.call("INFO", "clients")).get("connected_clients")); i++) {
            Thread.sleep(20);
        }
        assertEquals("1", fields(watcher.call("INFO", "clients")).get("connected_clients"));
    }
}
