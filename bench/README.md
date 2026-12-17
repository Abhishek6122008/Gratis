# Benchmarks

Gratis at any git ref against Redis and Valkey, with memtier_benchmark, one server at a time.

```sh
bench/run.sh gratis@39f0113 gratis@HEAD redis valkey      # about 20 minutes per target with the defaults
.venv/bin/python bench/report.py bench/results/<run>    # report.md + charts in that directory (needs matplotlib)
```

- **Targets.** `gratis@REF` builds an image from that ref's sources with `build-image.sh` (an archive of committed Java sources, JDK 25
  pinned by digest, `-Xms1g -Xmx1g`). Options after a comma: `shards=N` starts it with `--shards N`, and `zgc` uses
  generational ZGC instead of G1, as in `gratis@v2,shards=4,zgc`. `redis` and `valkey` are pinned by digest in
  `run.sh`, with persistence off (`--save "" --appendonly no`), because Gratis has none.
- **Same limits for everyone.** The server gets CPUs `2,3,6,7` (two physical cores on the i5-10300H) and 4 GB.
  memtier gets `0,1,4,5`. Both are containers on one Docker bridge network, so the network path is the same too.
- **Workload.** 100,000 keys, 100-byte values, SET:GET 1:10, uniform random keys. Before measuring, every key is
  written once (so GETs hit) and a 10-second warm-up runs (so the JIT has compiled the hot paths).
- **Matrix.** 1, 4, 16, 64 and 256 connections (up to 4 memtier threads), pipeline 1 and 16, 5 runs of 20 seconds
  each, interleaved: every target is started first, then each run number goes round all targets in turn, so a
  slow stretch on the laptop hits all of them alike. The report gives the median and the min–max spread of the 5 runs, plus p50, p99 and p99.9 latency.
- **Output.** `bench/results/<UTC time>/`, which git ignores: memtier JSON and HDR histograms per run, logs,
  `meta.txt` (every version, digest and setting), and after `report.py`, `report.md` and PNG charts.
- memtier only sends `SET` and `GET`, and the readiness check sends `PING`, so Gratis needed no new commands.

## Why there are no numbers for `v1-baseline` itself

memtier closes its connections with a TCP reset. Gratis at `v1-baseline` dies on the first reset
(`IOException: Connection reset by peer` escapes the selector loop), so it stops at the end of the fill step, before
the first measured run. `run.sh` reports that and moves on.

The v1 numbers therefore come from `39f0113`: `v1-baseline` plus the Maven wrapper, tests, docs and two crash fixes
(`cef3940` bad commands, `ff157df` client resets). Neither fix touches the per-command hot path: one adds a `try`
around each command, the other moves the read into its own method. Every later speed-up is measured against
`39f0113`.

## Caveats

- This is a laptop: the CPU governor is `powersave` with turbo on, and nothing else is stopped during a run. The
  5-run spread is there to show how much that matters.
- Client and server share one machine, so the client's CPU use can limit the result at high connection counts.

## Profiling

```sh
PYTHON=.venv/bin/python bench/profile.sh 39f0113 16 64    # ref, pipeline depth, connections
```

Runs one target under one memtier load (fill and warm-up first, then 30 s recorded) and records it with JDK Flight
Recorder. Recording uses JDK 25's CPU-time sampler (`jdk.CPUTimeSample`, 1 ms) plus allocation samples and GC
pauses. Output in `bench/results/profile-<sha>-p<P>-c<C>/`: `profile.jfr`, CPU and allocation flame graphs
(`flame-*.svg`, drawn by `flamegraph.py`, with their top frames in `flame-*.txt`), and the JDK's own `jfr view`
summaries (`view-*.txt`).

- The recording costs a lot of throughput (218k against 513k ops/s at pipeline 16 and 64 connections, Day 3), so a
  profile shows *where* the time goes, not how fast the code is. The numbers come from `run.sh`.
