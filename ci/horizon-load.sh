#!/usr/bin/env bash
# 在模拟器上验证重编出来的引擎库能不能被 Android 的动态链接器装进来。
# 先试 linker64 --list（只解析依赖），再用一个最小 Java 类真的 System.load 一次。
set -uo pipefail
OUT=${1:-evidence}
mkdir -p "$OUT"
adb wait-for-device
echo "boot_completed=$(adb shell getprop sys.boot_completed | tr -d '\r')"
adb push loader.dex /data/local/tmp/loader.dex | tail -n 1
fail=0
for f in libs/*.so; do
  n=$(basename "$f")
  echo "===== $n"
  adb push "$f" "/data/local/tmp/$n" | tail -n 1
  adb shell "chmod 644 /data/local/tmp/$n"
  echo "--- linker --list"
  adb shell "/system/bin/linker64 --list /data/local/tmp/$n" 2>&1 | tee "$OUT/$n.linker.txt" || true
  echo "--- System.load"
  adb shell "CLASSPATH=/data/local/tmp/loader.dex app_process /system/bin Loader /data/local/tmp/$n" 2>&1 | tee "$OUT/$n.load.txt" || true
  if grep -q "LOADED:" "$OUT/$n.load.txt"; then
    echo "LOAD_OK: $n"
  elif grep -q "instead of EM_X86_64" "$OUT/$n.load.txt"; then
    # 宿主是 x86_64：arm64 库当然装不进来，这不是库的问题，只是这台机器验证不了。
    echo "SKIP_ARCH: $n (built for another CPU; this emulator cannot load it)"
  else
    echo "LOAD_FAILED: $n"
    fail=1
  fi
done
exit "$fail"
