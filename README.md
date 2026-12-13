# redis-java

Building my own Redis from scratch in Java 😈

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
- Transactions: `MULTI`, `EXEC`, `DISCARD`
- `PING`, `ECHO`, `INFO` (sections server, clients, stats and keyspace, summed over every shard)

Keys of every type can expire. Expired keys are freed in the background, soonest first, as well as when they are read.

## Test

```sh
./mvnw -B verify
```

The tests start a real server on a free port for each test and talk to it over a socket. Needs JDK 25.
