#!/usr/bin/env bash
# 端到端证明一个渲染器能在某个真实 Minecraft 版本上跑起来：
# 装 JRE、装版本、用指定渲染器启动，然后看进程和日志到底怎么了。
set -uo pipefail

APK=$(find ZalithLauncher/build/outputs -name '*.apk' | head -1)
echo "apk=$APK"
[ -n "$APK" ] || { echo "RESULT FAIL no debug apk"; exit 1; }

VERSION="${VERSION:-26.4.1}"
RENDERER="${RENDERER:-opengles3}"
WAIT_SECONDS="${WAIT_SECONDS:-1500}"

# 先确认 APK 里到底有没有 org/libsdl/app/SDLActivity：上一次的 NoClassDefFoundError
# 说不清是"类没打进包"还是"类初始化失败"，这一行能直接分开这两种情况
echo "=== org.libsdl classes inside the APK dex"
mkdir -p /tmp/apkdex && rm -f /tmp/apkdex/*.dex
unzip -o -q "$APK" 'classes*.dex' -d /tmp/apkdex 2>/dev/null || true
DUMP=$(ls "${ANDROID_HOME:-/usr/local/lib/android/sdk}"/build-tools/*/dexdump 2>/dev/null | tail -1)
for d in /tmp/apkdex/classes*.dex; do
  [ -f "$d" ] || continue
  n=$(grep -ac "Lorg/libsdl/app/SDLActivity;" "$d" 2>/dev/null || echo 0)
  def=0
  if [ -n "$DUMP" ]; then
    def=$("$DUMP" -f "$d" 2>/dev/null | grep -c "Class descriptor.*'Lorg/libsdl/app/SDLActivity;'")
  fi
  echo "  $(basename "$d"): refs=$n defined=$def"
done

adb install -r "$APK" || { echo "RESULT FAIL install"; exit 1; }
# Capture the game process's own stderr. The VM writes "Unrecognized option: ..." and its
# other startup refusals to fd 2 before any Java code runs, so jli.log stays empty and logcat
# never sees them. AndroidRuntime sends a freshly started process's stdout/stderr to logcat
# when log.redirect-stdio is true, and it reads that property when the process starts, which
# is why it is set here, before the launch, and why the app is force-stopped first below.
adb shell setprop log.redirect-stdio true >/dev/null 2>&1 || true
echo "log.redirect-stdio=$(adb shell getprop log.redirect-stdio | tr -d '\r')"
# A jli.log left over from an earlier run reads as evidence for this one. The gate
# below looks for "Setting user" in it, and a stale file once passed a run whose
# game process was already dead. Delete it before the launch.
adb shell run-as com.sindbad.launcher.app.debug rm -f cache/jli.log >/dev/null 2>&1 || true
adb logcat -c
# GC 测量臂：把臂的名字写进 cacheDir，启动器在 debug 构建里读它并加对应参数；空表示对照臂
# run-as 里再起一个 sh 时工作目录不是应用数据目录（第一次跑就栽在这上面：
# "can't create cache/gc-arm: Permission denied"），所以这里一律写绝对路径
# run-as 的 shell 写应用私有目录会被 SELinux 拒绝（"Permission denied"），
# 所以臂文件写在外部缓存目录，启动器两处都读
EXT_DIR=/sdcard/Android/data/com.sindbad.launcher.app.debug/cache
adb shell "mkdir -p ${EXT_DIR} && rm -f ${EXT_DIR}/gc-arm ${EXT_DIR}/gc.log" >/dev/null 2>&1 || true
if [ -n "${GC_ARM:-}" ]; then
  adb shell "echo ${GC_ARM} > ${EXT_DIR}/gc-arm" || true
  echo "=== GC arm: ${GC_ARM}"
  echo "=== arm file reads back: $(adb shell cat ${EXT_DIR}/gc-arm 2>/dev/null | tr -d '\r')"
else
  echo "=== GC arm: control (no flag)"
fi
adb shell am start -n "com.sindbad.launcher.app.debug/com.movtery.zalithlauncher.sdlversion.SdlVersionTestActivity" \
  --es version "$VERSION" --es renderer "$RENDERER" \
  --ez no_lwjgl_librarypath "${NO_LWJGL_LIBRARYPATH:-false}" \
  || { echo "RESULT FAIL activity did not start"; exit 1; }

