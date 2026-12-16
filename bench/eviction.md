# Cache-aside replay

With Zulu 25, curl and sha256sum, run from a clean checkout.

```bash
export JAVA_HOME=$HOME/.jdks/zulu-25
./mvnw -B clean verify
bench/trace.sh
```

The script verifies [Twitter cluster001](https://github.com/twitter/cache-trace/tree/master/samples/2020Mar)
before reading its first 100,000 rows. Keep GET and GETS with known positive
value sizes. This excludes original misses of unknown size, writes and TTLs.
The workload is a read-only projection with selection bias toward hot keys.
Don't extrapolate to the original cluster or treat the result as network throughput.

Each run starts empty. A miss loads the object immediately. A hit refreshes
the observed size. Charge 64 bytes plus key and value lengths, like a Gratis
string on one shard. An external set tracks membership while the production
policy chooses victims. Heap overhead, including policy metadata, is excluded.
The CSV gives median and extreme hit counts over five runs per budget.

## 17 December 2026 · 98,979 reads

| KiB | Sampled LRU hit % (median, min–max) | S3-FIFO hit % (all five) |
|---:|---:|---:|
| 32 | 30.10 (30.06–30.21) | 23.15 |
| 64 | 40.56 (40.52–40.62) | 37.33 |
| 128 | 54.50 (54.42–54.54) | 57.01 |
| 256 | 71.90 (71.79–71.97) | 75.96 |
| 512 | 86.86 (86.84–86.96) | 89.27 |
| 1024 | 94.42 (94.38–94.46) | 94.91 |
| 2048 | 95.95 (95.95–95.95) | 95.95 |

## S3-FIFO

Use `--maxmemory 262144 --eviction s3fifo` for a 256 KiB server or run
`bench/trace.sh s3fifo` for the same seven replay budgets. Sampled LRU remains
the default. Each shard gives new keys a small FIFO targeting 10% of its
byte budget. At eviction two or more hits promote the head to the main FIFO.
Otherwise only its key and old weight survive in a ghost queue capped at
90% by old weights. A ghost refetch enters main directly. Main entries can
earn up to three more trips around the queue. Each trip consumes one hit.
Linked hash maps allow deletion and expiry without scanning the queues.

S3-FIFO wins from 128 through 1024 KiB. LRU wins below that range and the two tie at 2048 KiB.
