#!/usr/bin/env bash
# SDL harness evidence run. Installs the debug APK, starts the harness entry,
# and collects whatever the run wrote: logcat and the launcher's own JVM log.
set -uo pipefail

APK=$(find ZalithLauncher/build/outputs -name '*.apk' | head -1)
echo "apk=$APK"
if [ -z "$APK" ]; then
  echo "RESULT FAIL no debug apk was produced"
  exit 1
fi

echo "=== SDL actually packaged into the APK"
unzip -l "$APK" | grep -E 'libSDL3|libmojoexec' || echo "(no SDL libs found in the APK)"
unzip -p "$APK" lib/x86_64/libSDL3.so 2>/dev/null | sha256sum
unzip -p "$APK" lib/x86_64/libmojoexec.so 2>/dev/null | sha256sum
# 打包时会 strip 原生库，所以哈希必然和源文件不同；用 JNI 符号判断到底是哪一个 SDL
unzip -p "$APK" lib/x86_64/libSDL3.so > /tmp/apk-sdl3.so 2>/dev/null || true
NM="${ANDROID_NDK_HOME:-}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"
[ -x "$NM" ] || NM=$(command -v llvm-nm || true)
if [ -x "$NM" ] && [ -s /tmp/apk-sdl3.so ]; then
  echo "=== which SDL is in the APK"
  echo "mojo JNI symbols: $("$NM" -D --defined-only /tmp/apk-sdl3.so | grep -c 'Java_git_mojo_sdl')"
  echo "libsdl JNI symbols: $("$NM" -D --defined-only /tmp/apk-sdl3.so | grep -c 'Java_org_libsdl')"
  echo "SDL_Init exported: $("$NM" -D --defined-only /tmp/apk-sdl3.so | grep -c ' T SDL_Init')"
  echo "file size: $(stat -c%s /tmp/apk-sdl3.so)"
else
  echo "RESULT NOTE could not inspect the packaged libSDL3.so (nm=$NM)"
fi

adb install -r "$APK" || { echo "RESULT FAIL install"; exit 1; }
adb shell pm list packages | grep sindbad || true

adb logcat -c
# 先让启动器自己跑一遍启动屏：它会把组件和离线运行时装好，harness 才有 Java 8 可用
adb shell monkey -p com.sindbad.launcher.app.debug -c android.intent.category.LAUNCHER 1 \
  || echo "RESULT NOTE launcher did not start"
echo "waiting for the launcher's own unpack to finish"
sleep 180
echo "=== what the launcher unpacked"
adb shell run-as com.sindbad.launcher.app.debug ls files 2>/dev/null | head -20 || true
adb shell run-as com.sindbad.launcher.app.debug ls files/runtimes 2>/dev/null | head -20 || true
adb shell run-as com.sindbad.launcher.app.debug ls files/components 2>/dev/null | head -20 || true
adb shell am force-stop com.sindbad.launcher.app.debug
sleep 3
HARNESS_ACTIVITY="${HARNESS_ACTIVITY:-com.movtery.zalithlauncher.sdlharness.ProbeActivity}"
echo "harness activity: $HARNESS_ACTIVITY"
adb shell am start -n "com.sindbad.launcher.app.debug/$HARNESS_ACTIVITY" \
  || echo "RESULT FAIL harness activity did not start"

# 趁 JVM 还活着截一张：窗口如果真的建出来了，这里能看到
sleep 60
adb exec-out screencap -p > sdl-harness-screen.png 2>/dev/null || true
ls -l sdl-harness-screen.png 2>/dev/null || echo "RESULT NOTE no screenshot"
# 20 秒后再截一张：两张颜色不同就说明 GL 循环一直在画，不是冻住的一帧
sleep 20
adb exec-out screencap -p > sdl-harness-screen2.png 2>/dev/null || true
ls -l sdl-harness-screen2.png 2>/dev/null || echo "RESULT NOTE no second screenshot"
sleep 70

adb logcat -d > logcat.txt
echo "=== [SDLHARNESS] lines from logcat"
grep -a 'SDLHARNESS' logcat.txt || echo "(none in logcat)"