echo "waiting up to ${WAIT_SECONDS}s for install and launch"
waited=0
launched=0
while [ "$waited" -lt "$WAIT_SECONDS" ]; do
  sleep 30
  waited=$((waited + 30))
  adb logcat -d > logcat-partial.txt 2>/dev/null || true
  # 游戏自己的输出只在启动器的 JVM 日志里，每一轮都拉一次，好早点结束
  adb shell run-as com.sindbad.launcher.app.debug cat cache/jli.log > jli-live.txt 2>/dev/null || true
  if grep -aq 'stage=launching' logcat-partial.txt && [ "$launched" -eq 0 ]; then
    launched=1
    echo "game launch reached after ${waited}s"
  fi
  if grep -aq 'RESULT FAIL' logcat-partial.txt; then
    echo "a failure was reported after ${waited}s"
    break
  fi
  if grep -aq 'Unrecognized option\|Error occurred during initialization\|Could not create the Java Virtual Machine' jli-live.txt; then
    echo "the JVM refused to start after ${waited}s"
    break
  fi
  if grep -aqE 'Setting user|Backend library: LWJGL|LWJGL Version' jli-live.txt; then
    echo "the game reported startup after ${waited}s"
    break
  fi
done

# 上一轮在 "Setting user" 一出现就截图，那时游戏还没画第一帧，截图必然是空白。
# 等一段宽限时间再截，同时把游戏自己的日志拉回来，看它到底走到哪一步、进程还在不在。
GRACE_SECONDS="${GRACE_SECONDS:-45}"
echo "waiting ${GRACE_SECONDS}s after startup before the screenshot"
sleep "$GRACE_SECONDS"
echo "=== game process: $(adb shell pidof com.sindbad.launcher.app.debug || echo gone)"
adb exec-out screencap -p > sdl-version-screen.png 2>/dev/null || true
# 截图证据：两帧原始像素。26.x 走 SDL 有 PROOF 行，更早的版本走 GLFW，
# sdl_hook.c 里的探针根本不会执行，所以这类版本按两帧画面判，并且明说判据是什么。
adb exec-out screencap > frame-a.raw 2>/dev/null || true
sleep 4
adb exec-out screencap > frame-b.raw 2>/dev/null || true
GAME_LOG="/storage/emulated/0/Android/data/com.sindbad.launcher.app.debug/files/.minecraft/versions/$VERSION/logs/latest.log"
adb shell run-as com.sindbad.launcher.app.debug cat "$GAME_LOG" > game-latest.log 2>/dev/null || true

# 版本目录那份日志在带 SDL 的启动路径上一直是 0 字节，游戏自己的 log4j 很可能写在游戏主目录。
# 缺了它就等于缺了着色器编译、纹理图集、字体这三类唯一会说人话的记录。
MC_HOME="/storage/emulated/0/Android/data/com.sindbad.launcher.app.debug/files/.minecraft"
for CANDIDATE in "$MC_HOME/logs/latest.log" "$MC_HOME/logs/debug.log"; do
  NAME="mc-$(basename "$(dirname "$CANDIDATE")")-$(basename "$CANDIDATE")"
  adb shell run-as com.sindbad.launcher.app.debug cat "$CANDIDATE" > "$NAME" 2>/dev/null || true
  if [ -s "$NAME" ]; then
    echo "=== $CANDIDATE: $(wc -c < "$NAME") bytes"
    echo "--- shader / texture / font lines"
    grep -aiE 'shader|atlas|texture|font|glyph|GL error|OpenGL' "$NAME" | tail -60 || true
    echo "--- tail"
    tail -80 "$NAME"
  else
    echo "=== $CANDIDATE: empty or unreadable"
  fi
