#!/usr/bin/env bash
# Four things a compile check cannot reach, each proved with a screenshot:
#  1. the notice on a fresh install, and again after a restart
#  2. the install surviving a rotation in the middle of the unpack
#  3. an LTW launch with the EGL library absent -> the FATAL dialog, naming renderer and file
#  4. Multiplayer opened once, for the new Arabic strings
set -uo pipefail

PKG=com.sindbad.launcher.app.debug
APK=$(find ZalithLauncher/build/outputs -name '*.apk' | head -1)
[ -n "$APK" ] || { echo "RESULT FAIL no debug apk"; exit 1; }
echo "apk=$APK"

adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install "$APK" || { echo "RESULT FAIL install"; exit 1; }
adb logcat -c

shot() { adb exec-out screencap -p > "$1" 2>/dev/null || true; echo "shot $1 ($(wc -c < "$1" 2>/dev/null || echo 0) bytes)"; }

echo "=== 1. notice on a fresh install"
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || echo "RESULT NOTE launcher did not start"
sleep 45
shot notice-first.png
adb shell am force-stop "$PKG"; sleep 3
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
sleep 45
shot notice-second.png
echo "--- notice lines"
adb logcat -d | grep -ai 'notice\|consent\|agreement' | tail -10 || echo "(none)"

echo "=== 2. rotation in the middle of the unpack"
adb shell am force-stop "$PKG"
adb shell pm clear "$PKG" >/dev/null 2>&1 || true
adb shell settings put system accelerometer_rotation 0
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
sleep 20
echo "rotating now"
adb shell settings put system user_rotation 1
sleep 10
shot rotation-mid-unpack.png
adb shell settings put system user_rotation 0
sleep 120
shot after-rotation.png
echo "--- unpack lines"
adb logcat -d | grep -ai 'unpack\|UnpackJre\|InstallableItem' | tail -15 || echo "(none)"
echo "--- fatal exceptions"
adb logcat -d | grep -aA6 'FATAL EXCEPTION' | head -20 || true

echo "=== 3. LTW with the EGL library absent"
adb shell am force-stop "$PKG"; sleep 2
adb shell am start -n "$PKG/com.movtery.zalithlauncher.sdlversion.SdlVersionTestActivity" \
  --es version "${SDL_TEST_VERSION:-1.21.1}" --es renderer opengles3_ltw >/dev/null 2>&1 || echo "RESULT NOTE ltw activity did not start"
sleep 60
shot ltw-fatal.png
echo "--- preflight lines"
adb logcat -d | grep -a 'PREFLIGHT' | tail -10 || echo "(none)"

echo "=== 4. Multiplayer once"
adb shell am force-stop "$PKG"; sleep 2
adb shell am start -n "$PKG/com.movtery.zalithlauncher.sdlversion.SdlVersionTestActivity" \
  --es version "${SDL_TEST_VERSION:-1.21.1}" --es renderer opengles3 >/dev/null 2>&1 || echo "RESULT NOTE game activity did not start"
sleep 150
shot menu-before-multiplayer.png
echo "tapping Multiplayer at 320,178"
adb shell input tap 320 178
sleep 20
shot multiplayer.png
echo "--- game log tail"
adb shell run-as "$PKG" cat cache/jli.log > jli-pulled.txt 2>/dev/null || true
tail -40 jli-pulled.txt 2>/dev/null || echo "(no jli.log)"

adb logcat -d > logcat.txt
echo "=== crash signatures"
grep -aA10 'FATAL EXCEPTION' logcat.txt | head -30 || true

# 判据：四张关键截图都必须存在且非空，缺一张就是没证出来
missing=0
for f in notice-first.png notice-second.png rotation-mid-unpack.png ltw-fatal.png multiplayer.png; do
  if [ ! -s "$f" ]; then echo "RESULT NOTE missing $f"; missing=$((missing+1)); fi
done
if [ "$missing" -gt 0 ]; then echo "RESULT FAIL $missing of five screenshots are missing"; exit 1; fi
echo "RESULT OK five screenshots captured; read them, they are the evidence"
