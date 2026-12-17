# Counting events with a fixed memory budget

Run from a clean checkout with Docker, CPUs 0–3 and Python 3.

```bash
image=$(bench/build-image.sh c425a2c)
taskset -c 0,1 python3 bench/windows.py "$image"
```

The script starts one container at a time on CPUs 2 and 3. It removes only
the container ID it started. Gratis uses Temurin 25.0.5 and a 64 MiB dataset
limit. The script pins Redis 8 Alpine by digest and disables persistence.
For each of five fresh servers per target, warm up with 256 keys then use
256 different keys. Each key receives 300 events spaced 47 ms apart.
One Python client pipelines 64 update-and-count pairs at a time. The timing
includes transport, parsing replies and checking counts. This measures the
whole pair, with different command counts and reply sizes.

- Gratis uses WINCR and WCOUNT AT with 100 aligned buckets of 100 ms.
- Redis uses ZADD with unique members, ZREMRANGEBYSCORE through t−10,000
  and ZCARD. This pattern assumes ordered input and a single writer.
  Production concurrent writers would need atomicity for the three commands.

The independent oracle counts events in (t−10,000, t]. The program also
checks the exact bucket convention on every Gratis reply. The ring drops
the fractional oldest bucket. With ordered arrivals there are no future
events in the current bucket. Other arrival patterns can change the error.

Bytes/key is the change in INFO memory's used_memory_dataset divided by
256. Gratis charges the logical key weight plus 16 bytes per bucket. Redis
reports allocator-based dataset memory. These are different accounting
systems. They cannot establish a heap or RSS saving.

## December 17, 2026

Median (min–max). Where only one number appears all five runs agreed.

| Server | Pairs/s | Dataset B/key | Mean absolute error | Worst error |
|---|---:|---:|---:|---:|
| Gratis c425a2c | 213,202 (208,440–224,367) | 1,668 | 0.2433 | 2 |
| Redis 8 | 209,088 (203,542–212,509) | 14,211 (14,193–14,404) | 0 | 0 |

The throughput ranges overlap. Choose the exact counter when even a
one-event discrepancy would change a decision.
