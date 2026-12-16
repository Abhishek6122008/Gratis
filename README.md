# Gratis

A Redis-compatible server written from scratch in Java 25, with no dependencies: the RESP protocol, strings, lists, sets, streams, Bloom filters, expiry, transactions and sharding across event loops, plus windowed counters Redis doesn't have. It started as "building my own Redis" and is now what [MeshLedger](https://github.com/Abhishek6122008/MeshLedger) runs its exactly-once claims, risk counters and blocklist on.

![Throughput against Redis 8](docs/img/throughput.svg)

Pipelined, Gratis v2 keeps up with Redis 8 (SET 1.46M against 1.19M ops/s, GET 1.19M against 1.09M); one command at a time it reaches about 80% of Redis (103 to 106k against 131 to 139k). The v1 server it began as managed 18 to 23k ops/s pipelined, five times slower than without pipelining.

How that was measured, so you can weigh it: `bench/quick.sh` (redis-benchmark from the Redis image, 50 connections, 100-byte values, 100,000 random keys, 3 runs each), with the server on two CPUs and the client on two others, in a 4-vCPU cloud container. Gratis ran with its default single shard (one event-loop thread, like Redis); its JVM's garbage collector and compiler can use the second CPU, which Redis doesn't need. For the careful comparison (memtier, 1 to 256 connections, Valkey too) see [bench/README.md](bench/README.md).

What MeshLedger measured with it:
- **Exactly once across 3 replicas** with the claims on Gratis: 500 payments × 3 copies, 500 ledger rows, books balanced.
- **Claim latency** in the reconnect storm: p50 13.0 ms on Gratis against 13.5 ms on Redis.
- **Risk counters** (`WINCR`/`WCOUNT` and sets): 0.37 ms per payment, after `TCP_NODELAY` cut a 40 ms stall to nothing.
- **Blocklist** built with `BF.MADD` and shipped with `BF.SCANDUMP`: a Java copy of the filter gives identical bytes.

## How it works

```mermaid
flowchart LR
    C1["Clients"] --> A["Shard 0<br/>accepts, deals connections out"]
    A --> S0["Shard 0 loop"] & S1["Shard 1 loop"] & SN["Shard N loop"]
    S0 --- K0[("its keys:<br/>strings, lists, sets,<br/>streams, Bloom filters,<br/>windows, expiries")]
    S1 --- K1[("its keys")]
    SN --- KN[("its keys")]
    S0 -. "command for another shard's key:<br/>handed over, answered there" .-> S1
```

Each shard is one thread with its own selector and its own keys, picked by the key's hash slot, so a command never takes a lock on the way. A connection lives on one shard; a command for a key elsewhere is handed to the shard that owns it, and a command over several shards' keys (`MGET`, `SUNION`, `MULTI`/`EXEC`) runs with the others paused. Replies are buffered per connection and flushed once per loop pass, which is what makes pipelining fast. [docs/ARCHITECTURE-v1.md](docs/ARCHITECTURE-v1.md) describes where it started.

## Run

```sh
./mvnw -B package
java -cp target/classes Main            # port 6379
java -cp target/classes Main --port 6380
```

## Commands

