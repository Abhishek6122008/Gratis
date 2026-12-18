# Cache-aside replay

With Zulu 25.0.4.1+1, curl and sha256sum, run from a clean checkout.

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

## 19 December 2026 · engine 14569df · 98,979 reads

![Hit rates by budget](../docs/img/eviction.svg)

Hit percentages show median (min–max). S3-FIFO gave identical counts on all five runs.

### Hit rate (%)

| KiB | Sampled LRU | S3-FIFO | Learned |
|---:|---:|---:|---:|
| 32 | 30.12 (30.10–30.18) | 23.15 (23.15–23.15) | 30.17 (29.96–30.40) |
| 64 | 40.63 (40.53–40.69) | 37.33 (37.33–37.33) | 40.38 (40.17–40.68) |
| 128 | 54.49 (54.42–54.52) | 57.01 (57.01–57.01) | 54.68 (54.41–54.86) |
| 256 | 71.86 (71.83–71.88) | 75.96 (75.96–75.96) | 72.39 (72.23–72.51) |
| 512 | 86.90 (86.84–86.94) | 89.27 (89.27–89.27) | 87.58 (87.52–87.63) |
| 1024 | 94.42 (94.39–94.48) | 94.91 (94.91–94.91) | 94.65 (94.62–94.67) |
| 2048 | 95.95 (95.95–95.95) | 95.95 (95.95–95.95) | 95.95 (95.95–95.95) |

### Million reads/s

| KiB | Sampled LRU | S3-FIFO | Learned |
|---:|---:|---:|---:|
| 32 | 3.51 (2.54–5.43) | 4.07 (2.50–4.58) | 2.72 (1.62–2.79) |
| 64 | 5.70 (5.18–5.86) | 4.28 (3.18–4.67) | 2.88 (2.24–3.06) |
| 128 | 5.84 (4.79–6.24) | 4.92 (4.56–5.09) | 2.92 (2.29–3.13) |
| 256 | 6.99 (5.14–7.78) | 5.76 (5.29–6.13) | 3.94 (2.91–4.14) |
| 512 | 8.11 (7.72–9.74) | 6.89 (6.80–7.65) | 5.00 (3.81–5.25) |
| 1024 | 10.98 (9.03–11.44) | 8.63 (7.75–9.34) | 5.98 (5.00–6.75) |
| 2048 | 11.52 (9.48–12.42) | 9.41 (8.24–11.92) | 7.21 (5.96–7.67) |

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

## Offline reuse prediction

Run `bench/trace.sh reuse` after the clean build. Sample one uniformly
random key from all keys seen so far every eight reads. Predict how many
reads until its next access, capped at 1,024. The first 70% trains the model.
Discard samples whose observation window crosses the split or end of file.
No holdout label feeds back into training.

Compare a histogram of time since last access with the equally weighted
mean of five histograms adding access count, age since admission, byte
weight and last inter-access gap. Each uses 16 log₂ buckets with zero
separate and four pseudo-observations at the horizon to stabilize sparse
buckets. The online learner tracks pending samples even after eviction and
waits the full horizon before training so fast returns cannot dominate the
newest batch. It refreshes estimates every 128 labels.

On December 19, seeds 1–5 gave 3,584 test samples each. Median root mean
squared error in reads (range) was **197.83 (195.18–200.71)** for recency
and **205.70 (198.95–206.76)** for five features. Recency won on every seed.
These are different samples of one trace. Resident-only training under
memory pressure can produce a different distribution.

## Online eviction

With a positive memory limit, `--eviction learned` samples a resident every
eight positive-weight accesses per shard. It learns only the recency curve
selected above. At eviction it scores 16 random candidates with replacement
(or all keys for a pool of at most 16), choosing the largest predicted
distance. Until the first refresh, and on ties, the oldest sampled key goes.
The LRU baseline draws five, so a difference cannot be attributed solely to
learning. Negative lookups do not advance this clock.

```bash
mkdir -p bench/results
for policy in lru s3fifo learned; do bench/trace.sh "$policy" >"bench/results/$policy.csv"; done
python3 bench/eviction_chart.py
python3 bench/eviction_report.py
```

Each JVM warms up with five 256 KiB replays. Rates include membership
bookkeeping and cold-cache fills within each timed pass. They exclude file
parsing, the server and sockets. Short runs are sensitive to GC and scheduling.

At 256 KiB, S3-FIFO won on hit rate. Learned eviction gained about half
a percentage point over LRU while processing 44% fewer reads per second.
At 32 KiB learned had the highest median but its range overlapped LRU.
