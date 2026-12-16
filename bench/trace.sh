#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="${JAVA_HOME:?set JAVA_HOME to JDK 25}/bin:$PATH"
mkdir -p bench/results
sample=bench/results/cluster001
if [[ ! -f $sample ]]; then
  curl -fsSL https://raw.githubusercontent.com/twitter/cache-trace/master/samples/2020Mar/cluster001 -o "$sample"
fi
echo "0b6a5a61ec8b88e92205a07ef3d31c0e09adb77bc2e6aa6105f34ea88bc15ea9  $sample" | sha256sum -c - >&2
javac -cp target/classes -d target/trace bench/Trace.java bench/Reuse.java
if [[ ${1:-} == reuse ]]; then exec java -cp target/trace:target/classes gratis.Reuse "$sample"; fi
java -cp target/trace:target/classes gratis.Trace "$sample" "${1:-lru}"