done
# JVM 崩溃时自己写的那份报告（含崩溃线程和 Java 栈）比 jli.log 的摘要有用得多
HS_DIR="/storage/emulated/0/Android/data/com.sindbad.launcher.app.debug/files/.minecraft/versions/$VERSION"
# 直接让远端 shell 展开通配符：先 ls 再 cat 的那套在 run-as 下拿不到文件
adb shell "cat $HS_DIR/hs_err_pid*.log" > hs_err.log 2>/dev/null || true
if [ ! -s hs_err.log ]; then
  # 启动器现在把 -XX:ErrorFile 指到应用私有目录，run-as 能读到
  # 通配符必须在 run-as 的 shell 里展开，外面那层展开不了（run-as 的工作目录也不是 data 目录）
  adb shell "run-as com.sindbad.launcher.app.debug sh -c 'cat /data/data/com.sindbad.launcher.app.debug/files/hs_err_*.log'" > hs_err.log 2>/dev/null || true
fi
if [ -s hs_err.log ]; then
  cp hs_err.log "hs_err-$(date +%s).log" 2>/dev/null || true
  echo "=== hs_err: $(wc -c < hs_err.log) bytes"
  head -40 hs_err.log || true
  grep -aA 12 "Java frames" hs_err.log | head -24 || true
else
  echo "=== hs_err: none pulled"
fi
# libSDL3 到底是映射了一份还是两份：用绝对路径 dlopen 时游戏进程里会有第二份，
# 那份没有 JavaVM；按库名加载时应该只有一份。这份证据直接回答哪个假设成立。
GAME_PID_MAPS=$(adb shell pidof com.sindbad.launcher.app.debug:game 2>/dev/null | tr -d '\r')
if [ -n "$GAME_PID_MAPS" ]; then
  adb shell run-as com.sindbad.launcher.app.debug cat "/proc/$GAME_PID_MAPS/maps" 2>/dev/null \
    | grep -aE 'libSDL3|liblwjgl' > sdl-maps.txt || true
  echo "=== libSDL3 mappings in the :game process (pid $GAME_PID_MAPS)"
  if [ -s sdl-maps.txt ]; then
    awk '{print $6}' sdl-maps.txt | sort -u
    echo "distinct inodes: $(awk '{print $5}' sdl-maps.txt | sort -u | wc -l)"
    echo "liblwjgl paths loaded by the game:"
    grep -a 'liblwjgl' sdl-maps.txt | awk '{print $6}' | sort -u || echo "  (none)"
  else
    echo "(no libSDL3 mapping found, or maps unreadable)"
  fi
fi
echo "=== game log: $(wc -c < game-latest.log 2>/dev/null || echo 0) bytes"
tail -40 game-latest.log 2>/dev/null || echo "(no game log)"
# 崩溃的原始证据：jli.log 可能是空的（游戏自己一行都没写就死了），
# 那就只能靠 crash buffer 和 tombstone 说明它是怎么死的
adb logcat -b crash -d > crash-buffer.txt 2>/dev/null || true
echo "=== crash buffer"
tail -40 crash-buffer.txt 2>/dev/null || echo "(empty)"
adb root >/dev/null 2>&1 || true
sleep 3
adb shell 'ls -lt /data/tombstones 2>/dev/null | head -5' > tombstones-list.txt 2>&1 || true
cat tombstones-list.txt
TB=$(adb shell 'ls -t /data/tombstones/tombstone_* 2>/dev/null | head -1' | tr -d '\r')
if [ -n "$TB" ]; then
  adb pull "$TB" tombstone-latest.txt >/dev/null 2>&1 || adb shell "cat $TB" > tombstone-latest.txt 2>/dev/null || true
  echo "=== tombstone $TB"
  head -60 tombstone-latest.txt 2>/dev/null || true
fi
adb logcat -d > logcat.txt
echo "=== [SDLVERSION] lines"
grep -a 'SDLVERSION' logcat.txt | tail -40 || echo "(none)"

# 游戏自己的输出在启动器的 JVM 日志里，logcat 只能看到我们打的标记
adb shell run-as com.sindbad.launcher.app.debug cat cache/jli.log > jli-pulled.txt 2>/dev/null || true

# 帧时间：native 侧每帧写一行时间戳，这里算 FPS 序列和 1% low。
adb shell run-as com.sindbad.launcher.app.debug cat cache/frames.txt > frames-pulled.txt 2>/dev/null || true
# GC 日志：暂停与帧时间的对应关系只在这份里
adb shell cat ${EXT_DIR}/gc.log > gc-pulled.log 2>/dev/null || true
if [ -s gc-pulled.log ]; then
  echo "=== GC log: $(wc -l < gc-pulled.log) lines, pauses: $(grep -ac 'Pause' gc-pulled.log || echo 0)"
  grep -a 'Pause' gc-pulled.log | tail -10 || true
