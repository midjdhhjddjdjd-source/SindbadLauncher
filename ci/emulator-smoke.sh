#!/usr/bin/env bash
# 模拟器冒烟测试：把目录里的 APK 逐个装上、启动，确认进程活着、前台是我们自己的界面、
# 没有系统错误对话框。任何一条不满足就失败，并留下截图和完整 logcat。
set -uo pipefail
PKG=com.sindbad.launcher.app
ACT=$PKG/com.movtery.zalithlauncher.ui.activities.SplashActivity
DIR=${1:-apks}; OUT=${2:-evidence}; mkdir -p "$OUT"
adb wait-for-device
echo "boot_completed=$(adb shell getprop sys.boot_completed | tr -d '\r')"
# 这个脚本只证明应用能打开并停在前台。它不启动游戏，不创建 GL context，
# 所以它的绿灯不能当成任何渲染器的结果。
echo "SCOPE: this run proves the app opens; it does not test any renderer"
fail=0
installed=0
for apk in "$DIR"/*.apk; do
  name=$(basename "$apk"); echo "===== $name"
  if ! adb install -r "$apk" > "$OUT/$name.install.txt" 2>&1; then
    echo "INSTALL_FAILED: $(tail -n 2 "$OUT/$name.install.txt" | tr '\n' ' ')"
    if grep -qi "NO_MATCHING_ABIS" "$OUT/$name.install.txt"; then echo "SKIP_ABI: this emulator cannot host that ABI"; continue; fi
    fail=1; continue
  fi
  installed=$((installed + 1))
  adb logcat -c
  adb shell am force-stop "$PKG" || true
  adb shell am start -W -n "$ACT" > "$OUT/$name.start.txt" 2>&1 || true
  sleep 30
  PID=$(adb shell pidof "$PKG" | tr -d '\r')
  FOCUS=$(adb shell dumpsys window | grep -m1 -E 'mCurrentFocus' || true)
  RESUMED=$(adb shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity' || true)
  echo "pid=${PID:-<none>}"; echo "focus=$FOCUS"; echo "resumed=$RESUMED"
  adb exec-out screencap -p > "$OUT/$name.png" || echo "SCREENSHOT_FAILED"
  adb logcat -d > "$OUT/$name.logcat.txt" || true
  ok=1
  [ -z "$PID" ] && { echo "FAIL: APP_NOT_RUNNING"; ok=0; }
  echo "$FOCUS" | grep -qi "Application Error\|Not Responding" && { echo "FAIL: APP_ERROR_DIALOG"; ok=0; }
  echo "$RESUMED" | grep -q "$PKG" || { echo "FAIL: APP_NOT_RESUMED"; ok=0; }
  if [ "$ok" = "1" ]; then echo "SMOKE_OK: $name started and is in the foreground"
  else fail=1; echo "---- app log lines ----"; grep -iE "sindbad|FATAL|AndroidRuntime|Fatal signal|ANR in" "$OUT/$name.logcat.txt" | tail -n 40 || true; fi
  adb uninstall "$PKG" > /dev/null 2>&1 || true
done
if [ "$installed" -eq 0 ]; then
  echo "RESULT FAIL no APK was installed at all, so nothing was tested"
  exit 1
fi
echo "SCOPE: $installed APK(s) started; renderer untested"
exit "$fail"
