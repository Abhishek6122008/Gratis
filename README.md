# redis-java

Building my own Redis from scratch in Java 😈

## Run

```sh
./mvnw -B package
java -cp target/classes Main            # port 6379
java -cp target/classes Main --port 6380
```

## Commands

- Strings: `GET`, `SET` (with `NX`, `XX`, `EX`, `PX`), `INCR`
- Keys: `DEL`, `EXISTS`, `TTL`, `PTTL`, `TYPE`
- Lists: `RPUSH`, `LPUSH`, `LPOP`, `BLPOP`, `LLEN`, `LRANGE`
- Streams: `XADD`, `XRANGE`, `XREAD` (with `BLOCK`)
- Transactions: `MULTI`, `EXEC`, `DISCARD`
- `PING`, `ECHO`

Expired keys are removed when they are next read, not in the background.

## Test

```sh
./mvnw -B verify
```

The tests start a real server on a free port for each test and talk to it over a socket. Needs JDK 25.
