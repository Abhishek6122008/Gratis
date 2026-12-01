# redis-java

Building my own Redis from scratch in Java 😈

## Run

```sh
./mvnw -B package
java -cp target/classes Main            # port 6379
java -cp target/classes Main --port 6380
```

## Commands

- Strings: `GET`, `SET` (with `NX`, `XX`, `GET`, `EX`, `PX`, `EXAT`, `PXAT`, `KEEPTTL`), `INCR`
- Keys: `DEL`, `EXISTS`, `KEYS`, `DBSIZE`, `TYPE`, `EXPIRE`, `PEXPIRE`, `PERSIST`, `TTL`, `PTTL`
- Lists: `RPUSH`, `LPUSH`, `LPOP`, `BLPOP`, `LLEN`, `LRANGE`
- Streams: `XADD`, `XRANGE`, `XREAD` (with `BLOCK`)
- Transactions: `MULTI`, `EXEC`, `DISCARD`
- `PING`, `ECHO`

Expired string keys are freed in the background, soonest first, as well as when they are read.

## Test

```sh
./mvnw -B verify
```

The tests start a real server on a free port for each test and talk to it over a socket. Needs JDK 25.