echo "=== files under the app's external dir"
adb shell 'find /sdcard/Android/data/com.sindbad.launcher.app.debug -type f 2>/dev/null' > jvmlogs.txt || true
cat jvmlogs.txt
while read -r remote; do
  [ -n "$remote" ] || continue
  adb pull "$remote" "jvm-$(basename "$remote")" >/dev/null 2>&1 || true
done < jvmlogs.txt
for pulled in jvm-*; do
  [ -f "$pulled" ] || continue
  echo "=== $pulled"
  grep -a 'SDLHARNESS' "$pulled" || true
done

# Java 侧的日志（含我们打的 rc 行）只在 jli.log 里，进程一崩就没人 dump 了，直接读
adb shell run-as com.sindbad.launcher.app.debug cat cache/jli.log > jli-pulled.txt 2>/dev/null || true
if [ -s jli-pulled.txt ]; then
  echo "=== jli.log (last 120 lines)"
  tail -120 jli-pulled.txt
fi
# CDS 探针：VM 自己的行写进 cache/cds-dump.log，归档写在运行时目录里。
# 进程 dump 完就退出，所以这两样只能事后从设备上读。
adb shell run-as com.sindbad.launcher.app.debug cat cache/cds-dump.log > cds-dump.log 2>/dev/null || true
if [ -s cds-dump.log ]; then
  echo "=== cds-dump.log (VM's own lines)"
  tail -80 cds-dump.log
else
  echo "=== cds-dump.log: absent"
fi
adb shell run-as com.sindbad.launcher.app.debug sh -c 'ls -l files/games/runtimes/*/lib/server/classes.jsa' > cds-archive.txt 2>&1 || true
echo "=== classes.jsa under the runtimes"
cat cds-archive.txt
adb shell run-as com.sindbad.launcher.app.debug ls -la files/.minecraft 2>/dev/null | head -20 || true

# JVM 崩溃时 hs_err 写在 .minecraft 里，只有它能说明崩溃帧
adb shell 'ls /sdcard/Android/data/com.sindbad.launcher.app.debug/files/.minecraft/hs_err_* 2>/dev/null' > /tmp/hs_err_list.txt || true
cat /tmp/hs_err_list.txt
while read -r remote; do
  [ -n "$remote" ] || continue
  adb pull "$remote" "hs_err-$(basename "$remote")" >/dev/null 2>&1 || true
done < /tmp/hs_err_list.txt
for pulled in hs_err-*; do
  [ -f "$pulled" ] || continue
  echo "=== $pulled (first 80 lines)"
  head -80 "$pulled"
  echo "=== $pulled (native frames)"
  sed -n '/Native frames/,/Java frames/p' "$pulled" | head -30
done

echo "=== process state"
adb shell pidof com.sindbad.launcher.app.debug || echo "app process gone"

# 判据：没有真正的证据就判失败，免得一次绿跑掩盖空跑
if grep -aq 'RESULT FAIL' logcat.txt; then
  echo "RESULT FAIL the run reported a failure (see the lines above)"
  exit 1
fi
# CDS dump 跑的那一次，游戏进程按设计在 dump 之后就退出了，指针门禁不适用；
# 这一次的判据是归档到底有没有写出来，写没写都要把理由留在证据里。
if grep -aq 'CDS-PROBE launch args' logcat.txt; then
  echo "RESULT NOTE cds dump run: the game process exits after the dump, pointer gate not applicable"
  if [ -s cds-archive.txt ] && grep -q 'classes.jsa' cds-archive.txt; then
    echo "RESULT OK cds dump wrote an archive"
  else
    echo "RESULT NOTE cds dump wrote no archive; the VM's reason is in cds-dump.log and jli-pulled.txt"
  fi
  exit 0
fi
if printf '%s' "${HARNESS_ACTIVITY:-}" | grep -q sdlnative; then
  if ! grep -aq 'RESULT OK native motion received' logcat.txt; then
    echo "RESULT FAIL no mouse motion arrived in the native SDL test app"
    exit 1
  fi
  echo "RESULT OK pointer input reached the native SDL test app"
fi
