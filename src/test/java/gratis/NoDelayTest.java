package gratis;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;

import org.junit.jupiter.api.Test;

/**
 * Every client connection has TCP_NODELAY, so a small reply is sent at once rather than held for the client's
 * delayed acknowledgement. Checked on the socket itself: the stall it prevents shows up only now and then.
 */
class NoDelayTest {

    @Test
    void acceptedConnectionsSendRepliesAtOnce() throws Exception {
        try (ServerSocketChannel listener = ServerSocketChannel.open().bind(new InetSocketAddress("127.0.0.1", 0));
             SocketChannel client = SocketChannel.open(listener.getLocalAddress());
             SocketChannel accepted = listener.accept()) {
            Shard.configure(accepted);
            assertTrue(accepted.getOption(StandardSocketOptions.TCP_NODELAY));
            assertFalse(accepted.isBlocking());
        }
    }
}