else
  echo "=== GC log: absent"
fi
if [ -s frames-pulled.txt ]; then
  echo "frames recorded: $(wc -l < frames-pulled.txt)"
  python3 ci/frame-stats.py frames-pulled.txt || echo "FRAME-STATS stats failed"
else
  echo "FRAME-STATS no frames file pulled"
fi
if [ -s jli-pulled.txt ]; then
  echo "=== jli.log tail"
  tail -60 jli-pulled.txt
fi
echo "=== AppLog (the launcher's own log)"
grep -a 'AppLog' logcat.txt | tail -120 || echo "(no AppLog lines)"
echo "=== logcat tail (last 60 lines)"
tail -60 logcat.txt
echo "=== crash signatures"
grep -aA 12 'FATAL EXCEPTION' logcat.txt | head -40 || true
echo "=== process state"
adb shell pidof com.sindbad.launcher.app.debug || echo "app process gone"

if grep -aq 'RESULT FAIL' logcat.txt; then
  echo "RESULT FAIL the version test reported a failure"
  exit 1
fi
if ! grep -aq 'stage=launching' logcat.txt; then
  echo "RESULT FAIL never reached the launch stage"
  exit 1
fi
# 真正的证据是游戏自己启动了图形：只看我们打的 stage 标记等于没证明
# 只认游戏自己写的那几行；logcat 里 Android 的 OpenGLRenderer 之类不算证据
if ! grep -aqE 'Setting user|Backend library: LWJGL|LWJGL Version' jli-pulled.txt; then
  echo "RESULT FAIL the game never reported graphics startup"
  exit 1
fi
if grep -aqE 'FATAL EXCEPTION' logcat.txt; then
  echo "RESULT FAIL the app crashed during the run"
  exit 1
fi
# 上一轮这里报 OK，而屏幕上是 "JVM aborted due to fatal signal 6"：只查 Java 层的
# FATAL EXCEPTION 抓不到 native 崩溃。任何信号崩溃、JVM 致命错误或 SDL 初始化失败都算失败。
if grep -aqE 'SIGSEGV|SIGABRT|SIGBUS|SIGILL|Problematic frame|JVM aborted|JVM exited with code|fatal signal|there is no JavaVM|Failed to register methods|ClassNotFoundException' logcat.txt jli-pulled.txt; then
  echo "RESULT FAIL native crash during the run"
  grep -ahE 'SIGSEGV|SIGABRT|SIGBUS|Problematic frame|libSDL3|there is no JavaVM|JVM aborted' logcat.txt jli-pulled.txt | tail -6 || true
  exit 1
fi
# 上面每一条都能通过，而游戏进程其实已经死了：真的判据是它现在还活着。
GAME_PID=$(adb shell pidof com.sindbad.launcher.app.debug:game 2>/dev/null | tr -d '\r')
if [ -z "$GAME_PID" ]; then
  echo "RESULT FAIL the game process (:game) is gone at the end of the run"
  exit 1
fi
echo "game process alive at the end: pid $GAME_PID"

# 最后一环，也是最关键的一环：渲染器自己的证明行。
# 上面每一条都能过，而渲染器可能从来没建过 context、从来没画过一帧。
# 26.x 走 SDL，sdl_hook.c 的探针会打 PROOF 行，这一条不变，仍然是最硬的判据。
# 更早的版本走 GLFW，探针不在那条路径上，用两帧画面作为证据，并且在输出里说清楚
# 这是截图证据而不是 PROOF 行：让一个能跑的启动去撞一条它永远满足不了的闸门，
# 只会教人忽略闸门。
IS_SDL=0
case "$VERSION" in
  26.*) IS_SDL=1 ;;
esac

