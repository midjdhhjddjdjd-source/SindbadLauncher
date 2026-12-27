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
    echo "RESULT FAIL the game never reached Setting user with the migrated account"
    exit 1
  fi
  if [ -z "$GAME_PID" ]; then
    echo "RESULT FAIL the game process is gone after the launch"
    exit 1
  fi
  echo "RESULT OK migration stages passed and the migrated account launched the game"
  exit 0
fi
echo "RESULT OK account database migration stages all passed"
