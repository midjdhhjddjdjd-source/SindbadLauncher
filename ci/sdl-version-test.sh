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
adb logcat -c
adb shell am start -n "com.sindbad.launcher.app.debug/com.movtery.zalithlauncher.sdlversion.SdlVersionTestActivity" \
  --es version "$VERSION" --es renderer "$RENDERER" \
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
  # 认全 JVM 起不来的样子：开关不认、初始化失败、-javaagent 的 premain 抛异常。
  # 少了后面这几条，一次失败的运行要等到超时才结束。
  if grep -aqE 'Unrecognized option|Error occurred during initialization|Could not create the Java Virtual Machine|FATAL ERROR in native method|processing of -javaagent failed|NoClassDefFoundError|InvocationTargetException' jli-live.txt; then
    echo "the JVM refused to start after ${waited}s"
    break
  fi
  # "Backend library: LWJGL" 也会出现在崩溃报告里，用它当成功标志会误判，只看游戏自己打的这一行
  if grep -aq 'Setting user' jli-live.txt; then
    echo "the game reached startup after ${waited}s"
    break
  fi
  if grep -aq '#@!@# Game crashed!' jli-live.txt; then
    echo "the game crashed after ${waited}s"
    break
  fi
done

adb exec-out screencap -p > sdl-version-screen.png 2>/dev/null || true
adb logcat -d > logcat.txt
echo "=== [SDLVERSION] lines"
grep -a 'SDLVERSION' logcat.txt | tail -40 || echo "(none)"

# 游戏自己的输出在启动器的 JVM 日志里，logcat 只能看到我们打的标记
adb shell run-as com.sindbad.launcher.app.debug cat cache/jli.log > jli-pulled.txt 2>/dev/null || true
if [ -s jli-pulled.txt ]; then
  echo "=== jli.log tail"
  tail -400 jli-pulled.txt
fi

# 游戏自己写的崩溃报告和 latest.log 在外部文件目录里，比 jli.log 的尾巴有用得多
EXT="/storage/emulated/0/Android/data/com.sindbad.launcher.app.debug/files/.minecraft/versions/$VERSION"
NEWEST=$(adb shell "ls -t $EXT/crash-reports 2>/dev/null | head -1" | tr -d '\r')
if [ -n "$NEWEST" ]; then
  echo "=== crash report $NEWEST"
  adb shell "cat $EXT/crash-reports/$NEWEST" 2>/dev/null | head -150
fi
adb shell "cat $EXT/logs/latest.log" 2>/dev/null > game-latest.log
if [ -s game-latest.log ]; then
  echo "=== game latest.log tail"
  tail -80 game-latest.log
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
if grep -aq '#@!@# Game crashed!' jli-pulled.txt; then
  echo "RESULT FAIL the game crashed during startup"
  exit 1
fi
if ! grep -aq 'Setting user' jli-pulled.txt; then
  echo "RESULT FAIL the game never reached startup"
  exit 1
fi
if grep -aqE 'FATAL EXCEPTION' logcat.txt; then
  echo "RESULT FAIL the app crashed during the run"
  exit 1
fi
echo "RESULT OK version $VERSION launched with renderer $RENDERER"
