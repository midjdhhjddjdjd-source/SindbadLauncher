#!/usr/bin/env bash
# Install each sample APK built by ci/mojosdl-sample-build.sh, start their Activity,
# and collect evidence. Runs on the emulator inside the workflow.
set -uo pipefail
err() { echo "::error::$*"; }

OUT=mojosdl-sample-out
EV=evidence
mkdir -p "$EV"

: "${ANDROID_NDK_HOME:=${ANDROID_NDK_LATEST_HOME:-}}"
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
AAPT=$(ls "${ANDROID_HOME:-/usr/local/lib/android/sdk}"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)
echo "aapt2=$AAPT  ndk=$ANDROID_NDK_HOME"
adb wait-for-device
adb shell settings put global window_animation_scale 0 >/dev/null 2>&1
adb shell settings put global transition_animation_scale 0 >/dev/null 2>&1
adb shell settings put global animator_duration_scale 0 >/dev/null 2>&1
adb root >/dev/null 2>&1 && sleep 2 && adb wait-for-device
echo "device: $(adb shell getprop ro.build.version.sdk) / $(adb shell getprop ro.product.cpu.abi)"
echo "kvm: $(adb shell ls -l /dev/kvm 2>/dev/null | head -1)"

symbolize() { # logfile outfile
  : > "$2"
  [ -f "$OUT/libSDL3.so" ] || { echo "no unstripped libSDL3.so" >> "$2"; return; }
  {
    grep -oE 'pc [0-9a-f]{8,}' "$1" | awk '{print $2}' | sort -u | head -40
    grep -oE '\(offset 0x[0-9a-f]+\)' "$1" | grep -oE '0x[0-9a-f]+' | sort -u | head -40
  } | sort -u | while read -r off; do
    [ -n "$off" ] || continue
    line=$("$TOOLCHAIN/llvm-addr2line" -Cfipe "$OUT/libSDL3.so" "$off" 2>/dev/null)
    echo "libSDL3.so $off -> $line"
  done >> "$2"
}

for apk in "$OUT"/*.apk; do
  [ -f "$apk" ] || continue
  name=$(basename "$apk" .apk)
  echo "================ $name"
  pkg=$("$AAPT" dump badging "$apk" 2>/dev/null | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -1)
  act=$("$AAPT" dump badging "$apk" 2>/dev/null | sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p" | head -1)
  abis=$("$AAPT" dump badging "$apk" 2>/dev/null | sed -n "s/^native-code: \(.*\)/\1/p" | head -1)
  echo "package=$pkg activity=$act native-code=$abis"
  {
    echo "apk=$apk"
    echo "package=$pkg"
    echo "activity=$act"
    echo "native-code=$abis"
  } > "$EV/$name-result.txt"

  if ! adb install -r -t "$apk" >> "$EV/$name-result.txt" 2>&1; then
    echo "INSTALL FAILED" | tee -a "$EV/$name-result.txt"
    err "$name: adb install failed"
    continue
  fi

  adb logcat -c >/dev/null 2>&1
  adb logcat -b crash -c >/dev/null 2>&1
  start=$(adb shell am start -W -n "$pkg/$act" 2>&1)
  echo "$start" | tee -a "$EV/$name-result.txt"
  sleep 8

  adb shell dumpsys window windows > "$EV/$name-window.txt" 2>&1
  adb shell dumpsys activity activities > "$EV/$name-activities.txt" 2>&1
  adb exec-out screencap -p > "$EV/$name-screen.png" 2>/dev/null
  sleep 10
  adb logcat -d -v threadtime > "$EV/$name-logcat.txt" 2>&1
  adb logcat -d -b crash -v threadtime > "$EV/$name-crash.txt" 2>&1
  pid=$(adb shell pidof "$pkg" 2>/dev/null | tr -d '\r')
  alive=$([ -n "$pid" ] && echo yes || echo no)
  echo "pid=${pid:-none} alive_after_18s=$alive" | tee -a "$EV/$name-result.txt"
  adb shell dumpsys window windows | grep -E "Window\{.*$pkg|mCurrentFocus" | head -10 | tee -a "$EV/$name-result.txt"

  symbolize "$EV/$name-logcat.txt" "$EV/$name-symbols.txt"
  cat "$EV/$name-crash.txt" >> "$EV/$name-logcat.txt"

  echo "---- logcat lines that matter ($name)"
  grep -E 'SDL|FATAL|signal [0-9]+|backtrace|UnsatisfiedLinkError|AndroidRuntime|PROBE:|nativeSetupJNI|EGL|libSDL3|libmain|libmojoexec' \
    "$EV/$name-logcat.txt" | head -80
  echo "---- symbolization ($name)"
  head -40 "$EV/$name-symbols.txt"

  adb shell am force-stop "$pkg" >/dev/null 2>&1
  adb uninstall "$pkg" >/dev/null 2>&1
done

adb pull /data/tombstones "$EV/tombstones" >/dev/null 2>&1 || echo "no tombstones pulled"
ls -l "$EV" | sed 's/^/  /'
# The workflow calls this script as a single command, so the summary is written here.
{
  echo "### sample control run"
  echo '```'
  ls -l "$EV" 2>/dev/null
  echo '```'
} >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
echo "RESULT OK run"
exit 0
