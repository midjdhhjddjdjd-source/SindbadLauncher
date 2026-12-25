#!/usr/bin/env bash
# 基线测量：装一次 debug APK，跑一个版本，把 [BENCH] 行原样打出来。
# 数字就是数字，不做任何解释，也不和任何别的设备比较。
set -uo pipefail

APK=$(find ZalithLauncher/build/outputs -name '*.apk' | head -1)
[ -n "$APK" ] || { echo "RESULT FAIL no debug apk"; exit 1; }
VERSION="${VERSION:-1.21.1}"
RENDERER="${RENDERER:-opengles3}"
WINDOW="${WINDOW_SECONDS:-30}"

echo "=== device profile"
adb shell getprop ro.build.version.sdk
adb shell cat /proc/meminfo | head -3
adb shell wm size
adb shell dumpsys SurfaceFlinger 2>/dev/null | grep -m1 -i "refresh" || true

adb install -r "$APK" || { echo "RESULT FAIL install"; exit 1; }
adb logcat -c
adb shell am start -n "com.sindbad.launcher.app.debug/com.movtery.zalithlauncher.bench.BenchActivity" \
  --es version "$VERSION" --es renderer "$RENDERER" --ei window_seconds "$WINDOW" \
  || { echo "RESULT FAIL activity did not start"; exit 1; }

waited=0
while [ "$waited" -lt 600 ]; do
  sleep 20
  waited=$((waited + 20))
  adb logcat -d > logcat-bench.txt 2>/dev/null || true
  if grep -aq '\[BENCH\] stage=done' logcat-bench.txt || grep -aq '\[BENCH\] RESULT FAIL' logcat-bench.txt; then
    break
  fi
done

adb exec-out screencap -p > bench-screen.png 2>/dev/null || true
echo "=== [BENCH] lines"
grep -a '\[BENCH\]' logcat-bench.txt | sed 's/.*\[BENCH\]/[BENCH]/' | tail -20

if grep -aq '\[BENCH\] RESULT FAIL' logcat-bench.txt; then
  echo "RESULT FAIL the benchmark reported a failure"
  exit 1
fi
if ! grep -aq '\[BENCH\] stage=done' logcat-bench.txt; then
  echo "RESULT FAIL the benchmark never finished"
  exit 1
fi
echo "RESULT OK baseline captured"
