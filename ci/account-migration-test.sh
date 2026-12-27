#!/usr/bin/env bash
# 账号库加密迁移的镜像验证：装 debug APK，跑 AccountMigrationTestActivity，
# 只看它自己打的 stage 行和最后的 RESULT。判据在 Activity 里，这里只负责跑和收集证据。
set -uo pipefail
APK="${APK:-ZalithLauncher/build/outputs/apk/debug/ZalithLauncher-debug.apk}"
PKG=com.sindbad.launcher.app.debug
ACT=$PKG/com.movtery.zalithlauncher.accountmigration.AccountMigrationTestActivity

[ -f "$APK" ] || { echo "RESULT FAIL no debug apk at $APK"; exit 1; }
adb install -r "$APK" || { echo "RESULT FAIL install"; exit 1; }
adb logcat -c
LAUNCH_VERSION="${LAUNCH_VERSION:-}"
if [ -n "$LAUNCH_VERSION" ]; then
  adb shell am start -n "$ACT" --es launch_version "$LAUNCH_VERSION" || { echo "RESULT FAIL activity did not start"; exit 1; }
else
  adb shell am start -n "$ACT" || { echo "RESULT FAIL activity did not start"; exit 1; }
fi

waited=0
while [ "$waited" -lt 180 ]; do
  sleep 10
  waited=$((waited + 10))
  adb logcat -d > logcat.txt 2>/dev/null || true
  if grep -aq 'RESULT OK\|RESULT FAIL' logcat.txt; then break; fi
done

adb logcat -d > logcat.txt 2>/dev/null || true
echo "=== migration stages"
grep -a 'ACCOUNTMIGRATION' logcat.txt || echo "(no migration lines)"
echo "=== crash signatures"
grep -aE 'FATAL EXCEPTION|SIGSEGV|SIGABRT|Problematic frame' logcat.txt | tail -5 || true
# 数据库文件本身：迁移之后文件里不该再有秘密字符串
adb shell run-as "$PKG" ls -l databases > db-listing.txt 2>&1 || true
cat db-listing.txt

if grep -aq 'RESULT FAIL' logcat.txt; then
  echo "RESULT FAIL $(grep -a 'RESULT FAIL' logcat.txt | tail -1)"
  exit 1
fi
if ! grep -aq 'RESULT OK' logcat.txt; then
  echo "RESULT FAIL the migration test never reported a verdict"
  exit 1
