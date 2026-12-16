# Mixed GET and SET, 2026-12-16

At 64 connections and pipeline depth 16, the default single shard reached
1,237,140 ops/s against Redis 8 at 812,818. Four shards increased throughput
to 1,311,252 but p99 rose from 1.567 to 2.143 ms. At depth 1 in the same
64-client test, Redis had lower p99 than the default (0.775 vs 0.863 ms).
At four connections and depth 16, Redis beat both four-shard configurations.
These tradeoffs support keeping one shard as the default.

## Repeat the run

From a full checkout with Docker, JDK 25, Python 3 and matplotlib (3.11.2 here)

```bash
OUT=bench/results/day30 bench/run.sh gratis@39f0113 gratis@accc5ed \
  gratis@accc5ed,shards=4 gratis@accc5ed,shards=4,zgc redis valkey
python3 bench/report.py bench/results/day30
bench/profile.sh 39f0113 16 64
bench/profile.sh accc5ed 16 64
```

The runner extracted Java sources from those commits during development of
the benchmark scripts. The v1 baseline includes [two crash fixes](README.md#why-there-are-no-numbers-for-v1-baseline-itself).
Gratis accc5ed used unlimited memory, so this does not measure eviction.
Intel i5-10300H, powersave, Docker 29.1.3, memtier 2.6.1. Servers on CPUs
2,3,6,7 with a 4 GiB limit each, client on 0,1,4,5. One target under load
at a time. Image digests in run.sh and Dockerfile. For each target, fill
100,000 keys with 100-byte values and warm up for 10 seconds. Interleave
20-second samples, uniform random keys, SET:GET 1:10. The separate 30-second
JFR recordings put socket writes first by sampled self time in both builds
(56.2% of v1 samples and 54.0% on accc5ed). Profiled runs are excluded below.

Each cell: median of the runs, with min–max in brackets. Latency is memtier's, in ms, median over runs.

## Pipeline 1

### ops/s

| connections | gratis-39f0113 | gratis-accc5ed | gratis-accc5ed-shards-4 | gratis-accc5ed-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 43,678 (43,173–43,948) | 43,971 (43,597–44,555) | 33,025 (32,570–33,193) | 32,694 (32,549–32,835) | 38,051 (37,662–38,120) | 38,020 (37,788–38,085) |
| 4 | 113,149 (110,507–113,649) | 109,324 (107,820–109,892) | 74,340 (74,000–75,094) | 73,556 (73,532–73,906) | 98,397 (96,423–105,733) | 96,752 (96,232–99,076) |
| 16 | 136,104 (134,641–138,306) | 150,369 (149,601–151,144) | 168,316 (167,466–168,868) | 168,214 (167,601–169,223) | 134,512 (134,334–134,867) | 134,579 (132,766–135,250) |
| 64 | 135,012 (127,267–136,009) | 154,593 (144,992–170,929) | 201,492 (166,453–202,408) | 201,415 (163,686–205,282) | 144,535 (138,158–145,049) | 146,324 (138,004–147,588) |
| 256 | 125,498 (123,507–138,480) | 157,046 (150,069–161,764) | 206,665 (204,582–229,535) | 204,813 (200,944–205,010) | 137,713 (137,255–149,277) | 140,886 (138,100–141,959) |

### Latency p50 / p99 / p99.9 (ms)

| connections | gratis-39f0113 | gratis-accc5ed | gratis-accc5ed-shards-4 | gratis-accc5ed-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 0.023 / 0.039 / 0.183 | 0.023 / 0.039 / 0.215 | 0.031 / 0.047 / 0.239 | 0.031 / 0.047 / 0.239 | 0.031 / 0.047 / 0.231 | 0.031 / 0.047 / 0.223 |
| 4 | 0.031 / 0.063 / 0.239 | 0.039 / 0.055 / 0.239 | 0.055 / 0.127 / 0.343 | 0.055 / 0.135 / 0.343 | 0.039 / 0.071 / 0.247 | 0.039 / 0.071 / 0.263 |
| 16 | 0.095 / 0.303 / 0.407 | 0.119 / 0.263 / 0.383 | 0.087 / 0.343 / 1.511 | 0.087 / 0.343 / 1.567 | 0.111 / 0.279 / 0.367 | 0.111 / 0.287 / 0.375 |
| 64 | 0.431 / 0.975 / 1.255 | 0.335 / 0.863 / 1.119 | 0.271 / 1.095 / 3.359 | 0.271 / 1.039 / 3.279 | 0.407 / 0.775 / 1.071 | 0.399 / 0.791 / 1.143 |
| 256 | 1.983 / 3.215 / 4.543 | 1.487 / 3.311 / 4.255 | 1.151 / 3.231 / 5.279 | 1.151 / 3.407 / 5.663 | 1.727 / 3.535 / 4.415 | 1.711 / 3.471 / 4.351 |

Runs per cell: [5]. Highest GET misses/s in any run: 0.


## Pipeline 16

### ops/s

| connections | gratis-39f0113 | gratis-accc5ed | gratis-accc5ed-shards-4 | gratis-accc5ed-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 420,569 (420,331–429,920) | 436,488 (434,693–439,559) | 137,869 (135,330–139,031) | 137,258 (136,924–137,477) | 342,399 (339,240–342,824) | 344,788 (343,678–345,253) |
| 4 | 486,228 (483,324–488,826) | 1,121,594 (993,982–1,127,621) | 365,850 (364,108–367,061) | 361,845 (360,422–362,301) | 689,228 (688,684–694,218) | 705,266 (700,383–707,961) |
| 16 | 499,170 (494,182–503,732) | 1,241,112 (1,201,484–1,252,492) | 889,193 (877,405–895,922) | 873,200 (867,900–878,915) | 776,831 (772,374–780,687) | 800,661 (786,288–802,062) |
| 64 | 498,638 (492,771–500,193) | 1,237,140 (1,201,650–1,286,574) | 1,311,252 (1,293,476–1,506,247) | 1,304,233 (1,294,782–1,318,870) | 812,818 (809,099–817,103) | 825,707 (817,866–828,205) |
| 256 | 512,021 (467,317–520,134) | 1,128,174 (1,033,895–1,135,936) | 1,526,657 (1,381,397–1,560,138) | 1,381,774 (1,369,138–1,524,815) | 764,592 (761,337–799,496) | 784,630 (776,850–840,135) |

### Latency p50 / p99 / p99.9 (ms)

| connections | gratis-39f0113 | gratis-accc5ed | gratis-accc5ed-shards-4 | gratis-accc5ed-shards-4-zgc | redis | valkey |
|---|---|---|---|---|---|---|
| 1 | 0.039 / 0.063 / 0.231 | 0.031 / 0.071 / 0.239 | 0.111 / 0.287 / 0.359 | 0.111 / 0.287 / 0.359 | 0.047 / 0.071 / 0.255 | 0.047 / 0.071 / 0.247 |
| 4 | 0.127 / 0.263 / 0.399 | 0.055 / 0.095 / 0.279 | 0.167 / 0.383 / 0.703 | 0.167 / 0.391 / 0.703 | 0.087 / 0.231 / 0.287 | 0.087 / 0.231 / 0.287 |
| 16 | 0.479 / 0.943 / 1.335 | 0.231 / 0.455 / 0.583 | 0.263 / 0.671 / 1.319 | 0.263 / 0.679 / 1.351 | 0.319 / 0.599 / 0.767 | 0.311 / 0.583 / 0.751 |
| 64 | 1.975 / 3.183 / 9.727 | 0.711 / 1.567 / 2.335 | 0.695 / 2.143 / 4.319 | 0.695 / 2.271 / 4.447 | 1.223 / 2.111 / 2.863 | 1.199 / 2.079 / 3.039 |
| 256 | 7.871 / 12.095 / 17.023 | 3.055 / 6.975 / 8.767 | 2.543 / 6.079 / 8.639 | 2.799 / 6.495 / 9.215 | 4.863 / 9.087 / 10.559 | 4.735 / 8.959 / 10.623 |

Runs per cell: [5]. Highest GET misses/s in any run: 0.
