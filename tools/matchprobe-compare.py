#!/usr/bin/env python3
"""Compare the first TV's best copy with the second TV's eligible copies."""
import re
import sys

ROW = re.compile(
    r"(?:INSTRUMENTATION_STATUS: stream=)?MATCHPROBE id=([1-9]\d{0,9}) seen=([0-3]) read=([0-3]) "
    r"ms=(\d{1,8}) fpsMilli=(\d{1,7}) height=(\d{1,4}) seconds=\d+\.\d{3} "
    r"errors=(?:-|[a-z,]+) sig=(-|[\d:,]+)", re.ASCII
)


def read(path):
    results = {}
    with open(path, encoding="utf-8") as source:
        for line in source:
            if "MATCHPROBE " not in line:
                continue
            m = ROW.fullmatch(line.strip())
            if not m:
                raise ValueError
            movie, seen, tried, ms, fps, height = map(int, m.groups()[:6])
            copies = [] if m[7] == "-" else [tuple(map(int, item.split(":"))) for item in m[7].split(",")]
            if movie in results or not len(copies) <= tried <= seen:
                raise ValueError
            if any(not (0 < d <= 21600000 and 0 < f <= 1000000 and 0 <= h <= 2160) for d, f, h in copies):
                raise ValueError
            copies.sort(key=lambda item: -item[2])  # Stable ties preserve the TV's ranking.
            if (ms, fps, height) != (copies[0] if copies else (0, 0, 0)):
                raise ValueError
            results[movie] = copies
    if not results:
        raise ValueError
    return results


def compare(host, guest):
    for movie in sorted(host.keys() | guest.keys()):
        if not host.get(movie) or not guest.get(movie):
            print(f"id={movie} match=no offsetMs=- reason=missing")
            continue
        ms, fps, _ = host[movie][0]
        same = [d - ms for d, f, _ in guest[movie] if f == fps]
        match = next((delta for delta in same if abs(delta) <= 1000), None)
        if match is not None:
            print(f"id={movie} match=yes offsetMs={match:+d}")
        elif same:
            print(f"id={movie} match=no offsetMs={min(same, key=abs):+d} reason=length")
        else:
            print(f"id={movie} match=no offsetMs={guest[movie][0][0] - ms:+d} reason=rate")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: matchprobe-compare.py HOST GUEST")
    try:
        compare(read(sys.argv[1]), read(sys.argv[2]))
    except (OSError, ValueError):
        sys.exit("Missing, duplicate or invalid probe data")
