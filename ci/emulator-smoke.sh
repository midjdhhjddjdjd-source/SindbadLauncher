#!/usr/bin/env bash
# 模拟器冒烟测试：把目录里的 APK 逐个装上、启动，确认进程活着、前台是我们自己的界面、
# 没有系统错误对话框。任何一条不满足就失败，并留下截图和完整 logcat。
set -uo pipefail
PKG=com.sindbad.launcher.app
ACT=$PKG/com.movtery.zalithlauncher.ui.activities.SplashActivity
DIR=${1:-apks}; OUT=${2:-evidence}; mkdir -p "$OUT"
adb wait-for-device
echo "boot_completed=$(adb shell getprop sys.boot_completed | tr -d '\r')"
fail=0
for apk in "$DIR"/*.apk; do
  name=$(basename "$apk"); echo "===== $name"
  if ! adb install -r "$apk" > "$OUT/$name.install.txt" 2>&1; then
    echo "INSTALL_FAILED: $(tail -n 2 "$OUT/$name.install.txt" | tr '\n' ' ')"
    if grep -qi "NO_MATCHING_ABIS" "$OUT/$name.install.txt"; then echo "SKIP_ABI: this emulator cannot host that ABI"; continue; fi
    fail=1; continue
  fi
  adb logcat -c
  adb shell am force-stop "$PKG" || true
  adb shell am start -W -n "$ACT" > "$OUT/$name.start.txt" 2>&1 || true
  sleep 30
  PID=$(adb shell pidof "$PKG" | tr -d '\r')
  FOCUS=$(adb shell dumpsys window | grep -m1 -E 'mCurrentFocus' || true)
  RESUMED=$(adb shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity' || true)
  # dumpsys 有时候什么都不回（adbd 忙、命令超时）。空结果不等于"没在前台"，
  # 所以空就先重试一次，并把"读不到"记成它自己的结论，而不是判成 APP_NOT_RESUMED。
  if [ -z "$RESUMED" ]; then
    sleep 5
    RESUMED=$(adb shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity' || true)
  fi
  if [ -z "$RESUMED" ]; then
    echo "DUMPSYS_EMPTY: activity state could not be read; judging on the process and the frame instead"
  fi
  echo "pid=${PID:-<none>}"; echo "focus=$FOCUS"; echo "resumed=$RESUMED"
  adb exec-out screencap -p > "$OUT/$name.png" || echo "SCREENSHOT_FAILED"
  adb logcat -d > "$OUT/$name.logcat.txt" || true
  # 进程活着但画面全黑/纯色，也是"启动成功"里最容易被漏掉的一种。抓两帧原始像素，
  # 用和版本测试一样的标准：两帧必须不同，且不能是接近纯色的黑屏。
  adb exec-out screencap > "$OUT/$name.frame-a.raw" 2>/dev/null || true
  sleep 4
  adb exec-out screencap > "$OUT/$name.frame-b.raw" 2>/dev/null || true
  FRAME_VERDICT=$(python3 - "$OUT/$name.frame-a.raw" "$OUT/$name.frame-b.raw" <<'PYEOF'
import struct, sys, hashlib
def load(path):
    try:
        with open(path, 'rb') as f:
            head = f.read(16)
            if len(head) < 12:
                return None
            w, h, _ = struct.unpack('<III', head[:12])
            data = f.read() if len(head) == 12 or struct.unpack('<I', head[12:16])[0] <= 0xFFFF else head[16:] + f.read()
    except OSError:
        return None
    if w <= 0 or h <= 0 or w * h > 20_000_000:
        return None
    return w, h, data
frames = []
for p in sys.argv[1:3]:
    fr = load(p)
    if fr is None:
        print("FAIL frames unreadable"); sys.exit(0)
    w, h, data = fr
    px = w * h
    step = max(1, px // 40000)
    nonblack = 0
    colours = set()
    for i in range(0, px, step):
        o = i * 4
        if o + 3 >= len(data):
            break
        r, g, b = data[o], data[o+1], data[o+2]
        if r > 16 or g > 16 or b > 16:
            nonblack += 1
        colours.add((r >> 3, g >> 3, b >> 3))
    sampled = len(range(0, px, step))
    frames.append((round(nonblack / sampled, 4) if sampled else 0.0, len(colours), hashlib.md5(data).hexdigest()))
if len(frames) != 2:
    print("FAIL short"); sys.exit(0)
(a, b) = frames
if a[2] == b[2]:
    print("FAIL the two frames are identical, nothing is being drawn"); sys.exit(0)
best = max(a[0], b[0]); colours = max(a[1], b[1])
if best < 0.02 or colours < 40:
    print("FAIL the app never drew a frame (nonblack=%.3f colours=%d)" % (best, colours)); sys.exit(0)
print("OK nonblack=%.3f colours=%d distinct_frames=yes" % (best, colours))
PYEOF
)
  echo "frame verdict: $FRAME_VERDICT"
  ok=1
  [ -z "$PID" ] && { echo "FAIL: APP_NOT_RUNNING"; ok=0; }
  echo "$FOCUS" | grep -qi "Application Error\|Not Responding" && { echo "FAIL: APP_ERROR_DIALOG"; ok=0; }
  if [ -n "$RESUMED" ]; then
    echo "$RESUMED" | grep -q "$PKG" || { echo "FAIL: APP_NOT_RESUMED"; ok=0; }
  fi
  case "$FRAME_VERDICT" in
    OK*) ;;
    *) echo "FAIL: APP_NOT_DRAWING (${FRAME_VERDICT#FAIL })"; ok=0 ;;
  esac
  if [ "$ok" = "1" ]; then echo "SMOKE_OK: $name started, is in the foreground and drew a frame ($FRAME_VERDICT)"
  else fail=1; echo "---- app log lines ----"; grep -iE "sindbad|FATAL|AndroidRuntime|Fatal signal|ANR in" "$OUT/$name.logcat.txt" | tail -n 40 || true; fi
  adb uninstall "$PKG" > /dev/null 2>&1 || true
done
exit "$fail"