if [ "$IS_SDL" = "1" ]; then
  PROOF_CONTEXT=$(grep -a 'PROOF context=' logcat.txt | tail -1 || true)
  PROOF_FRAMES=$(grep -a 'PROOF frames=' logcat.txt | tail -1 || true)
  if [ -z "$PROOF_CONTEXT" ]; then
    # 空日志和"没有上下文"是两件事：PROOF 只写进游戏进程的输出，输出没抓到的时候
    # 这句话就变成了假结论。先把日志本身的状态说清楚，判据仍然是同一份证据。
    if [ ! -s jli-pulled.txt ] && [ ! -s logcat.txt ]; then
      echo "RESULT FAIL neither the game log nor logcat was captured, so the renderer proof could not be read (this is not evidence that no context was created)"
      exit 1
    fi
    echo "RESULT FAIL no PROOF context line from the game process: the renderer never created a GL context"
    exit 1
  fi
  echo "renderer proof: $PROOF_CONTEXT"
  if printf '%s' "$PROOF_CONTEXT" | grep -q 'context=unresolved'; then
    echo "RESULT FAIL the proof line could not read GL_VERSION: GL was never current"
    exit 1
  fi
  if [ -z "$PROOF_FRAMES" ]; then
    echo "RESULT FAIL no PROOF frames line: no frame was ever swapped"
    exit 1
  fi
  echo "renderer proof: $PROOF_FRAMES"
  echo "RESULT OK version $VERSION launched with renderer $RENDERER (context and frames verified)"
else
  echo "version $VERSION is pre-SDL: PROOF lines only exist on the SDL path, so this run is judged on screenshot evidence"
  if [ ! -s frame-a.raw ] || [ ! -s frame-b.raw ]; then
    echo "RESULT FAIL no frames captured"
    exit 1
  fi
  FRAME_JSON=$(python3 - frame-a.raw frame-b.raw <<'PYEOF'
import struct, sys, hashlib
def load(path):
    with open(path, 'rb') as f:
        head = f.read(16)
        if len(head) < 12:
            return None
        w, h, fmt = struct.unpack('<III', head[:12])
        # 有的镜像 screencap 头只有 12 字节（没有 colorspace），多读的那 4 字节其实是第一个像素
        data = f.read() if len(head) == 12 or struct.unpack('<I', head[12:16])[0] <= 0xFFFF else head[16:] + f.read()
    if w <= 0 or h <= 0 or w * h > 20_000_000:
        return None
    return w, h, data
frames = []
for p in sys.argv[1:3]:
    fr = load(p)
    if fr is None:
        print('{"error": "unreadable"}')
        sys.exit(0)
    w, h, data = fr
    px = w * h
    step = max(1, px // 40000)
    nonblack = 0
    colours = set()
    for i in range(0, px, step):
        o = i * 4
        if o + 3 >= len(data):
            break
        r, g, b = data[o], data[o + 1], data[o + 2]
        if r > 16 or g > 16 or b > 16:
            nonblack += 1
        colours.add((r >> 3, g >> 3, b >> 3))
    sampled = len(range(0, px, step))
    frames.append({
        "w": w, "h": h,
        "nonblack": round(nonblack / sampled, 4) if sampled else 0.0,
        "colours": len(colours),
        "md5": hashlib.md5(data).hexdigest(),
    })
import json
print(json.dumps({"a": frames[0], "b": frames[1]}) if len(frames) == 2 else json.dumps({"error": "short"}))
PYEOF
)
  echo "frame evidence: $FRAME_JSON"
  VERDICT=$(printf '%s' "$FRAME_JSON" | python3 -c 'import json,sys
d=json.load(sys.stdin)
if "error" in d: print("FAIL " + d["error"]); raise SystemExit
a,b=d["a"],d["b"]
distinct = a["md5"] != b["md5"]
best = max(a["nonblack"], b["nonblack"])
colours = max(a["colours"], b["colours"])
if not distinct: print("FAIL the two frames are identical, nothing is being drawn"); raise SystemExit
if best < 0.02 or colours < 40: print("FAIL at least one frame must not be a near-uniform black image (nonblack=%.3f colours=%d)" % (best, colours)); raise SystemExit
print("OK nonblack=%.3f colours=%d distinct_frames=yes" % (best, colours))')
  case "$VERDICT" in
    OK*)
      echo "RESULT OK version $VERSION launched with renderer $RENDERER on screenshot evidence ($VERDICT; no PROOF line exists on the GLFW path)" ;;
    *)
      echo "RESULT FAIL screenshot evidence: ${VERDICT#FAIL }"
      exit 1 ;;
  esac
fi