- Strings: `GET`, `SET` (with `NX`, `XX`, `GET`, `EX`, `PX`, `EXAT`, `PXAT`, `KEEPTTL`), `MGET`, `MSET`, `APPEND`, `STRLEN`, `GETDEL`, `GETEX`, `INCR`, `INCRBY`, `DECR`, `DECRBY`
- Keys: `DEL`, `EXISTS`, `KEYS`, `DBSIZE`, `TYPE`, `EXPIRE`, `PEXPIRE`, `PERSIST`, `TTL`, `PTTL`, `EXPIRETIME`, `PEXPIRETIME`
- Lists: `RPUSH`, `LPUSH`, `LPOP`, `BLPOP`, `LLEN`, `LRANGE`
- Sets: `SADD`, `SREM`, `SCARD`, `SMEMBERS`, `SISMEMBER`, `SMISMEMBER`, `SUNION`, `SINTER`, `SUNIONSTORE`, `SINTERSTORE`, `SINTERCARD` (across shards too)
- Streams: `XADD`, `XRANGE`, `XREAD` (with `BLOCK`)
- Bloom filters: `BF.RESERVE key error-rate capacity`, `BF.ADD`, `BF.MADD`, `BF.EXISTS`, `BF.MEXISTS`, `BF.INFO`, `BF.CARD`, answering as RedisBloom does, and `BF.SCANDUMP` / `BF.LOADCHUNK` to copy a filter in chunks (Gratis's own format: a dump loads into Gratis, not RedisBloom). A filter doesn't grow: past its capacity the false-positive rate climbs.
- Windowed counters (Gratis only): `WINCR key event-time-ms [BY n] [RETAIN ms]`, `WCOUNT key from-ms to-ms`. Events count by when they happened, not when they arrived; each key keeps `RETAIN` ms (default 24 h) behind its newest event.
- Fixed-size counters: `WINCR key windowMs buckets [BY n] [AT ms]`, `WCOUNT key [AT ms]`.
  Omit AT for server time. Use 1–65,536 equal-width buckets dividing a positive
  window exactly. The first write fixes the mode and size until deletion.
  For example, `WINCR alice 60000 60 AT 120100` increments the second starting
  at 120000. The reply totals the newest second and 59 preceding seconds.
  An event before second 61 is now too late. WCOUNT sums retained buckets
  ending with the entire second containing AT, including any later events
  within that second. Historical queries cannot recover discarded buckets.
  Reads leave the high-water mark alone. One ring uses two longs per bucket
  and scans at most that many buckets per command. MeshLedger uses the exact
  range mode above for signed payments.
- Transactions: `MULTI`, `EXEC`, `DISCARD`
- `PING`, `ECHO`, `INFO` (sections server, clients, stats and keyspace, summed over every shard)

Keys of every type can expire. Expired keys are freed in the background, soonest first, as well as when they are read.

## Test

```sh
./mvnw -B verify
```

The tests start a real server on a free port for each test and talk to it over a socket. Needs JDK 25.

## Reproduce the chart

```sh
bash bench/build-image.sh 39f0113            # prints gratis:39f0113 (v1, measured)
bash bench/build-image.sh HEAD               # prints gratis:<sha>
bash bench/quick.sh gratis:39f0113 gratis:<sha> redis > quick.csv
python3 bench/quick_chart.py quick.csv docs/img/throughput.svg "v1 (39f0113)=gratis:39f0113" "Gratis v2 (<sha>)=gratis:<sha>" "Redis 8=redis"
```

## Bounded cache

Run `java -cp target/classes Main --maxmemory 1048576` for a 1 MiB dataset budget.
Zero (the default) disables accounting and eviction. Use a separate, unlimited instance
for MeshLedger claims, counters and filters. Eviction can discard any key with or without a TTL.

Each shard gets an equal share (extra bytes go to the first shards). After each command,
including each command inside EXEC, the owner evicts until within budget. A write can succeed
and immediately disappear, particularly if larger than a shard's share. By default each victim is the
least recently touched of five random draws with replacement, or the oldest of all keys
when there are five or fewer. XREAD and SINTERCARD don't refresh recency.
`INFO memory` on a bounded instance reports maxmemory, used_memory_dataset and evicted_keys.

This is a reproducible weight for cache experiments. Budget separately for JVM overhead,
temporary allocations, clients, expiry queues and policy metadata. Charge 64 bytes plus
key bytes per value, then raw string or Bloom bytes, 32 per exact timestamp or 16 per ring bucket,
16 per stream entry and 16 plus twice the Java character count per list element, set member
or stream field/value. Bounded mode rescans touched collections to compute their weight.
Large writes allocate before eviction, so size the heap for peak requests too.


For bounded caches, choose `--eviction lru` (default), `s3fifo` or `learned`.
[Five-run eviction comparison](bench/eviction.md) · [Ring vs Redis sorted sets](bench/windows.md)

![Cache hit rates across seven budgets](docs/img/eviction.svg)
