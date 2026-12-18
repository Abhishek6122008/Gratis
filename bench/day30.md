# Mixed GET and SET, 2026-12-19

At 64 connections and pipeline depth 16, the default single shard reached
1,013,811 ops/s against Redis 8 at 729,549. Four shards increased throughput
to 1,153,630 but p99 rose from 2.039 to 2.527 ms. At depth 1 in the same
64-client test, Redis had lower p99 than the default (1.023 vs 1.047 ms).
At four connections and depth 16, Redis beat both four-shard configurations.
These tradeoffs support keeping one shard as the default.

## Repeat the run

From a full checkout with Docker, JDK 25, Python 3 and matplotlib (3.11.2 here)

```bash
OUT=bench/results/day30 bench/run.sh gratis@39f0113 gratis@14569df \
  gratis@14569df,shards=4 gratis@14569df,shards=4,zgc redis valkey
python3 bench/report.py bench/results/day30
bench/profile.sh 39f0113 16 64
bench/profile.sh 14569df 16 64
```

The runner at 0e54bec used git archive to extract each Java source tree. The v1 baseline includes [two crash fixes](README.md#why-there-are-no-numbers-for-v1-baseline-itself).
Gratis 14569df used unlimited memory, so this does not measure eviction.
Intel i5-10300H, powersave, Docker 29.1.3, memtier 2.6.1. Servers on CPUs
2,3,6,7 with a 4 GiB limit each, client on 0,1,4,5. One target under load
at a time. Image digests in run.sh and Dockerfile. For each target, fill
100,000 keys with 100-byte values and warm up for 10 seconds. Interleave
20-second samples, uniform random keys, SET:GET 1:10. The separate 30-second
JFR recordings put socket writes first by sampled self time in both builds
(54.6% of v1 samples and 53.7% on 14569df). Profiled runs are excluded below.

Each throughput cell shows the median and range. Latencies are medians of the five per-run percentiles in milliseconds.

## Pipeline 1

### ops/s

| connections | gratis-39f0113 | gratis-14569df | gratis-14569df-shards-4 | gratis-14569df-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 34,635 (27,742–34,879) | 35,622 (28,840–35,794) | 25,741 (21,576–26,188) | 25,776 (20,035–26,560) | 30,260 (24,705–30,404) | 30,393 (22,868–30,756) |
| 4 | 75,885 (64,043–84,301) | 74,300 (61,609–80,273) | 48,369 (39,807–54,478) | 51,580 (45,034–54,237) | 56,297 (50,240–81,520) | 69,544 (43,420–75,443) |
| 16 | 107,172 (84,848–119,018) | 104,211 (80,930–131,217) | 106,401 (66,470–144,536) | 131,897 (90,569–143,682) | 109,330 (79,247–113,665) | 113,712 (87,842–117,574) |
| 64 | 116,322 (113,580–116,735) | 132,902 (131,881–135,656) | 175,984 (174,011–178,003) | 174,619 (169,350–176,049) | 119,897 (118,923–122,961) | 123,715 (119,527–126,422) |
| 256 | 102,085 (100,295–103,878) | 113,643 (112,225–120,494) | 177,605 (174,298–189,088) | 176,205 (174,818–187,428) | 110,827 (107,098–115,957) | 112,736 (108,888–120,759) |

### Latency p50 / p99 / p99.9 (ms)

| connections | gratis-39f0113 | gratis-14569df | gratis-14569df-shards-4 | gratis-14569df-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 0.031 / 0.063 / 0.343 | 0.023 / 0.063 / 0.287 | 0.039 / 0.103 / 0.871 | 0.039 / 0.095 / 0.775 | 0.031 / 0.071 / 0.319 | 0.031 / 0.071 / 0.327 |
| 4 | 0.047 / 0.191 / 0.983 | 0.047 / 0.207 / 1.039 | 0.063 / 0.551 / 1.735 | 0.063 / 0.431 / 1.703 | 0.055 / 0.383 / 1.423 | 0.047 / 0.199 / 1.095 |
| 16 | 0.119 / 0.503 / 0.959 | 0.143 / 0.567 / 1.999 | 0.103 / 0.999 / 2.335 | 0.095 / 0.655 / 1.879 | 0.135 / 0.423 / 0.735 | 0.127 / 0.399 / 0.999 |
| 64 | 0.487 / 1.183 / 1.719 | 0.391 / 1.047 / 1.439 | 0.295 / 1.439 / 3.375 | 0.303 / 1.479 / 3.439 | 0.487 / 1.023 / 1.503 | 0.471 / 1.015 / 1.591 |
| 256 | 2.383 / 4.383 / 5.823 | 1.999 / 4.671 / 5.727 | 1.279 / 3.887 / 5.695 | 1.279 / 3.823 / 5.535 | 2.159 / 4.351 / 5.407 | 2.111 / 4.319 / 5.343 |

Runs per cell: [5]. Highest GET misses/s in any run: 0.


## Pipeline 16

### ops/s

| connections | gratis-39f0113 | gratis-14569df | gratis-14569df-shards-4 | gratis-14569df-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 369,200 (357,351–372,941) | 375,455 (371,150–376,622) | 120,027 (116,576–120,999) | 123,560 (120,954–125,208) | 298,260 (296,465–299,751) | 300,063 (299,330–305,636) |
| 4 | 431,792 (429,366–440,546) | 881,108 (860,782–899,470) | 314,750 (308,812–325,444) | 318,097 (315,490–330,114) | 620,814 (620,116–628,848) | 630,482 (624,385–635,918) |
| 16 | 451,714 (443,580–455,397) | 981,611 (973,616–1,007,625) | 754,760 (745,007–775,255) | 759,534 (751,145–790,048) | 707,006 (686,648–713,746) | 719,449 (704,881–727,018) |
| 64 | 447,109 (410,043–448,176) | 1,013,811 (914,262–1,021,159) | 1,153,630 (946,781–1,160,117) | 1,148,594 (971,009–1,169,956) | 729,549 (601,650–740,525) | 743,880 (630,590–749,855) |
| 256 | 353,798 (269,815–430,780) | 758,356 (551,586–832,299) | 942,433 (488,433–1,153,826) | 908,836 (716,712–1,108,635) | 493,330 (376,021–661,101) | 533,002 (340,527–769,496) |

### Latency p50 / p99 / p99.9 (ms)

| connections | gratis-39f0113 | gratis-14569df | gratis-14569df-shards-4 | gratis-14569df-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 0.039 / 0.095 / 0.383 | 0.039 / 0.079 / 0.335 | 0.127 / 0.279 / 0.631 | 0.119 / 0.279 / 0.639 | 0.047 / 0.103 / 0.399 | 0.047 / 0.103 / 0.367 |
| 4 | 0.135 / 0.343 / 0.671 | 0.063 / 0.159 / 0.551 | 0.183 / 0.551 / 0.887 | 0.175 / 0.551 / 0.895 | 0.095 / 0.231 / 0.575 | 0.095 / 0.231 / 0.591 |
| 16 | 0.527 / 1.071 / 1.495 | 0.271 / 0.631 / 0.895 | 0.295 / 0.895 / 1.439 | 0.287 / 0.895 / 1.415 | 0.343 / 0.735 / 0.967 | 0.343 / 0.703 / 0.951 |
| 64 | 2.207 / 4.159 / 10.559 | 0.919 / 2.039 / 2.719 | 0.767 / 2.527 / 4.191 | 0.759 / 2.687 / 4.191 | 1.351 / 2.447 / 3.103 | 1.327 / 2.367 / 3.103 |
| 256 | 11.135 / 20.735 / 34.815 | 4.831 / 13.183 / 17.407 | 3.663 / 11.775 / 17.535 | 3.855 / 11.967 / 17.407 | 7.391 / 19.199 / 23.679 | 7.199 / 17.023 / 20.863 |

Runs per cell: [5]. Highest GET misses/s in any run: 0.

## Recording and résumé

Run `bench/demo.sh prepare` on 0e54bec, then follow the
[90-second walkthrough](README.md). This separate redis-benchmark run
uses 50 connections. At depth 1, Redis led GET by just 59 ops/s and the
ranges overlapped. At depth 16 the Gratis GET median was 911,854
(854,701–940,439) versus 678,733 (659,341–705,882) for Redis.

- Built a Java RESP server that sustained 1.01 million mixed operations/s
  at 64 connections and pipeline depth 16 in a five-run memtier comparison
  with Redis 8 at 730,000 operations/s.
- Compared three eviction policies on 98,979 trace reads. At 256 KiB,
  S3-FIFO achieved 75.96% hits versus 72.39% for learned eviction.

## Parser cross-check

Using the [five-fork JMH command and aggregation](README.md) at 0e54bec,
the median time for 16 commands was 626 ns (619–824) versus 3,263 ns
(3,070–3,610) for v1. Normalized allocation was 0.0044 B (0.0043–0.0058)
versus 8,808.023 B (8,808.022–8,808.025). This isolates parsing from I/O.
