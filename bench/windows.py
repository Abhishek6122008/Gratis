"""Measure one sequential producer. Pass the image tag from bench/build-image.sh."""
import contextlib
import socket
import statistics
import subprocess
import sys
import time

REDIS = "redis:8-alpine@sha256:7958cfbb9d152f87dadfbc89f1b0b15938f0b81ff8982feb327476f4911935c3"
KEYS = 256
STEPS = 300
WINDOW = 10000
STRIDE = 47
BATCH = 64


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


@contextlib.contextmanager
def server(image, redis):
    args = ([image, "redis-server", "--save", "", "--appendonly", "no"] if redis else
            ["-e", "GRATIS_ARGS=--maxmemory 67108864", image])
    cid = docker("run", "-d", "--cpuset-cpus", "2,3", "-p", "127.0.0.1::6379", *args)
    try:
        port = int(docker("port", cid, "6379/tcp").split(":")[-1])
        for _ in range(100):
            try:
                with socket.create_connection(("127.0.0.1", port), 2) as sock:
                    sock.sendall(command("PING"))
                    if sock.recv(128) == b"+PONG\r\n":
                        break
            except OSError:
                pass
            time.sleep(0.1)
        else:
            raise RuntimeError("startup failed")
        with socket.create_connection(("127.0.0.1", port), 20) as sock:
            sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            with sock.makefile("rb") as reader:
                yield sock, reader
    finally:
        docker("rm", "-f", cid)


def command(*args):
    parts = [str(a).encode() for a in args]
    return b"*%d\r\n" % len(parts) + b"".join(b"$%d\r\n" % len(a) + a + b"\r\n" for a in parts)


def integer(reader):
    line = reader.readline()
    if not line.startswith(b":"):
        raise ValueError(line)
    return int(line[1:])


def workload(redis, prefix):
    batches = []
    for step in range(STEPS):
        t = step * STRIDE
        exact = min(step + 1, (WINDOW - 1) // STRIDE + 1)
        aligned = min(step + 1, (t - (t // 100 - 99) * 100) // STRIDE + 1)
        for first in range(0, KEYS, BATCH):
            data = bytearray()
            for k in range(first, first + BATCH):
                key = f"{prefix}{k:03}"
                if redis:
                    data += command("ZADD", key, t, step)
                    data += command("ZREMRANGEBYSCORE", key, "-inf", t - WINDOW)
                    data += command("ZCARD", key)
                else:
                    data += command("WINCR", key, WINDOW, 100, "AT", t)
                    data += command("WCOUNT", key, "AT", t)
            batches.append((data, exact, aligned))
    return batches


def replay(sock, reader, batches, redis):
    errors = worst = 0
    start = time.perf_counter()
    for data, exact, aligned in batches:
        sock.sendall(data)
        for _ in range(BATCH):
            added = integer(reader)
            if redis and (added != 1 or integer(reader) not in (0, 1)):
                raise ValueError("unexpected sorted set update")
            count = integer(reader)
            if count != (exact if redis else aligned) or (not redis and added != count):
                raise ValueError("counter mismatch")
            errors += abs(count - exact)
            worst = max(worst, abs(count - exact))
    return round(KEYS * STEPS / (time.perf_counter() - start)), errors / (KEYS * STEPS), worst


def dataset(sock, reader):
    sock.sendall(command("INFO", "memory"))
    header = reader.readline()
    if not header.startswith(b"$"):
        raise ValueError(header)
    payload = reader.read(int(header[1:]) + 2)
    return int(next(row.split(b":")[1] for row in payload.splitlines()
                    if row.startswith(b"used_memory_dataset:")))


def main(image):
    for name, redis in [(image, False), (REDIS, True)]:
        batches = workload(redis, "k")
        warm = workload(redis, "w")
        rows = []
        for _ in range(5):
            with server(name, redis) as (sock, reader):
                replay(sock, reader, warm, redis)
                before = dataset(sock, reader)
                row = replay(sock, reader, batches, redis)
                rows.append((*row, (dataset(sock, reader) - before) / KEYS))
        print(name)
        for metric, values in zip(["pairs/s", "MAE", "max error", "dataset B/key"], zip(*rows)):
            print(metric, statistics.median(values), min(values), max(values))


if __name__ == "__main__":
    main(sys.argv[1])
