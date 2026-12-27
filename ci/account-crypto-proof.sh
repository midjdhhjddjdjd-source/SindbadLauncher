#!/usr/bin/env bash
# 账号库加密的镜像证明。先装开关打开的包跑 full 模式，再装开关关掉的包（也就是用户把
# 旧包装回来的情形）跑 rollback 模式。判据在 Activity 里，这里只负责跑、收集和判定。
set -uo pipefail
PKG=com.sindbad.launcher.app.debug
ACT=$PKG/com.movtery.zalithlauncher.accountcrypto.AccountCryptoProofActivity
ON_APK="${ON_APK:-}"
OFF_APK="${OFF_APK:-}"

[ -f "$ON_APK" ] || { echo "RESULT FAIL no flag-on apk at '$ON_APK'"; exit 1; }
[ -f "$OFF_APK" ] || { echo "RESULT FAIL no flag-off apk at '$OFF_APK'"; exit 1; }

run_mode() {
  local mode="$1" out="$2" shot="$3"
  adb logcat -c
  adb shell am start -n "$ACT" --es mode "$mode" || { echo "RESULT FAIL ($mode) activity did not start"; return 1; }
  local waited=0
  while [ "$waited" -lt 240 ]; do
    sleep 10
    waited=$((waited + 10))
    adb logcat -d > "$out" 2>/dev/null || true
    if grep -aq 'RESULT OK\|RESULT FAIL' "$out"; then break; fi
  done
  # 报出 RESULT 之后再截一张：Activity 留在屏幕上，截的就是它渲染出来的提示
  sleep 4
  adb exec-out screencap -p > "$shot" 2>/dev/null || true
  adb logcat -d > "$out" 2>/dev/null || true

  echo "=== $mode stages"
  grep -a 'ACCOUNTCRYPTO' "$out" || echo "(no proof lines)"
  echo "=== crash signatures"
  grep -aE 'FATAL EXCEPTION|SIGSEGV|SIGABRT|Problematic frame' "$out" | tail -5 || true
  adb shell run-as "$PKG" ls -l databases > "db-listing-$mode.txt" 2>&1 || true
  cat "db-listing-$mode.txt"

  if grep -aq 'RESULT FAIL' "$out"; then
    echo "RESULT FAIL ($mode) $(grep -a 'RESULT FAIL' "$out" | tail -1)"
    return 1
  fi
  if ! grep -aq 'RESULT OK' "$out"; then
    echo "RESULT FAIL ($mode) the proof never reported a verdict"
    return 1
  fi
  echo "RESULT OK ($mode) $(grep -a 'RESULT OK' "$out" | tail -1)"
  return 0
}

echo "=== installing the flag-on build"
adb install -r "$ON_APK" || { echo "RESULT FAIL could not install the flag-on build"; exit 1; }
run_mode full logcat-full.txt warning-plaintext.png || exit 1

echo "=== installing the flag-off build over it (rollback, data kept)"
adb install -r "$OFF_APK" || { echo "RESULT FAIL could not install the flag-off build over the flag-on one"; exit 1; }
run_mode rollback logcat-rollback.txt warning-unreadable.png || exit 1

echo "RESULT OK account crypto: sealed rows, idempotent migration, failure path and rollback all proven on the emulator"
