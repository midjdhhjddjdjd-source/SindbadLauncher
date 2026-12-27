#!/usr/bin/env python3
"""FPS series and 1% low from the frame timestamps the harness recorded.

A change can leave the average alone and still make the slow frames slower, which is the
part a player feels, so the average is printed next to the 1% low and the per-second series.
"""
import sys

if len(sys.argv) < 2:
    print("FRAME-STATS usage: frame-stats.py <timestamps-file>")
    raise SystemExit(2)

try:
    with open(sys.argv[1]) as fh:
        ts = [int(line) for line in fh if line.strip().isdigit()]
except OSError as exc:
    print("FRAME-STATS cannot read %s: %s" % (sys.argv[1], exc))
    raise SystemExit(1)

if len(ts) < 30:
    print("FRAME-STATS insufficient samples: %d" % len(ts))
    raise SystemExit(0)

# 丢掉开头几帧：窗口创建、着色器编译，不属于稳态
ts = ts[5:]
deltas = [(b - a) / 1e9 for a, b in zip(ts, ts[1:])]
deltas = [d for d in deltas if d > 0]
if not deltas:
    print("FRAME-STATS no usable intervals")
    raise SystemExit(0)

total = sum(deltas)
avg_fps = len(deltas) / total
ordered = sorted(deltas)
p99 = ordered[max(0, int(len(ordered) * 0.99) - 1)]
worst = ordered[-max(1, len(ordered) // 100):]
print("FRAME-STATS frames=%d span=%.1fs avg_fps=%.2f p99_frame_ms=%.2f one_percent_low_fps=%.2f" % (
    len(deltas), total, avg_fps, p99 * 1000.0, 1.0 / (sum(worst) / len(worst))))

series = []
bucket = 0.0
count = 0
for d in deltas:
    bucket += d
    count += 1
    if bucket >= 1.0:
        series.append(round(count / bucket, 1))
        bucket = 0.0
        count = 0
print("FRAME-SERIES fps_1s=" + ",".join(str(v) for v in series))