fi
# 最后一段：迁移过的账号要能真的把游戏启动到主菜单
if [ -n "$LAUNCH_VERSION" ]; then
  echo "waiting for the game to reach the menu"
  waited=0
  while [ "$waited" -lt 180 ]; do
    sleep 15
    waited=$((waited + 15))
    adb shell run-as "$PKG" cat cache/jli.log > jli-pulled.txt 2>/dev/null || true
    if grep -aq 'Setting user' jli-pulled.txt; then break; fi
  done
  sleep 45
  adb exec-out screencap -p > account-migration-screen.png 2>/dev/null || true
  # 两帧原始像素：jli.log 在这个启动路径上可能是空的（实测 0 字节而游戏已经在主菜单），
  # 所以"游戏画出来了没有"必须能独立判定，和 SDL 版本测试用同一套标准。
  adb exec-out screencap > frame-a.raw 2>/dev/null || true
  sleep 8
  adb exec-out screencap > frame-b.raw 2>/dev/null || true
  GAME_PID=$(adb shell pidof "$PKG:game" 2>/dev/null | tr -d '\r')
  echo "=== game process: ${GAME_PID:-gone}"
  # 等待期间发生了什么必须留证：上面的 logcat 是在迁移报出 RESULT 那一刻抓的，
  # 之后这三分多钟的日志如果不在这里补抓，就只能看到"没有 JVM"，看不到为什么
  adb logcat -d > logcat-launch.txt 2>/dev/null || true
  adb shell dumpsys activity services "$PKG" > services.txt 2>/dev/null || true
  echo "=== launch log: $(wc -l < logcat-launch.txt) lines, services: $(wc -l < services.txt) lines"
  if ! grep -aq 'Setting user' jli-pulled.txt; then
    # 卡住时要知道它卡在哪一行。这个镜像上 adb root 是能拿到的（上一轮把 root-identity
    # 记下来才看清：debuggerd 先跑，当时还是 shell，于是只回了 "root is required"）。
    # 顺序改成：先 root 并确认身份，再抓栈。
    if [ -n "${GAME_PID:-}" ]; then
      adb root >/dev/null 2>&1 || true
      sleep 3
      adb shell id > root-identity.txt 2>&1 || true
      echo "=== adb identity: $(cat root-identity.txt 2>/dev/null)"

      adb shell ps -A > process-list.txt 2>/dev/null || true
      adb shell "ls /proc/$GAME_PID/task | wc -l" > thread-count.txt 2>/dev/null || true
      adb shell "for t in /proc/$GAME_PID/task/*; do echo \"$(basename $t) $(cat $t/comm) wchan=$(cat $t/wchan 2>/dev/null)\"; done" > thread-wchan.txt 2>/dev/null || true

      adb shell debuggerd -j "$GAME_PID" > java-stacks.txt 2>&1 || true
      echo "=== java stacks: $(wc -l < java-stacks.txt 2>/dev/null || echo 0) lines"
      adb shell debuggerd -b "$GAME_PID" > native-stacks.txt 2>&1 || true
      echo "=== native stacks: $(wc -l < native-stacks.txt 2>/dev/null || echo 0) lines"

      adb shell kill -3 "$GAME_PID" >/dev/null 2>&1 || true
      sleep 5
      adb shell cat /data/anr/traces.txt > anr-traces.txt 2>/dev/null || true
      adb shell "ls -l /data/anr/" > anr-listing.txt 2>/dev/null || true
      adb logcat -d -b crash > crash-buffer.txt 2>/dev/null || true
      echo "=== anr traces: $(wc -l < anr-traces.txt 2>/dev/null || echo 0) lines"
    fi
    # jli.log 没写不代表没启动：先看画面，两帧不同且不是黑屏就算画出来了。
    FRAME_JSON=$(python3 - frame-a.raw frame-b.raw <<'PYEOF'
import struct, sys, hashlib
def load(path):
    try:
        with open(path, 'rb') as f:
            head = f.read(16)
            if len(head) < 12:
                return None
            w, h, fmt = struct.unpack('<III', head[:12])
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
        print('{"error": "unreadable"}'); sys.exit(0)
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
    frames.append({"nonblack": round(nonblack / sampled, 4) if sampled else 0.0,
                   "colours": len(colours), "md5": hashlib.md5(data).hexdigest()})
print('{"a": %s, "b": %s}' % (__import__("json").dumps(frames[0]), __import__("json").dumps(frames[1])) if len(frames) == 2 else '{"error": "short"}')
PYEOF
)
    echo "frame evidence: $FRAME_JSON"
    VERDICT=$(printf '%s' "$FRAME_JSON" | python3 -c 'import json,sys
d=json.load(sys.stdin)
if "error" in d: print("FAIL " + d["error"]); raise SystemExit
a,b=d["a"],d["b"]
if a["md5"] == b["md5"]: print("FAIL the two frames are identical, nothing is being drawn"); raise SystemExit
best = max(a["nonblack"], b["nonblack"]); colours = max(a["colours"], b["colours"])
if best < 0.02 or colours < 40: print("FAIL the game never drew a frame (nonblack=%.3f colours=%d)" % (best, colours)); raise SystemExit
print("OK nonblack=%.3f colours=%d distinct_frames=yes" % (best, colours))')
    case "$VERDICT" in
      OK*)
        if [ -z "${GAME_PID:-}" ]; then
          echo "RESULT FAIL the game drew but the process is gone"
          exit 1
        fi
        echo "RESULT OK migration stages passed, the migrated account launched the game to a drawn frame ($VERDICT)"
        exit 0 ;;
      *)
        echo "RESULT FAIL screenshot evidence: ${VERDICT#FAIL }"
        exit 1 ;;
    esac
  fi
  if [ -z "$GAME_PID" ]; then
    echo "RESULT FAIL the game process is gone after the launch"
    exit 1
  fi
  echo "RESULT OK migration stages passed and the migrated account launched the game"
  exit 0
fi
echo "RESULT OK account database migration stages all passed"
