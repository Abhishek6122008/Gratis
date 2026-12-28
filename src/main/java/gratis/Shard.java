package gratis;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One event loop: the clients it accepted, and the keys whose slot maps to it. Nothing here is shared with other
 * shards. A client's command for a key on another shard goes there as a run (that command plus any that follow it for
 * the same shard). The client waits, with its later commands unparsed, until the run's replies come back, so one
 * client's commands take effect in the order it sent them. A command whose keys are on several shards (an EXEC, or
 * XREAD over several streams) runs with every other shard paused.
 */
final class Shard implements Runnable {
    // What owner() returns for a command with no keys, and for one whose keys are on more than one shard.
    static final int ANY = -1;
    static final int SPLIT = -2;
    static final String BLOCK_ACROSS_SHARDS =
            "-ERR XREAD BLOCK needs all its streams on one shard: give their names a common {hash tag}\r\n";

    static final byte[] OK = "+OK\r\n".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PONG = "+PONG\r\n".getBytes(StandardCharsets.US_ASCII);
    static final byte[] NIL = "$-1\r\n".getBytes(StandardCharsets.US_ASCII);
    static final String NOT_AN_INTEGER = "-ERR value is not an integer or out of range\r\n";
    static final String SYNTAX_ERROR = "-ERR syntax error\r\n";
    static final String OVERFLOW = "-ERR increment or decrement would overflow\r\n";
    // BF.ADD on a missing key makes a filter with RedisBloom's defaults.
    static final double DEFAULT_BLOOM_RATE = 0.01;
    static final long DEFAULT_BLOOM_CAPACITY = 100;
    // About 1.2 GB of bits at a 1% rate: past this a filter is a mistake, not a blocklist.
    static final long MAX_BLOOM_CAPACITY = 1_000_000_000L;
    static final String WRONG_TYPE = "-WRONGTYPE Operation against a key holding the wrong kind of value\r\n";
    static final String INVALID_EXPIRE = "-ERR invalid expire time in 'set' command\r\n";
    // Far enough that adding the current time can't overflow.
    static final long MAX_EXPIRE = Long.MAX_VALUE / 2;
    // Redis's limit for one bulk string; a request still incomplete at this size ends the client.
    static final int MAX_REQUEST = 512 * 1024 * 1024;

    final int id;
    // For INFO. Commands are counted by whichever thread is running this shard's work, which is only ever one at a
    // time, so a plain field is enough; clients connect and close on their home shard but INFO reads them from
    // another, hence the atomics.
    long commandsProcessed;
    final java.util.concurrent.atomic.AtomicLong connectedClients = new java.util.concurrent.atomic.AtomicLong();
    final java.util.concurrent.atomic.AtomicLong connectionsReceived = new java.util.concurrent.atomic.AtomicLong();
    static final long STARTED = System.currentTimeMillis();
    final Selector selector;
    private Shard[] all;
    // Held by the shard running a command across shards while the others are paused.
    private ReentrantLock across;

    // String keys and values are bytes, so any value round-trips unchanged (v1 decoded them as UTF-8 text).
    final Map<Key, byte[]> store = new HashMap<>();
    final Map<Key, Long> expiries = new HashMap<>();
    // Every expiry set, soonest first, so expired keys are freed even if nobody reads them again. An entry whose key
    // has since been deleted or given another time is stale and skipped; the queue is rebuilt if those pile up.
    record Deadline(long at, Key key) {}
    final PriorityQueue<Deadline> deadlines = new PriorityQueue<>((a, b) -> Long.compare(a.at(), b.at()));
    final Map<String, List<String>> lists = new HashMap<>();
    final Map<String, Deque<Waiter>> blocked = new HashMap<>();
    final Map<String, List<Entry>> streams = new HashMap<>();
    final Map<String, Counter> windows = new HashMap<>();
    final Map<String, Bloom> blooms = new HashMap<>();
    // Sets keep their members in the order they were added, so SMEMBERS is the same on every run.
    final Map<String, java.util.LinkedHashSet<String>> sets = new HashMap<>();
    final List<Reader> readers = new ArrayList<>();
    boolean executing;

    // Clients with replies waiting in their output buffer, flushed once per loop pass.
    private final List<Connection> pending = new ArrayList<>();
    // Clients unblocked in this loop pass, or whose run came back, whose pipelined commands are still to run.
    private final Deque<Connection> resumed = new ArrayDeque<>();

    // Connections handed over by other shards: a run to execute here, or one of this shard's clients whose run is done.
    // A lock-free stack; a connection is in at most one inbox at a time, so its own `next` field links it.
    private final AtomicReference<Connection> inbox = new AtomicReference<>();
    // New clients from the accepting shard.
    private final ConcurrentLinkedQueue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    // Shards this pass handed work to while they slept, woken once at the end of the pass.
    private boolean[] wake;
    // True while this shard is (about to be) asleep in select(). Under load shards are rarely asleep, so most hand-offs
    // cost no wakeup system call.
    private volatile boolean sleeping;
    // Arguments of the run being executed here for another shard's client.
    private final Args remote = new Args();
    private int nextShard;
    // Clients whose command across shards found another shard already running one: tried again next pass.
    private final List<Connection> retry = new ArrayList<>();

    record Waiter(Connection client, long deadline) {}

    record Reader(Connection client, List<String> keys, List<long[]> after, long deadline) {}

    record Entry(long ms, long seq, List<String> fields) {
        String id() {
            return ms + "-" + seq;
        }
    }

    private final Eviction memory;

    Shard(int id) throws IOException {
        this(id, 0);
    }

    Shard(int id, long limit) throws IOException {
        this(id, limit, Eviction.Policy.LRU);
    }

    Shard(int id, long limit, Eviction.Policy policy) throws IOException {
        memory = limit == 0 ? null : policy.create(limit);
        this.id = id;
        selector = Selector.open();
    }

    void join(Shard[] shards, ReentrantLock acrossShards) {
        all = shards;
        across = acrossShards;
        wake = new boolean[shards.length];
    }

