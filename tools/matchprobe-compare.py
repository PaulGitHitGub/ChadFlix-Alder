#!/usr/bin/env python3
"""Compare the first TV's best copy with the second TV's eligible copies."""
import re
import sys

ROW = re.compile(
    r"(?:INSTRUMENTATION_STATUS: stream=)?MATCHPROBE id=([1-9]\d{0,9}) seen=([0-5]) read=([0-5]) "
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
            if movie in results or not len(copies) == tried <= seen:
                raise ValueError
            copies = [(*copy, rank) for rank, copy in enumerate(copies, 1) if copy != (0, 0, 0)]
            if any(not (0 < d <= 21600000 and 0 < f <= 1000000 and 0 <= h <= 2160) for d, f, h, _ in copies):
                raise ValueError
            copies.sort(key=lambda item: -item[2])  # Stable ties preserve the TV's ranking.
            if (ms, fps, height) != (copies[0][:3] if copies else (0, 0, 0)):
                raise ValueError
            results[movie] = copies
    if not results:
        raise ValueError
    return results


def compare(host, guest):
    titles = host.keys() | guest.keys()
    matches = late = 0
    for movie in sorted(titles):
        if not host.get(movie) or not guest.get(movie):
            print(f"id={movie} match=no offsetMs=- reason=missing")
            continue
        ms, fps, _, _ = host[movie][0]
        same = [(d - ms, rank) for d, f, _, rank in guest[movie] if f == fps]
        good = [(delta, rank) for delta, rank in same if abs(delta) <= 1000]
        if good:
            matches += 1
            only_late = all(rank > 3 for _, rank in good)
            late += only_late
            print(f"id={movie} match=yes offsetMs={good[0][0]:+d} only45={'yes' if only_late else 'no'}")
        elif same:
            print(f"id={movie} match=no offsetMs={min((d for d, _ in same), key=abs):+d} reason=length")
        else:
            print(f"id={movie} match=no offsetMs={guest[movie][0][0] - ms:+d} reason=rate")
    print(f"matches={matches} onlyRows4to5={late} titles={len(titles)}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: matchprobe-compare.py HOST GUEST")
    try:
        compare(read(sys.argv[1]), read(sys.argv[2]))
    except (OSError, ValueError):
        sys.exit("Missing, duplicate or invalid probe data")
