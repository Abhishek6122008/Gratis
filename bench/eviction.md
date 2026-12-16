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

| KiB | Sampled LRU hit % (median, min–max) |
|---:|---:|
| 32 | 30.10 (30.06–30.21) |
| 64 | 40.56 (40.52–40.62) |
| 128 | 54.50 (54.42–54.54) |
| 256 | 71.90 (71.79–71.97) |
| 512 | 86.86 (86.84–86.96) |
| 1024 | 94.42 (94.38–94.46) |
| 2048 | 95.95 (95.95–95.95) |