    @Override
    public void run() {
        try {
            while (true) {
                if (retry.isEmpty()) {
                    // Announce the sleep, then look once more: a shard that pushed before seeing `sleeping` left its
                    // work in the inbox, and one that pushed after will wake us (both are volatile, so one must hold).
                    sleeping = true;
                    if (inbox.get() == null && tasks.isEmpty()) selector.select(this::ready, nextTimeout());
                    else selector.selectNow(this::ready);
                    sleeping = false;
                } else {
                    selector.selectNow(this::ready);
                    for (Connection c : retry) {
                        c.waiting = false;
                        resumed.add(c);
                    }
                    retry.clear();
                }
                for (Runnable task; (task = tasks.poll()) != null; ) task.run();
                drainInbox();
                expire();
                // Clients answered in this pass run what they sent after the blocking command. That can answer others.
                while (!resumed.isEmpty()) {
                    Connection c = resumed.poll();
                    if (!c.key.isValid()) continue;
                    try {
                        process(c);
                    } catch (IOException e) {
                        close(c);
                    }
                }
                for (Connection c : pending) {
                    c.pending = false;
                    flush(c);
                }
                pending.clear();
                for (int i = 0; i < wake.length; i++) {
                    if (wake[i]) {
                        wake[i] = false;
                        all[i].selector.wakeup();
                    }
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void ready(SelectionKey key) {
        if (key.isAcceptable()) {
            accept((ServerSocketChannel) key.channel());
            return;
        }
        Connection c = (Connection) key.attachment();
        if (key.isValid() && key.isWritable()) markPending(c);
        if (key.isValid() && key.isReadable()) {
            try {
                read(c);
            } catch (IOException e) {
                close(c);
            }
        }
    }

    private void accept(ServerSocketChannel listener) {
        try {
            SocketChannel channel = listener.accept();
            if (channel == null) return;
            configure(channel);
            Shard target = all[nextShard];
            nextShard = (nextShard + 1) % all.length;
            if (target == this) {
                register(channel);
            } else {
                target.tasks.add(() -> target.register(channel));
                target.selector.wakeup();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    /**
     * Non-blocking, and replies go out at once (TCP_NODELAY, as Redis sets it). Without it, a client that pipelines
     * commands as separate writes, as Lettuce does, can see a reply held back by Nagle's algorithm until the previous
     * one is acknowledged, and the client delays that acknowledgement: about 40 ms on Linux.
     */
    static void configure(SocketChannel channel) throws IOException {
        channel.configureBlocking(false);
        channel.setOption(java.net.StandardSocketOptions.TCP_NODELAY, true);
    }

    private void register(SocketChannel channel) {
        try {
            Connection c = new Connection(this, channel);
            c.key = channel.register(selector, SelectionKey.OP_READ, c);
            connectedClients.incrementAndGet();
            connectionsReceived.incrementAndGet();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void markPending(Connection c) {
        if (!c.pending) {
            c.pending = true;
            pending.add(c);
        }
    }

    // One client's failed read must not stop the server for everyone else, so its IOException ends only that client.
    private void read(Connection c) throws IOException {
        ByteBuffer buffer = c.in;
        if (!buffer.hasRemaining()) {
            // The buffer holds one incomplete command that fills it: make room for the rest.
            if (buffer.capacity() >= MAX_REQUEST) throw new IOException("request too large");
            buffer = c.in = ByteBuffer.allocate(Math.min(MAX_REQUEST, buffer.capacity() * 2)).put(buffer.flip());
        }
        if (c.channel.read(buffer) == -1) {
            close(c);
            return;
        }
        process(c);
    }

    // Runs every complete command in the client's input buffer, here or as a run on the shard that owns its key. A
    // command that blocks, or a run out at another shard, stops the loop: like Redis, the client's later commands wait,
    // so its replies stay in the order it sent the commands. Its replies are written once nothing is out, which keeps
    // one write per pipeline.
    private void process(Connection c) throws IOException {
        ByteBuffer buffer = c.in.flip();
        Args args = c.args;
        while (!c.blocked && !c.waiting) {
            int start = buffer.position();
            if (!Resp.parse(buffer, args)) break;
            if (args.size() == 0) continue;
            int owner;
            if (c.queue == null) owner = owner(args);
            else owner = args.is(0, "EXEC") ? owner(c.queue) : ANY; // inside MULTI, commands are queued here
            if (owner == ANY || owner == id) {
                run(args, c, c.out);
            } else if (owner == SPLIT) {
                if (!alone(() -> runAcross(args, c))) {
                    buffer.position(start); // another shard is running one: try this command again next pass
                    c.waiting = true;
                    retry.add(c);
                }
            } else if (c.queue != null) {
                c.exec = c.queue;   // EXEC: the shard that owns every key runs the queued commands
                c.queue = null;
                send(c, owner);
            } else {
                dispatch(c, owner, buffer, start, args);
            }
        }
        buffer.compact();
        if (c.out.position() > 0 && !c.waiting) markPending(c);
    }

    // Runs a command whose keys are on several shards (only called while every other shard is paused): an EXEC runs
    // each queued command on the shard that owns its keys; an XREAD reads each stream where it lives.
    private void runAcross(Args args, Connection c) {
        if (!args.is(0, "EXEC")) {
            run(args, c, c.out);
            return;
        }
        List<Args> queued = c.queue;
        c.queue = null;
        c.out.put("*" + queued.size() + "\r\n");
        for (Args command : queued) {
            int owner = owner(command);
            Shard data = owner >= 0 ? all[owner] : this;
            data.executing = true;
            try {
                data.run(command, c, c.out);
            } finally {
                data.executing = false;
            }
        }
    }

    // Runs task with every other shard paused, so it can read and change keys on any of them as one step. Each paused
    // shard is parked in a task on its own loop, between passes. Returns false, without running the task, if another
    // shard is already doing this; the caller tries again on its next pass and is paused meanwhile, so no shard ever
    // waits on another while holding anything.
    private boolean alone(Runnable task) {
        if (!across.tryLock()) return false;
        try {
            CountDownLatch paused = new CountDownLatch(all.length - 1);
            CountDownLatch resume = new CountDownLatch(1);
            for (Shard other : all) {
                if (other == this) continue;
                other.tasks.add(() -> {
                    paused.countDown();
                    awaitUninterruptibly(resume);
                });
                other.selector.wakeup();
            }
            awaitUninterruptibly(paused);
            try {
                task.run();
            } finally {
                resume.countDown();
            }
        } finally {
            across.unlock();
        }
        return true;
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    // The shard that owns the command's keys: ANY if it has none, SPLIT if they are on more than one shard.
    int owner(Args args) {
        if (all.length > 1 && (args.is(0, "DBSIZE") || args.is(0, "INFO"))) return SPLIT; // they read every shard
        if (all.length == 1 || args.size() < 2) return ANY;
        if (args.is(0, "PING") || args.is(0, "ECHO") || args.is(0, "MULTI") || args.is(0, "EXEC")
                || args.is(0, "DISCARD")) {
            return ANY;
        }
        if (args.is(0, "KEYS")) return SPLIT; // it looks at every shard
        if (args.is(0, "DEL") || args.is(0, "EXISTS") || args.is(0, "MGET") || args.is(0, "SUNION")
                || args.is(0, "SINTER") || args.is(0, "SUNIONSTORE") || args.is(0, "SINTERSTORE")) {
            int owner = ANY;
            for (int i = 1; i < args.size(); i++) owner = combine(owner, shardOf(args, i));
            return owner;
        }
        if (args.is(0, "MSET")) {
            int owner = ANY;
            for (int i = 1; i < args.size(); i += 2) owner = combine(owner, shardOf(args, i));
            return owner;
        }
        if (args.is(0, "SINTERCARD")) { // SINTERCARD numkeys key [key ...] [LIMIT n]: the keys follow the count
            int owner = ANY;
            int n;
            try {
                n = Integer.parseInt(args.string(1));
            } catch (NumberFormatException e) {
                return ANY; // answered with an error wherever it runs
            }
            for (int i = 2; i < Math.min(args.size(), 2 + Math.max(0, n)); i++) owner = combine(owner, shardOf(args, i));
            return owner;
        }
        if (!args.is(0, "XREAD")) return shardOf(args, 1);
        int streams = 1;
        while (streams < args.size() && !args.is(streams, "STREAMS")) streams++;
        int keys = (args.size() - streams - 1) / 2;
        int owner = ANY;
        for (int i = streams + 1; i <= streams + keys; i++) owner = combine(owner, shardOf(args, i));
        return owner;
    }

    // The shard that owns every key in a MULTI queue.
    int owner(List<Args> queue) {
        int owner = ANY;
        for (Args command : queue) owner = combine(owner, owner(command));
        return owner;
    }

    private static int combine(int a, int b) {
        if (a == ANY) return b;
        if (b == ANY) return a;
        return a == b ? a : SPLIT;
    }

    private int shardOf(Args args, int i) {
        return Slots.slot(args.array(i), args.offset(i), args.length(i)) % all.length;
    }

    // The shard that owns argument i's key: this one, or (while running across shards) another.
    private Shard shardFor(Args args, int i) {
        return all.length == 1 ? this : all[shardOf(args, i)];
    }

    private static boolean mayBlock(Args args) {
        return args.is(0, "BLPOP") || args.is(0, "XREAD");
    }

    // Sends a run to its shard: this command and the ones after it for the same shard, up to one that may block. The
    // run is the commands' raw bytes, copied, because the input buffer moves on.
    private void dispatch(Connection c, int owner, ByteBuffer buffer, int start, Args args) throws IOException {
        Out request = c.request;
        request.buf.clear();
        request.put(buffer.array(), buffer.arrayOffset() + start, buffer.position() - start);
        while (!mayBlock(args)) {
            int next = buffer.position();
            if (!Resp.parse(buffer, args)) break;
            if (args.size() == 0) continue;
            if (owner(args) != owner) {
                buffer.position(next);
                break;
            }
            request.put(buffer.array(), buffer.arrayOffset() + next, buffer.position() - next);
        }
        send(c, owner);
    }

    // Hands the client's run to its shard. The client waits until the run comes back.
    private void send(Connection c, int owner) {
        c.waiting = true;
        c.reply.buf.clear();
        handOver(c, all[owner]);
    }

    // Puts a client in another shard's inbox, and wakes that shard at the end of this pass if it is asleep.
    private void handOver(Connection c, Shard to) {
        Connection head;
        do {
            head = to.inbox.get();
            c.next = head;
        } while (!to.inbox.compareAndSet(head, c));
        if (to.sleeping) wake[to.id] = true;
    }

    private void drainInbox() {
        Connection stack = inbox.getAndSet(null);
        Connection first = null;
        while (stack != null) { // reverse, to arrival order
            Connection next = stack.next;
            stack.next = first;
            first = stack;
            stack = next;
        }
        while (first != null) {
            Connection c = first;
            first = c.next;
            c.next = null;
            if (c.home == this) complete(c);
            else execute(c);
        }
    }

    // Runs another shard's client's run here, writing the replies into its reply buffer, then sends it home. A run
    // that ends with a command that blocks stays here until answer() sends it home.
    private void execute(Connection c) {
        Out reply = c.reply;
        List<Args> transaction = c.exec;
        if (transaction != null) {
            c.exec = null;
            reply.put("*" + transaction.size() + "\r\n");
            executing = true;
            try {
                for (Args command : transaction) run(command, c, reply);
            } finally {
                executing = false;
            }
        } else {
            ByteBuffer request = c.request.buf.flip();
            try {
                while (Resp.parse(request, remote)) {
                    if (remote.size() == 0) continue;
                    run(remote, c, reply);
                    if (c.blocked) return;
                }
            } catch (Resp.ProtocolException e) {
                throw new IllegalStateException("a run that parsed at home did not parse here", e);
            }
        }
        sendHome(c);
    }

    private void sendHome(Connection c) {
        if (c.home == this) complete(c);
        else handOver(c, c.home);
    }

    // One of this shard's clients is back from a run: its replies go out after the ones before them, and its next
    // commands can run.
    private void complete(Connection c) {
        c.waiting = false;
        if (!c.key.isValid()) return; // it went away while the run was out
        ByteBuffer reply = c.reply.buf.flip();
        c.out.put(reply.array(), reply.arrayOffset(), reply.limit());
        reply.clear();
        resumed.add(c);
    }

    private void close(Connection c) {
        try {
            if (c.channel.isOpen()) c.home.connectedClients.decrementAndGet();
            c.channel.close();
        } catch (IOException ignored) {
            // closing anyway
        }
    }

    // Runs one command and puts its reply in the client's output buffer. A command that throws gets an error reply, the
    // way Redis answers bad arguments, instead of ending the loop; anything it wrote before throwing is dropped.
    void run(Args args, Connection c, Out out) {
        commandsProcessed++;
        int mark = out.position();
        String reply;
        try {
            reply = handle(args, c, out);
        } catch (IndexOutOfBoundsException e) {
            out.position(mark);
            reply = "-ERR wrong number of arguments for '" + args.string(0).toLowerCase(Locale.ROOT) + "' command\r\n";
        } catch (NumberFormatException e) {
            out.position(mark);
            reply = NOT_AN_INTEGER;
        } catch (RuntimeException e) {
            out.position(mark);
            reply = "-ERR " + e.getMessage() + "\r\n";
        }
        if (memory != null && c.queue == null && args.size() > 1) account(args);
        if (reply != null) out.put(reply);
    }

    // Charge the final state only, including commands within EXEC. Multi-key commands already own all
    // the shards they touch. Finish accounting every write before choosing a victim for MSET.
    private void account(Args args) {
        int end = 2;
        int step = 1;
        if (args.is(0, "MSET")) {
            end = args.size();
            step = 2;
        } else if (args.is(0, "DEL") || args.is(0, "MGET") || args.is(0, "EXISTS")
                || args.is(0, "SUNION") || args.is(0, "SINTER")
                || args.is(0, "SUNIONSTORE") || args.is(0, "SINTERSTORE")) {
            end = args.size();
        } else if (args.is(0, "INFO") || args.is(0, "KEYS") || args.is(0, "DBSIZE")
                || args.is(0, "PING") || args.is(0, "ECHO") || args.is(0, "XREAD")
                || args.is(0, "SINTERCARD") || args.is(0, "EXEC") || args.is(0, "DISCARD")) {
            return;
        }
        for (int i = 1; i < end; i += step) {
            Shard shard = shardFor(args, i);
            Key key = args.key(i);
            shard.memory.record(key, shard.weight(key, args.string(i)));
        }
        for (int i = 1; i < end; i += step) shardFor(args, i).trim();
    }

    private void trim() {
        while (memory.used > memory.limit) {
            Key key = memory.victim();
            memory.remove(key);
            expiries.remove(key);
            store.remove(key);
            removeOtherTypes(new String(key.toBytes(), StandardCharsets.UTF_8));
        }
    }

    private static long textBytes(Iterable<String> values) {
        long bytes = 0;
        for (String value : values) bytes += 16L + 2L * value.length();
        return bytes;
    }

    private long weight(Key key, String name) {
        long base = 64L + key.length();
        byte[] value = store.get(key);
        long bytes = value == null ? 0 : base + value.length;
        if (lists.containsKey(name)) bytes += base + textBytes(lists.get(name));
        if (sets.containsKey(name)) bytes += base + textBytes(sets.get(name));
        if (blooms.containsKey(name)) bytes += base + blooms.get(name).sizeInBytes();
        if (windows.containsKey(name)) bytes += base + windows.get(name).weight();
        if (streams.containsKey(name)) {
            bytes += base;
            for (Entry e : streams.get(name)) bytes += 16 + textBytes(e.fields());
        }
        return bytes;
    }

    // The string commands are the hot path (memtier sends only SET and GET). They read their arguments as bytes, write
    // their reply straight into the output buffer and return null. Every other command goes through handleOther with
    // its arguments as Strings and returns its reply, or null when the client is now blocked.
    String handle(Args args, Connection c, Out out) {
        if (c.queue != null && !args.is(0, "MULTI") && !args.is(0, "EXEC") && !args.is(0, "DISCARD")) {
            c.queue.add(args.copy());
            return "+QUEUED\r\n";
        }
        if (args.is(0, "GET")) {
            byte[] value = get(args.key(1));
            if (value == null) {
                // Only a miss pays for the type check: a list, set or other non-string isn't nil, as in Redis.
                if (!type(args.string(1)).equals("none")) return WRONG_TYPE;
                out.put(NIL);
            } else {
                out.putBulk(value, 0, value.length);
            }
            return null;
        }
        if (args.is(0, "SET")) {
            // Options first, so a bad one leaves the key untouched (v1 stored the value, then failed on the option).
            long expiresAt = 0;
            boolean nx = false, xx = false, keepTtl = false, returnOld = false;
            for (int i = 3; i < args.size(); i++) {
                if (args.is(i, "GET")) {
                    returnOld = true;
                } else if (args.is(i, "NX") && !xx) {
                    nx = true;
                } else if (args.is(i, "XX") && !nx) {
                    xx = true;
                } else if (args.is(i, "KEEPTTL") && expiresAt == 0) {
                    keepTtl = true;
                } else if (expiresAt == 0 && !keepTtl && i + 1 < args.size()
                        && (args.is(i, "EX") || args.is(i, "PX") || args.is(i, "EXAT") || args.is(i, "PXAT"))) {
                    boolean seconds = args.is(i, "EX") || args.is(i, "EXAT");
                    boolean at = args.is(i, "EXAT") || args.is(i, "PXAT");
                    long amount = args.number(i + 1);
                    if (amount <= 0 || amount > MAX_EXPIRE / (seconds ? 1000 : 1)) return INVALID_EXPIRE;
                    long ms = seconds ? amount * 1000 : amount;
                    expiresAt = at ? ms : System.currentTimeMillis() + ms; // a time already past expires at once
                    i++;
                } else {
                    return SYNTAX_ERROR;
                }
            }
            Key key = args.key(1);
            int length = args.length(2);
            byte[] old = get(key);
            if (returnOld) {
                // Copied into the reply now, so reusing the old value's array below is still safe.
                if (old == null) out.put(NIL);
                else out.putBulk(old, 0, old.length);
            }
            if ((nx && old != null) || (xx && old == null)) {
                if (!returnOld) out.put(NIL);
                return null;
            }
            if (old != null && old.length == length) args.copyInto(2, old); // same size: reuse the array
            else if (old != null) store.replace(key, args.bytes(2));
            else store.put(key.copy(), args.bytes(2));
            if (!keepTtl && !expiries.isEmpty()) expiries.remove(key);
            if (expiresAt != 0) setExpiry(key, expiresAt);
            if (!returnOld) out.put(OK);
            return null;
        }
        if (args.is(0, "INCR") || args.is(0, "DECR") || args.is(0, "INCRBY") || args.is(0, "DECRBY")) {
            boolean by = args.is(0, "INCRBY") || args.is(0, "DECRBY");
            if (args.size() != (by ? 3 : 2)) {
                return "-ERR wrong number of arguments for '" + args.string(0).toLowerCase(Locale.ROOT) + "' command\r\n";
            }
            long step = by ? args.number(2) : 1;
            if (args.is(0, "DECR") || args.is(0, "DECRBY")) {
                if (step == Long.MIN_VALUE) return OVERFLOW;
                step = -step;
            }
            Key key = args.key(1);
            byte[] current = get(key);
            if (current == null && !type(args.string(1)).equals("none")) return WRONG_TYPE;
            long now, value;
            try {
                now = current == null ? 0 : Long.parseLong(new String(current, StandardCharsets.US_ASCII));
            } catch (NumberFormatException e) {
                return NOT_AN_INTEGER;
            }
            try {
                value = Math.addExact(now, step);
            } catch (ArithmeticException e) {
                return OVERFLOW;
            }
            byte[] digits = Long.toString(value).getBytes(StandardCharsets.US_ASCII);
            if (current == null) store.put(key.copy(), digits);
            else store.replace(key, digits);
            out.putInteger(value);
            return null;
        }
        if (args.is(0, "EXPIRE") || args.is(0, "PEXPIRE")) {
            boolean seconds = args.is(0, "EXPIRE");
            long amount = args.number(2);
            if (args.size() > 3) return SYNTAX_ERROR;
            Key key = args.key(1);
            if (get(key) == null && type(args.string(1)).equals("none")) {
                out.putInteger(0);
                return null;
            }
            if (Math.abs(amount) > MAX_EXPIRE / (seconds ? 1000 : 1)) {
                return "-ERR invalid expire time in '" + (seconds ? "expire" : "pexpire") + "' command\r\n";
            }
            if (amount <= 0) { // a time already past deletes the key, as in Redis
                delete(args.string(1));
            } else {
                setExpiry(key, System.currentTimeMillis() + (seconds ? amount * 1000 : amount));
            }
            out.putInteger(1);
            return null;
        }
        if (args.is(0, "PERSIST")) {
            args.check(1);
            Key key = args.key(1);
            boolean exists = get(key) != null || !type(args.string(1)).equals("none");
            boolean had = exists && !expiries.isEmpty() && expiries.remove(key) != null;
            out.putInteger(had ? 1 : 0);
            return null;
        }
        if (args.is(0, "BF.RESERVE")) {
            String key = args.string(1);
            purgeIfExpired(key);
            double rate;
            long capacity;
            try {
                rate = Double.parseDouble(args.string(2));
                capacity = args.number(3);
            } catch (NumberFormatException e) {
                return "-ERR bad error rate or capacity\r\n";
            }
            if (args.size() > 4) return SYNTAX_ERROR;
            if (!(rate > 0 && rate < 1)) return "-ERR (0 < error rate range < 1)\r\n";
            if (capacity <= 0 || capacity > MAX_BLOOM_CAPACITY) return "-ERR (capacity should be larger than 0)\r\n";
            if (!type(key).equals("none")) return "-ERR item exists\r\n";
            blooms.put(key, new Bloom(rate, capacity));
            out.put(OK);
            return null;
        }
        if (args.is(0, "BF.ADD") || args.is(0, "BF.MADD") || args.is(0, "BF.EXISTS") || args.is(0, "BF.MEXISTS")) {
            boolean add = args.is(0, "BF.ADD") || args.is(0, "BF.MADD");
            boolean many = args.is(0, "BF.MADD") || args.is(0, "BF.MEXISTS");
            args.check(2);
            if (!many && args.size() > 3) return "-ERR wrong number of arguments for '" + args.string(0).toLowerCase(Locale.ROOT)
                    + "' command\r\n";
            String key = args.string(1);
            purgeIfExpired(key);
            Bloom f = blooms.get(key);
            if (f == null && !type(key).equals("none")) return WRONG_TYPE;
            if (f == null && add) blooms.put(key, f = new Bloom(DEFAULT_BLOOM_RATE, DEFAULT_BLOOM_CAPACITY));
            if (many) out.put("*" + (args.size() - 2) + "\r\n");
            for (int i = 2; i < args.size(); i++) {
                boolean yes;
                if (f == null) yes = false;
                else if (add) yes = f.add(args.array(i), args.offset(i), args.length(i));
                else yes = f.mightContain(args.array(i), args.offset(i), args.length(i));
                out.putInteger(yes ? 1 : 0);
            }
            return null;
        }
        // BF.INFO key [CAPACITY | SIZE | FILTERS | ITEMS | EXPANSION] and BF.CARD key, answering as RedisBloom does.
        // A Gratis filter is one filter that doesn't grow, so FILTERS is 1 and EXPANSION is nil.
        if (args.is(0, "BF.INFO") || args.is(0, "BF.CARD")) {
            boolean card = args.is(0, "BF.CARD");
            if (args.size() != 2 && (card || args.size() != 3)) {
                return "-ERR wrong number of arguments for '" + args.string(0).toLowerCase(Locale.ROOT) + "' command\r\n";
            }
            String key = args.string(1);
            purgeIfExpired(key);
            Bloom f = blooms.get(key);
            if (f == null && !type(key).equals("none")) return WRONG_TYPE;
            if (card) {
                out.putInteger(f == null ? 0 : f.added);
                return null;
            }
            if (f == null) return "-ERR not found\r\n";
            if (args.size() == 3) {
                String field = args.string(2).toUpperCase(Locale.ROOT);
                switch (field) {
                    case "CAPACITY" -> out.putInteger(f.capacity);
                    case "SIZE" -> out.putInteger(f.sizeInBytes());
                    case "FILTERS" -> out.putInteger(1);
                    case "ITEMS" -> out.putInteger(f.added);
                    case "EXPANSION" -> out.put(NIL);
                    default -> {
                        return "-ERR Invalid information value\r\n";
                    }
                }
                return null;
            }
            out.put("*10\r\n");
            putSimple(out, "Capacity");
            out.putInteger(f.capacity);
            putSimple(out, "Size");
            out.putInteger(f.sizeInBytes());
            putSimple(out, "Number of filters");
            out.putInteger(1);
            putSimple(out, "Number of items inserted");
            out.putInteger(f.added);
            putSimple(out, "Expansion rate");
            out.put(NIL);
            return null;
        }
        // BF.SCANDUMP key iterator: one chunk of a filter, and the iterator for the next; [0, ""] when done. Start at 0.
        if (args.is(0, "BF.SCANDUMP")) {
            if (args.size() != 3) return "-ERR wrong number of arguments for 'bf.scandump' command\r\n";
            String key = args.string(1);
            purgeIfExpired(key);
            Bloom f = blooms.get(key);
            if (f == null) return type(key).equals("none") ? "-ERR not found\r\n" : WRONG_TYPE;
            long iterator = args.number(2);
            if (iterator < 0) return "-ERR invalid iterator\r\n";
            out.put("*2\r\n");
            if (iterator >= f.chunks()) {
                out.putInteger(0);
                out.putBulk(new byte[0], 0, 0);
            } else {
                byte[] chunk = f.chunk((int) iterator);
                out.putInteger(iterator + 1);
                out.putBulk(chunk, 0, chunk.length);
            }
            return null;
        }
        // BF.LOADCHUNK key iterator data: rebuilds a filter from BF.SCANDUMP's chunks, given in order with the iterator
        // that came with each; the first (the header) makes the filter, so the key must not exist yet.
        if (args.is(0, "BF.LOADCHUNK")) {
            if (args.size() != 4) return "-ERR wrong number of arguments for 'bf.loadchunk' command\r\n";
            String key = args.string(1);
            purgeIfExpired(key);
            long iterator = args.number(2);
            byte[] data = args.bytes(3);
            if (iterator == 1) {
                if (!type(key).equals("none")) return "-ERR item exists\r\n";
                Bloom f = Bloom.fromHeader(data);
                if (f == null) return "-ERR invalid header\r\n";
                blooms.put(key, f);
            } else {
                Bloom f = blooms.get(key);
                if (f == null) return type(key).equals("none") ? "-ERR not found\r\n" : WRONG_TYPE;
                if (iterator < 2 || iterator - 1 > Integer.MAX_VALUE || !f.load((int) (iterator - 1), data)) {
                    return "-ERR invalid chunk\r\n";
                }
            }
            out.put(OK);
            return null;
        }
        if (args.is(0, "EXPIRETIME") || args.is(0, "PEXPIRETIME")) {
            if (args.size() != 2) {
                return "-ERR wrong number of arguments for '" + args.string(0).toLowerCase(Locale.ROOT) + "' command\r\n";
            }
            Key key = args.key(1);
            long at;
            if (get(key) == null && type(args.string(1)).equals("none")) {
                at = -2;
            } else {
                Long expiresAt = expiries.isEmpty() ? null : expiries.get(key);
                at = expiresAt == null ? -1 : args.is(0, "PEXPIRETIME") ? expiresAt : expiresAt / 1000;
            }
            out.putInteger(at);
            return null;
        }
        // GETEX key [EX s | PX ms | EXAT t | PXAT t | PERSIST]: GET, then change the key's expiry.
        if (args.is(0, "GETEX")) {
            args.check(1);
            long expiresAt = 0;
            boolean persist = false;
            if (args.size() == 3 && args.is(2, "PERSIST")) {
                persist = true;
            } else if (args.size() == 4) {
                boolean seconds = args.is(2, "EX") || args.is(2, "EXAT"), at = args.is(2, "EXAT") || args.is(2, "PXAT");
                if (!seconds && !at && !args.is(2, "PX")) return SYNTAX_ERROR;
                long amount = args.number(3);
                if (amount <= 0 || amount > MAX_EXPIRE / (seconds ? 1000 : 1)) {
                    return "-ERR invalid expire time in 'getex' command\r\n";
                }
                long ms = seconds ? amount * 1000 : amount;
                expiresAt = at ? ms : System.currentTimeMillis() + ms;
            } else if (args.size() != 2) {
                return SYNTAX_ERROR;
            }
            Key key = args.key(1);
            byte[] value = get(key);
            if (value == null) {
                if (!type(args.string(1)).equals("none")) return WRONG_TYPE;
                out.put(NIL);
                return null;
            }
            out.putBulk(value, 0, value.length);
            if (persist && !expiries.isEmpty()) expiries.remove(key);
            if (expiresAt != 0) setExpiry(key, expiresAt);
            return null;
        }
        if (args.is(0, "TTL") || args.is(0, "PTTL")) {
            args.check(1);
            Key key = args.key(1);
            long left;
            if (get(key) == null && type(args.string(1)).equals("none")) {
                left = -2;
            } else {
                Long expiresAt = expiries.isEmpty() ? null : expiries.get(key);
                if (expiresAt == null) left = -1;
                else if (args.is(0, "PTTL")) left = expiresAt - System.currentTimeMillis();
                else left = (expiresAt - System.currentTimeMillis() + 500) / 1000;
            }
            out.putInteger(left);
            return null;
        }
        if (args.is(0, "STRLEN") || args.is(0, "GETDEL")) {
            if (args.size() != 2) {
                return "-ERR wrong number of arguments for '" + args.string(0).toLowerCase(Locale.ROOT) + "' command\r\n";
            }
            Key key = args.key(1);
            byte[] value = get(key);
            if (value == null && !type(args.string(1)).equals("none")) return WRONG_TYPE;
            if (args.is(0, "STRLEN")) {
                out.putInteger(value == null ? 0 : value.length);
            } else if (value == null) {
                out.put(NIL);
            } else {
                out.putBulk(value, 0, value.length); // copied into the reply before the key goes
                store.remove(key);
                if (!expiries.isEmpty()) expiries.remove(key);
            }
            return null;
        }
        if (args.is(0, "APPEND")) {
            if (args.size() != 3) return "-ERR wrong number of arguments for 'append' command\r\n";
            Key key = args.key(1);
            byte[] old = get(key);
            if (old == null && !type(args.string(1)).equals("none")) return WRONG_TYPE;
            byte[] tail = args.bytes(2);
            if (old == null) {
                store.put(key.copy(), tail);
                out.putInteger(tail.length);
            } else {
                byte[] joined = java.util.Arrays.copyOf(old, old.length + tail.length);
                System.arraycopy(tail, 0, joined, old.length, tail.length);
                store.replace(key, joined); // the key keeps its expiry, as in Redis
                out.putInteger(joined.length);
            }
            return null;
        }
        // Keys on several shards run with the others paused (see owner()), so each is read or written where it lives.
        if (args.is(0, "MGET")) {
            args.check(1);
            out.put("*" + (args.size() - 1) + "\r\n");
            for (int i = 1; i < args.size(); i++) {
                byte[] value = shardFor(args, i).get(args.key(i)); // a list or other non-string reads as nil, as in Redis
                if (value == null) out.put(NIL);
                else out.putBulk(value, 0, value.length);
            }
            return null;
        }
        // SUNION and SINTER key [key ...]: members in any, or in every, set. A missing key is an empty set.
        // SUNIONSTORE and SINTERSTORE destination key [key ...]: the same, written to destination (replacing whatever
        // was there; an empty result deletes it), answering its size. SINTERCARD numkeys key [key ...] [LIMIT n]: the
        // size of the intersection, stopping at n if n isn't 0.
        if (args.is(0, "SUNION") || args.is(0, "SINTER") || args.is(0, "SUNIONSTORE") || args.is(0, "SINTERSTORE")
                || args.is(0, "SINTERCARD")) {
            boolean store = args.is(0, "SUNIONSTORE") || args.is(0, "SINTERSTORE"), card = args.is(0, "SINTERCARD");
            boolean union = args.is(0, "SUNION") || args.is(0, "SUNIONSTORE");
            int first = store ? 2 : 1, end = args.size();
            long limit = 0;
            if (card) {
                long n;
                try {
                    n = Long.parseLong(args.string(1));
                } catch (NumberFormatException | IndexOutOfBoundsException e) {
                    return "-ERR numkeys should be greater than 0\r\n";
                }
                if (n <= 0) return "-ERR numkeys should be greater than 0\r\n";
                if (n > args.size() - 2) return "-ERR Number of keys can't be greater than number of args\r\n";
                first = 2;
                end = (int) (2 + n);
                if (args.size() == end + 2 && args.is(end, "LIMIT")) {
                    try {
                        limit = Long.parseLong(args.string(end + 1));
                    } catch (NumberFormatException e) {
                        return "-ERR LIMIT can't be negative\r\n";
                    }
                    if (limit < 0) return "-ERR LIMIT can't be negative\r\n";
                } else if (args.size() != end) {
                    return SYNTAX_ERROR;
                }
            }
            args.check(first);
            java.util.LinkedHashSet<String> result = null;
            for (int i = first; i < end; i++) {
                Shard owner = shardFor(args, i);
                String key = args.string(i);
                owner.purgeIfExpired(key);
                java.util.LinkedHashSet<String> set = owner.sets.get(key);
                if (set == null && !owner.type(key).equals("none")) return WRONG_TYPE;
                java.util.Set<String> members = set == null ? java.util.Set.of() : set;
                if (result == null) result = new java.util.LinkedHashSet<>(members);
                else if (union) result.addAll(members);
                else result.retainAll(members);
            }
            if (card) {
                out.putInteger(limit == 0 ? result.size() : Math.min(limit, result.size()));
            } else if (store) {
                Shard owner = shardFor(args, 1);
                String destination = args.string(1);
                owner.delete(destination);
                if (!result.isEmpty()) owner.sets.put(destination, result);
                out.putInteger(result.size());
            } else {
                out.put(array(List.copyOf(result)));
            }
            return null;
        }
        if (args.is(0, "MSET")) {
            if (args.size() < 3 || args.size() % 2 == 0) {
                return "-ERR wrong number of arguments for 'mset' command\r\n";
            }
            for (int i = 1; i < args.size(); i += 2) {
                Shard owner = shardFor(args, i);
                owner.delete(args.string(i)); // MSET replaces a key of any type, and drops its expiry, as in Redis
                owner.store.put(args.key(i).copy(), args.bytes(i + 1));
            }
            out.put(OK);
            return null;
        }
        if (args.is(0, "PING")) {
            out.put(PONG);
            return null;
        }
        if (args.is(0, "ECHO")) {
            args.check(1);
            out.putBulk(args.array(1), args.offset(1), args.length(1));
            return null;
        }
        if (args.is(0, "MULTI")) {
            if (c.queue != null) return "-ERR MULTI calls can not be nested\r\n";
            c.queue = new ArrayList<>();
            return "+OK\r\n";
        }
        if (args.is(0, "EXEC")) {
            List<Args> queued = c.queue;
            if (queued == null) return "-ERR EXEC without MULTI\r\n";
            c.queue = null;
            out.put("*" + queued.size() + "\r\n");
            executing = true;
            try {
                for (Args command : queued) run(command, c, out);
            } finally {
                executing = false;
            }
            return null;
        }
        if (args.is(0, "DISCARD")) {
            if (c.queue == null) return "-ERR DISCARD without MULTI\r\n";
            c.queue = null;
            return "+OK\r\n";
        }
        return handleOther(args.strings(), c);
    }

    private String incrementRing(List<String> command, String key, long window) {
        int buckets = Integer.parseInt(command.get(3));
        long at = System.currentTimeMillis(), by = 1;
        for (int i = 4; i < command.size(); i += 2) {
            if (i + 1 >= command.size()) return SYNTAX_ERROR;
            if ("AT".equalsIgnoreCase(command.get(i))) at = Long.parseLong(command.get(i + 1));
            else if ("BY".equalsIgnoreCase(command.get(i))) by = Long.parseLong(command.get(i + 1));
            else return SYNTAX_ERROR;
        }
        if (at < 0 || by <= 0) return "-ERR invalid event time or increment\r\n";
        Counter counter = windows.get(key);
        if (counter == null && !type(key).equals("none")) return WRONG_TYPE;
        if (counter != null && !(counter instanceof Ring)) return WRONG_TYPE;
        Ring ring = counter == null ? new Ring(window, buckets) : (Ring) counter;
        if (!ring.matches(window, buckets)) return "-ERR window configuration differs\r\n";
        long total = ring.add(at, by);
        if (counter == null) windows.put(key, ring);
        return ":" + total + "\r\n";
    }

    String handleOther(List<String> command, Connection c) {
        String name = command.get(0).toUpperCase(Locale.ROOT);
        if (command.size() > 1) purgeIfExpired(command.get(1));
        return switch (name) {
            case "TYPE" -> "+" + type(command.get(1)) + "\r\n";
            // WINCR key event-time-ms [BY n] [RETAIN ms]: n events (default 1) that happened at that time.
            case "WINCR" -> {
                String key = command.get(1);
                long at = Long.parseLong(command.get(2));
                if (command.size() >= 4 && !command.get(3).isEmpty()
                        && Character.isDigit(command.get(3).charAt(0))) yield incrementRing(command, key, at);
                long by = 1;
                Long retain = null;
                for (int i = 3; i < command.size(); i += 2) {
                    String option = command.get(i).toUpperCase(Locale.ROOT);
                    if (i + 1 >= command.size()) yield SYNTAX_ERROR;
                    if (option.equals("BY")) by = Long.parseLong(command.get(i + 1));
                    else if (option.equals("RETAIN")) retain = Long.parseLong(command.get(i + 1));
                    else yield SYNTAX_ERROR;
                }
                if (at < 0) yield "-ERR event time must not be negative\r\n";
                if (by <= 0) yield "-ERR BY must be positive\r\n";
                if (retain != null && retain <= 0) yield "-ERR RETAIN must be positive\r\n";
                if (!type(key).equals("none") && !windows.containsKey(key)) yield WRONG_TYPE;
                if (windows.get(key) instanceof Ring) yield WRONG_TYPE;
                Window w = (Window) windows.computeIfAbsent(key, k -> new Window());
                if (retain != null) w.retain = retain;
                if (!w.add(at, by)) yield "-ERR event is older than the window keeps\r\n";
                yield ":" + w.total + "\r\n";
            }
            // WCOUNT key from-ms to-ms: how many events happened in [from, to], by when they happened.
            case "WCOUNT" -> {
                String key = command.get(1);
                Counter counter = windows.get(key);
                if (counter == null && !type(key).equals("none")) yield WRONG_TYPE;
                if (command.size() == 2 || "AT".equalsIgnoreCase(command.get(2))) {
                    if (command.size() != 2 && command.size() != 4) yield SYNTAX_ERROR;
                    long at = command.size() == 2 ? System.currentTimeMillis() : Long.parseLong(command.get(3));
                    if (at < 0) yield "-ERR event time must not be negative\r\n";
                    if (counter instanceof Window) yield WRONG_TYPE;
                    yield ":" + (counter == null ? 0 : ((Ring) counter).count(at)) + "\r\n";
                }
                long from = Long.parseLong(command.get(2));
                long to = Long.parseLong(command.get(3));
                if (command.size() > 4) yield SYNTAX_ERROR;
                if (counter instanceof Ring) yield WRONG_TYPE;
                yield ":" + (counter == null ? 0 : ((Window) counter).count(from, to)) + "\r\n";
            }
            case "INFO" -> bulk(info(command.size() > 1 ? command.get(1).toLowerCase(Locale.ROOT) : "all"));
            // Counts keys still held, as Redis does: a string whose time is up counts until it is removed.
            case "DBSIZE" -> {
                long count = 0;
                for (Shard shard : all) count += shard.keyCount();
                yield ":" + count + "\r\n";
            }
            // Runs with the other shards paused, so it sees one moment of the whole keyspace. Like Redis, it walks every
            // key: for tests and debugging, not for a hot path.
            case "KEYS" -> {
                byte[] pattern = command.get(1).getBytes(StandardCharsets.UTF_8);
                List<String> found = new ArrayList<>();
                for (Shard shard : all) shard.keys(pattern, found);
                yield array(found);
            }
            // Each key is looked up on the shard that owns it: keys on several shards run with the others paused.
            case "DEL", "EXISTS" -> {
                command.get(1);
                long count = 0;
                for (String key : command.subList(1, command.size())) {
                    Shard owner = ownerOf(key);
                    if (name.equals("DEL") ? owner.delete(key) : !owner.type(key).equals("none")) count++;
                }
                yield ":" + count + "\r\n";
            }
            case "XADD" -> {
                List<Entry> stream = streams.getOrDefault(command.get(1), List.of());
                Entry last = stream.isEmpty() ? null : stream.get(stream.size() - 1);
                String[] id = command.get(2).equals("*") ? new String[] {String.valueOf(System.currentTimeMillis()), "*"} : command.get(2).split("-");
                long ms = Long.parseLong(id[0]);
                long seq = id[1].equals("*") ? nextSeq(last, ms) : Long.parseLong(id[1]);
                Entry entry = new Entry(ms, seq, List.copyOf(command.subList(3, command.size())));
                if (ms == 0 && seq == 0) yield "-ERR The ID specified in XADD must be greater than 0-0\r\n";
                if (last != null && (ms < last.ms() || (ms == last.ms() && seq <= last.seq()))) {
                    yield "-ERR The ID specified in XADD is equal or smaller than the target stream top item\r\n";
                }
                streams.computeIfAbsent(command.get(1), k -> new ArrayList<>()).add(entry);
                wake(command.get(1));
                yield bulk(entry.id());
            }
            case "XRANGE" -> {
                long[] start = parseId(command.get(2), 0);
                long[] end = parseId(command.get(3), Long.MAX_VALUE);
                List<Object> result = new ArrayList<>();
                for (Entry entry : streams.getOrDefault(command.get(1), List.of())) {
                    if (compare(entry, start) >= 0 && compare(entry, end) <= 0) result.add(List.of(entry.id(), entry.fields()));
                }
                yield array(result);
            }
            case "XREAD" -> {
                int s = 1;
                long block = -1;
                while (!command.get(s).equalsIgnoreCase("STREAMS")) {
                    if (command.get(s).equalsIgnoreCase("BLOCK")) block = Long.parseLong(command.get(s + 1));
                    s++;
                }
                int n = (command.size() - s - 1) / 2;
                List<String> keys = command.subList(s + 1, s + 1 + n);
                List<long[]> after = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    String id = command.get(s + 1 + n + i);
                    after.add(id.equals("$") ? lastId(keys.get(i)) : parseId(id, 0));
                }
                List<Object> result = xread(keys, after);
                if (!result.isEmpty()) yield array(result);
                if (block < 0 || executing) yield "*-1\r\n";
                for (String key : keys) {
                    if (ownerOf(key) != this) yield BLOCK_ACROSS_SHARDS;
                }
                long deadline = block == 0 ? Long.MAX_VALUE : System.currentTimeMillis() + block;
                readers.add(new Reader(c, List.copyOf(keys), after, deadline));
                c.blocked = true;
                yield null;
            }
            case "RPUSH" -> {
                List<String> list = lists.computeIfAbsent(command.get(1), k -> new ArrayList<>());
                list.addAll(command.subList(2, command.size()));
                String reply = ":" + list.size() + "\r\n";
                serve(command.get(1));
                yield reply;
            }
            case "LPUSH" -> {
                List<String> list = lists.computeIfAbsent(command.get(1), k -> new ArrayList<>());
                for (String value : command.subList(2, command.size())) list.add(0, value);
                String reply = ":" + list.size() + "\r\n";
                serve(command.get(1));
                yield reply;
            }
            case "LLEN" -> ":" + lists.getOrDefault(command.get(1), List.of()).size() + "\r\n";
            case "LPOP" -> {
                List<String> list = lists.get(command.get(1));
                boolean multiple = command.size() > 2;
                if (list == null || list.isEmpty()) yield multiple ? "*-1\r\n" : "$-1\r\n";
                int count = multiple ? Math.min(Integer.parseInt(command.get(2)), list.size()) : 1;
                List<String> popped = new ArrayList<>(list.subList(0, count));
                list.subList(0, count).clear();
                if (list.isEmpty()) removeList(command.get(1));
                yield multiple ? array(popped) : bulk(popped.get(0));
            }
            case "BLPOP" -> {
                String key = command.get(1);
                List<String> list = lists.get(key);
                if (list != null && !list.isEmpty()) {
                    String value = list.remove(0);
                    if (list.isEmpty()) removeList(key);
                    yield array(List.of(key, value));
                }
                if (executing) yield "*-1\r\n";
                double seconds = Double.parseDouble(command.get(2));
                long deadline = seconds == 0 ? Long.MAX_VALUE : System.currentTimeMillis() + (long) (seconds * 1000);
                blocked.computeIfAbsent(key, k -> new ArrayDeque<>()).add(new Waiter(c, deadline));
                c.blocked = true;
                yield null;
            }
            // Sets: SADD and SREM answer how many members they added or removed; a set that empties is gone, with its
            // expiry, as in Redis.
            case "SADD" -> {
                String key = command.get(1);
                command.get(2);
                if (!sets.containsKey(key) && !type(key).equals("none")) yield WRONG_TYPE;
                java.util.LinkedHashSet<String> set = sets.computeIfAbsent(key, k -> new java.util.LinkedHashSet<>());
                int added = 0;
                for (String member : command.subList(2, command.size())) if (set.add(member)) added++;
                yield ":" + added + "\r\n";
            }
            case "SREM" -> {
                String key = command.get(1);
                command.get(2);
                java.util.LinkedHashSet<String> set = sets.get(key);
                if (set == null) yield type(key).equals("none") ? ":0\r\n" : WRONG_TYPE;
                int removed = 0;
                for (String member : command.subList(2, command.size())) if (set.remove(member)) removed++;
                if (set.isEmpty()) {
                    sets.remove(key);
                    if (!expiries.isEmpty()) expiries.remove(Key.of(key));
                }
                yield ":" + removed + "\r\n";
            }
            case "SCARD", "SMEMBERS" -> {
                if (command.size() != 2) yield "-ERR wrong number of arguments for '" + name.toLowerCase(Locale.ROOT) + "' command\r\n";
                java.util.LinkedHashSet<String> set = sets.get(command.get(1));
                if (set == null && !type(command.get(1)).equals("none")) yield WRONG_TYPE;
                if (name.equals("SCARD")) yield ":" + (set == null ? 0 : set.size()) + "\r\n";
                yield array(set == null ? List.of() : List.copyOf(set));
            }
            case "SISMEMBER", "SMISMEMBER" -> {
                boolean many = name.equals("SMISMEMBER");
                if (command.size() < 3 || (!many && command.size() != 3)) {
                    yield "-ERR wrong number of arguments for '" + name.toLowerCase(Locale.ROOT) + "' command\r\n";
                }
                java.util.LinkedHashSet<String> set = sets.get(command.get(1));
                if (set == null && !type(command.get(1)).equals("none")) yield WRONG_TYPE;
                StringBuilder reply = new StringBuilder(many ? "*" + (command.size() - 2) + "\r\n" : "");
                for (String member : command.subList(2, command.size())) {
                    reply.append(set != null && set.contains(member) ? ":1\r\n" : ":0\r\n");
                }
                yield reply.toString();
            }
            case "LRANGE" -> {
                List<String> list = lists.getOrDefault(command.get(1), List.of());
                int start = Math.max(0, index(Integer.parseInt(command.get(2)), list.size()));
                int stop = Math.min(index(Integer.parseInt(command.get(3)), list.size()), list.size() - 1);
                yield array(start > stop ? List.of() : list.subList(start, stop + 1));
            }
            default -> "-ERR unknown command '" + command.get(0) + "'\r\n";
        };
    }

    List<Object> xread(List<String> keys, List<long[]> after) {
        List<Object> result = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            List<Object> entries = new ArrayList<>();
            for (Entry entry : stream(keys.get(i))) {
                if (compare(entry, after.get(i)) > 0) entries.add(List.of(entry.id(), entry.fields()));
            }
            if (!entries.isEmpty()) result.add(List.of(keys.get(i), entries));
        }
        return result;
    }

    void wake(String key) {
        Iterator<Reader> it = readers.iterator();
        while (it.hasNext()) {
            Reader reader = it.next();
            if (!reader.keys().contains(key)) continue;
            List<Object> result = xread(reader.keys(), reader.after());
            if (result.isEmpty()) continue;
            it.remove();
            answer(reader.client(), array(result));
        }
    }

    void serve(String key) {
        Deque<Waiter> waiting = blocked.getOrDefault(key, new ArrayDeque<>());
        List<String> list = lists.get(key);
        while (!waiting.isEmpty() && !list.isEmpty()) {
            Connection waiter = waiting.poll().client();
            if (answer(waiter, array(List.of(key, list.get(0))))) list.remove(0);
        }
        if (list.isEmpty()) removeList(key);
        if (waiting.isEmpty()) blocked.remove(key);
    }

    long nextTimeout() {
        long next = Long.MAX_VALUE;
        for (Deque<Waiter> waiting : blocked.values()) {
            for (Waiter waiter : waiting) next = Math.min(next, waiter.deadline());
        }
        for (Reader reader : readers) next = Math.min(next, reader.deadline());
        if (!deadlines.isEmpty()) next = Math.min(next, deadlines.peek().at());
        return next == Long.MAX_VALUE ? 0 : Math.max(1, next - System.currentTimeMillis());
    }

    void setExpiry(Key key, long at) {
        Key stored = key.copy();
        expiries.put(stored, at);
        deadlines.add(new Deadline(at, stored));
        if (deadlines.size() > 64 && deadlines.size() > 2 * expiries.size()) {
            deadlines.clear();
            for (Map.Entry<Key, Long> e : expiries.entrySet()) deadlines.add(new Deadline(e.getValue(), e.getKey()));
        }
    }

    // Frees keys whose time is up, of any type, at most a bounded number per pass so a mass expiry can't stall the
    // loop.
    private void freeExpired(long now) {
        for (int budget = 1000; budget > 0 && !deadlines.isEmpty() && deadlines.peek().at() <= now; budget--) {
            Deadline d = deadlines.poll();
            Long current = expiries.get(d.key());
            if (current != null && current == d.at()) {
                if (memory != null) memory.remove(d.key());
                store.remove(d.key());
                expiries.remove(d.key());
                removeOtherTypes(new String(d.key().toBytes(), StandardCharsets.UTF_8));
            }
        }
        if (expiries.isEmpty()) deadlines.clear();
    }

    void expire() {
        long now = System.currentTimeMillis();
        freeExpired(now);
        Iterator<Deque<Waiter>> queues = blocked.values().iterator();
        while (queues.hasNext()) {
            Deque<Waiter> waiting = queues.next();
            Iterator<Waiter> waiters = waiting.iterator();
            while (waiters.hasNext()) {
                Waiter waiter = waiters.next();
                if (now >= waiter.deadline()) {
                    waiters.remove();
                    answer(waiter.client(), "*-1\r\n");
                }
            }
            if (waiting.isEmpty()) queues.remove();
        }
        Iterator<Reader> it = readers.iterator();
        while (it.hasNext()) {
            Reader reader = it.next();
            if (now >= reader.deadline()) {
                it.remove();
                answer(reader.client(), "*-1\r\n");
            }
        }
    }

    // Answers a blocked client (served, or timed out) and unblocks it. The reply goes into its output buffer now; the
    // commands it sent while blocked run later in this loop pass, so their replies follow it. Returns false if the
    // client is already gone.
    boolean answer(Connection client, String response) {
        if (!client.channel.isOpen()) return false;
        client.blocked = false;
        if (client.home == this) {
            client.out.put(response);
            markPending(client);
            resumed.add(client);
        } else {
            client.reply.put(response); // after the replies of the commands before it in its run
            sendHome(client);
        }
        return true;
    }

    // Writes as much of the client's queued replies as the socket takes. While some are left, the client is watched for
    // OP_WRITE instead of OP_READ: it gets no new commands read until it has read its replies, which bounds the buffer.
    private void flush(Connection c) {
        if (!c.key.isValid()) return;
        ByteBuffer out = c.out.buf.flip();
        try {
            c.channel.write(out);
        } catch (IOException e) {
            out.clear();
            close(c);
            return;
        }
        out.compact();
        c.key.interestOps(out.position() > 0 ? SelectionKey.OP_WRITE : SelectionKey.OP_READ);
    }

    static long[] parseId(String id, long defaultSeq) {
        if (id.equals("-")) return new long[] {0, 0};
        if (id.equals("+")) return new long[] {Long.MAX_VALUE, Long.MAX_VALUE};
        String[] parts = id.split("-");
        return new long[] {Long.parseLong(parts[0]), parts.length > 1 ? Long.parseLong(parts[1]) : defaultSeq};
    }

    // The shard that owns a key. Commands only touch keys on their own shard, except while running across shards.
    Shard ownerOf(String key) {
        return all.length == 1 ? this : all[Slots.slot(key.getBytes(StandardCharsets.UTF_8)) % all.length];
    }

    List<Entry> stream(String key) {
        return ownerOf(key).streams.getOrDefault(key, List.of());
    }

    long[] lastId(String key) {
        List<Entry> stream = stream(key);
        if (stream.isEmpty()) return new long[] {0, 0};
        Entry last = stream.get(stream.size() - 1);
        return new long[] {last.ms(), last.seq()};
    }

    static int compare(Entry entry, long[] id) {
        return entry.ms() != id[0] ? Long.compare(entry.ms(), id[0]) : Long.compare(entry.seq(), id[1]);
    }

    static long nextSeq(Entry last, long ms) {
        if (last != null && last.ms() == ms) return last.seq() + 1;
        return ms == 0 ? 1 : 0;
    }

    String type(String key) {
        purgeIfExpired(key);
        if (get(Key.of(key)) != null) return "string";
        if (lists.containsKey(key)) return "list";
        if (streams.containsKey(key)) return "stream";
        if (windows.containsKey(key)) return "window";
        if (blooms.containsKey(key)) return "MBbloom--";
        if (sets.containsKey(key)) return "set";
        return "none";
    }

    // Adds this shard's live keys that match the pattern, skipping string keys whose time is up.
    void keys(byte[] pattern, List<String> found) {
        long now = System.currentTimeMillis();
        for (Key key : store.keySet()) {
            Long expiresAt = expiries.isEmpty() ? null : expiries.get(key);
            if (expiresAt != null && now >= expiresAt) continue;
            byte[] name = key.toBytes();
            if (Glob.matches(pattern, name)) found.add(new String(name, StandardCharsets.UTF_8));
        }
        for (Map<String, ?> other : List.of(lists, streams, windows, blooms, sets)) {
            for (String name : other.keySet()) {
                if (!expiries.isEmpty()) {
                    Long expiresAt = expiries.get(Key.of(name));
                    if (expiresAt != null && now >= expiresAt) continue;
                }
                if (Glob.matches(pattern, name.getBytes(StandardCharsets.UTF_8))) found.add(name);
            }
        }
    }

    // INFO's text, in Redis's layout: "# Section" headers, field:value lines, CRLF line ends. Sections are the ones
    // Redis tools read most; the field names match Redis's where the meaning does.
    String info(String section) {
        boolean all = section.equals("all") || section.equals("everything") || section.equals("default");
        long clients = 0, received = 0, commands = 0, keys = 0, expires = 0;
        for (Shard shard : this.all) {
            clients += shard.connectedClients.get();
            received += shard.connectionsReceived.get();
            commands += shard.commandsProcessed;
            keys += shard.keyCount();
            expires += shard.expiries.size();
        }
        StringBuilder out = new StringBuilder();
        if (all || section.equals("server")) {
            out.append("# Server\r\n").append("gratis_version:2\r\n")
                    .append("process_id:").append(ProcessHandle.current().pid()).append("\r\n")
                    .append("shards:").append(this.all.length).append("\r\n")
                    .append("uptime_in_seconds:").append((System.currentTimeMillis() - STARTED) / 1000).append("\r\n")
                    .append("java_version:").append(Runtime.version()).append("\r\n\r\n");
        }
        if (memory != null && (all || section.equals("memory"))) {
            long used = 0, limit = 0, evicted = 0;
            for (Shard shard : this.all) {
                used += shard.memory.used;
                limit += shard.memory.limit;
                evicted += shard.memory.evicted;
            }
            out.append("# Memory\r\n").append("used_memory_dataset:").append(used)
                    .append("\r\nmaxmemory:").append(limit).append("\r\nevicted_keys:").append(evicted).append("\r\n\r\n");
        }
        if (all || section.equals("clients")) {
            out.append("# Clients\r\n").append("connected_clients:").append(clients).append("\r\n\r\n");
        }
        if (all || section.equals("stats")) {
            out.append("# Stats\r\n").append("total_connections_received:").append(received).append("\r\n")
                    .append("total_commands_processed:").append(commands).append("\r\n\r\n");
        }
        if ((all || section.equals("keyspace")) && keys > 0) {
            out.append("# Keyspace\r\n").append("db0:keys=").append(keys).append(",expires=").append(expires)
                    .append("\r\n\r\n");
        } else if (section.equals("keyspace")) {
            out.append("# Keyspace\r\n\r\n");
        }
        return out.toString();
    }

    // Keys of every type this shard holds, expired ones not yet freed included.
    long keyCount() {
        return store.size() + lists.size() + streams.size() + windows.size() + blooms.size() + sets.size();
    }

    // Removes a key of any type from this shard, with its expiry. A client blocked on a deleted list or stream stays
    // blocked.
    boolean delete(String name) {
        Key key = Key.of(name);
        if (memory != null) memory.remove(key);
        boolean found = get(key) != null;
        if (found) store.remove(key);
        if (!expiries.isEmpty()) expiries.remove(key);
        return removeOtherTypes(name) || found;
    }

    private boolean removeOtherTypes(String name) {
        boolean found = false;
        if (lists.remove(name) != null) found = true;
        if (streams.remove(name) != null) found = true;
        if (windows.remove(name) != null) found = true;
        if (blooms.remove(name) != null) found = true;
        if (sets.remove(name) != null) found = true;
        return found;
    }

    // A list that empties is gone, and so is its expiry: a new list under the name starts without one, as in Redis.
    private void removeList(String name) {
        lists.remove(name);
        if (!expiries.isEmpty()) expiries.remove(Key.of(name));
    }

    // Deletes a non-string key whose time is up before a command reads it; strings do this in get().
    void purgeIfExpired(String name) {
        if (expiries.isEmpty()) return;
        Long at = expiries.get(Key.of(name));
        if (at != null && System.currentTimeMillis() >= at) delete(name);
    }

    // The value of a string key, deleting it first if its time is up (expiry is still lazy, as in v1).
    byte[] get(Key key) {
        if (!expiries.isEmpty()) {
            Long expiresAt = expiries.get(key);
            if (expiresAt != null && System.currentTimeMillis() >= expiresAt) {
                if (memory != null) memory.remove(key);
                store.remove(key);
                expiries.remove(key);
            }
        }
        return store.get(key);
    }

    private static void putSimple(Out out, String text) {
        out.put("+" + text + "\r\n");
    }

    static String bulk(String value) {
        return "$" + value.getBytes(StandardCharsets.UTF_8).length + "\r\n" + value + "\r\n";
    }

    static int index(int value, int size) {
        return value < 0 ? size + value : value;
    }

    static String array(List<?> values) {
        StringBuilder out = new StringBuilder("*" + values.size() + "\r\n");
        for (Object value : values) out.append(value instanceof List<?> list ? array(list) : bulk((String) value));
        return out.toString();
    }
}
