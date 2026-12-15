#!/usr/bin/env bash
# A quick throughput check for the README: redis-benchmark (shipped in the Redis image) against each target, SET and
# GET, 100,000 random keys, 100-byte values, 50 connections, pipeline 1 and 16, 3 runs each. Minutes, not the hours
# run.sh takes, and with a different client, so its numbers are for comparing targets on one machine, not for
# comparing with run.sh's.
#
# Usage: bench/quick.sh IMAGE...      e.g. bench/quick.sh gratis:39f0113 gratis:<sha> redis
#   "redis" is the same pinned Redis 8 as run.sh. Server on CPUs $SERVER_CPUS [2,3], client on $CLIENT_CPUS [0,1].
# Writes CSV (target,pipeline,run,test,rps,p50_ms) to stdout; bench/quick_chart.py draws it.
set -euo pipefail
REDIS_IMAGE=redis:8-alpine@sha256:7958cfbb9d152f87dadfbc89f1b0b15938f0b81ff8982feb327476f4911935c3
SERVER_CPUS=${SERVER_CPUS:-2,3}
CLIENT_CPUS=${CLIENT_CPUS:-0,1}
RUNS=${RUNS:-3}
REQUESTS=${REQUESTS:-300000}
net=$(docker network create "gratis-quick-$$")
server=
cleanup() {
  if [[ -n "$server" ]]; then docker rm -f "$server" >/dev/null; fi
  docker network rm "$net" >/dev/null
}
trap cleanup EXIT
echo "target,pipeline,run,test,rps,p50_ms"
for target in "$@"; do
  image=$target
  [ "$target" = redis ] && image=$REDIS_IMAGE
  args=()
  [ "$target" = redis ] && args=(redis-server --save "" --appendonly no)
  server=$(docker run -d --network "$net" --network-alias quick-server --cpuset-cpus "$SERVER_CPUS" --memory 2g "$image" "${args[@]}")
  for _ in $(seq 60); do
    docker run --rm --network "$net" "$REDIS_IMAGE" redis-cli -h quick-server ping 2>/dev/null | grep -q PONG && break
    sleep 1
  done
  for pipeline in 1 16; do
    for run in $(seq "$RUNS"); do
      docker run --rm --network "$net" --cpuset-cpus "$CLIENT_CPUS" "$REDIS_IMAGE" redis-benchmark -h quick-server \
        -t set,get -n "$REQUESTS" -c 50 -P "$pipeline" -d 100 -r 100000 --csv 2>/dev/null |
        awk -v t="$target" -v p="$pipeline" -v r="$run" 'NR > 1 { gsub(/"/, ""); split($0, f, ","); print t "," p "," r "," f[1] "," f[2] "," f[5] }'
    done
  done
  docker rm -f "$server" >/dev/null
  server=
done