- Allocation samples are weighted by the bytes allocated since the previous sample, so a few large allocations right
  after the recording starts (each connection's 64 KB buffer) come out far heavier than they are.
- async-profiler would also show native and kernel frames. JFR stops at the Java frame that makes the system call
  (`SocketDispatcher.write0`), which is enough to see the cost of each call.

See the [six-target mixed workload](day30.md) for throughput and tail latency, including where Redis wins.

## Record the engine comparison in 90 seconds

From a fresh checkout with full history, Docker and JDK 25, run the following
off camera. Set SERVER_CPUS and CLIENT_CPUS to disjoint CPU lists if needed.

```bash
./mvnw -B clean verify
bench/demo.sh prepare
bench/demo.sh 1
bench/demo.sh 16
```

Prepare builds committed sources at 39f0113 and HEAD, runs the pinned Redis
client against each target in turn, and saves quick.csv and throughput.svg
under bench/results/demo. This is a replay of those runs. Use the actual
tables when narrating. The server has the default single shard and no memory
limit. This workload measures throughput with no eviction pressure.

| Time | Screen and narration |
|---|---|
| 0–15 s | Open the SVG. “I built the server in Java. The same Redis client sends 300,000 operations per command, 100-byte values, 50 connections and 100,000 random keys.” |
| 15–35 s | Run `bench/demo.sh 1`. Read GET medians and ranges for v2 and Redis. Point out overlapping ranges. “One command per round trip leaves the client waiting on the network.” |
| 35–55 s | Run `bench/demo.sh 16` alongside the first table. Compare v1, v2 and Redis SET rates. “The client sends 16 commands before waiting. Look at what happened to v1.” |
| 55–75 s | Open `Shard.process` and `markPending`. “The event loop parses a run of commands and buffers replies. It can drain writes together and resume after partial writes.” |
| 75–90 s | Return to both tables. “These are five-run medians on one machine. Redis can win at other connection counts. For mixed traffic I use a separate interleaved memtier comparison.” |

### Recorded quick check

2026-12-16 on an i5-10300H, server CPUs 2,3 and client CPUs 0,1.
`bench/demo.sh prepare` with HEAD accc5ed. Five runs, ops/s, median (min–max).
Local background activity included a Kafka integration test during v1.
These are separate SET and GET runs. The client and workload differ from memtier.

| Pipeline | Command | v1 with crash fixes | Gratis accc5ed | Redis 8 |
|---|---|---:|---:|---:|
| 1 | GET | 111,899 (110,011–112,613) | 121,017 (119,952–121,902) | 117,463 (115,296–121,359) |
| 1 | SET | 115,252 (113,250–117,878) | 122,050 (118,765–124,224) | 120,144 (119,522–127,065) |
| 16 | GET | 19,776 (19,673–19,906) | 1,351,351 (1,315,790–1,395,349) | 898,204 (867,052–909,091) |
| 16 | SET | 19,356 (19,312–19,370) | 1,171,875 (1,127,820–1,190,476) | 937,500 (911,854–952,381) |

**Resume bullet** — Built a Java 25 RESP server with sharded event loops and
batched replies, measuring 1.35M GET/s and 1.17M SET/s at pipeline depth 16
in separate five-run local tests with 50 clients.

### Parser check on December 18

The parser from 931ee98 processed a batch of 16 commands in 506 ns
(491–517), versus 2,663 ns (2,538–2,783) for the bundled v1 parser.
Normalized allocation was 0.0035 (0.0034–0.0036) versus 8,808.02
(8,808.02–8,808.02) bytes per batch. These are medians and ranges of
five fork medians on Zulu 25.0.4.1+1. Each fork has five one-second
warm-ups and five one-second measurements. Sockets and command execution
are excluded. Tiny nonzero allocation estimates include profiler overhead.

```bash
mkdir -p bench/results
JAVA_HOME=~/.jdks/zulu-25 bench/jmh.sh ParseBenchmark -prof gc -f 5 -rf json -rff bench/results/jmh.json
python3 - <<'PYTHON'
import json, statistics
with open("bench/results/jmh.json") as f:
    for case in json.load(f):
        print(case["benchmark"])
        for metric in [case["primaryMetric"], case["secondaryMetrics"]["gc.alloc.rate.norm"]]:
            forks = list(map(statistics.median, metric["rawData"]))
            print(metric["scoreUnit"], statistics.median(forks), min(forks), max(forks))
PYTHON
```

See [cache-aside replay](eviction.md) for hit rates by memory budget.

See [event-time counters](windows.md) for the Redis sorted-set comparison.
