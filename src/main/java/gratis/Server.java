package gratis;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.SelectionKey;
import java.nio.channels.ServerSocketChannel;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Starts the server: options, the shards (one event loop thread each), and the listening socket. Shard 0 accepts
 * connections and hands them out in turn.
 *
 * <p>Options: {@code --port N} (default 6379), {@code --shards N} (default 1). More shards pay off only with many
 * connections. A client's command for another shard waits for that shard, so with few connections there's nothing to
 * overlap the waits with: on 4 CPUs, 4 shards were 24-68% slower at 1-4 connections and 18-29% faster at 64-256.
 */
public final class Server {
    private Server() {
    }

    public static void main(String[] args) throws IOException {
        int port = 6379;
        int count = 1;
        long limit = 0;
        boolean fifo = false;
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].equals("--eviction")) fifo = switch (args[i + 1]) {
                case "s3fifo" -> true;
                case "lru" -> false;
                default -> throw new IllegalArgumentException("expected lru or s3fifo");
            };
            if (args[i].equals("--maxmemory")) limit = Long.parseLong(args[i + 1]);
            if (args[i].equals("--port")) port = Integer.parseInt(args[i + 1]);
            if (args[i].equals("--shards")) count = Integer.parseInt(args[i + 1]);
        }
        if (count < 1) throw new IllegalArgumentException("--shards must be at least 1");
        if (limit < 0 || (limit > 0 && limit < count)) throw new IllegalArgumentException("invalid maxmemory");
        Shard[] shards = new Shard[count];
        for (int i = 0; i < count; i++) shards[i] = new Shard(i, limit / count + (i < limit % count ? 1 : 0), fifo);
        ReentrantLock acrossShards = new ReentrantLock();
        for (Shard shard : shards) shard.join(shards, acrossShards);
        ServerSocketChannel listener = ServerSocketChannel.open();
        listener.bind(new InetSocketAddress(port));
        listener.configureBlocking(false);
        listener.register(shards[0].selector, SelectionKey.OP_ACCEPT);
        for (int i = 1; i < count; i++) Thread.ofPlatform().name("shard-" + i).start(shards[i]);
        System.out.println("Gratis listening on port " + port + " with " + count + " shard" + (count == 1 ? "" : "s"));
        Thread.currentThread().setName("shard-0");
        shards[0].run();
    }
}
