#!/usr/bin/env bash
# 能不能在这台机器上做 CDS：直接用它自己的 java 跑 -Xshare:dump，看 JVM 自己怎么说。
# 这一条不通，后面全部作废，所以先问这一条。
set -uo pipefail
PKG=com.sindbad.launcher.app.debug
ARCH=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
echo "=== CDS probe (abi=$ARCH)"
# 运行时不在 files/runtimes，而是在 files/games/runtimes（安装目录跟着游戏走）
RUNTIMES=$(adb shell run-as $PKG ls files/games/runtimes 2>/dev/null | tr -d '\r')
if [ -z "$RUNTIMES" ]; then
  RUNTIMES=$(adb shell run-as $PKG ls files/runtimes 2>/dev/null | tr -d '\r')
fi
echo "runtimes: $(echo "$RUNTIMES" | tr '\n' ' ')"
JRE=$(echo "$RUNTIMES" | grep -iE 'internal|jre|25' | head -1)
if [ -z "$JRE" ]; then
  echo "CDS-PROBE no unpacked runtime to test"
  exit 0
fi
echo "runtime under test: $JRE"
echo "--- layout"
adb shell run-as $PKG sh -c "cd files/games/runtimes/$JRE && ls -l | head -20" | head -22
JAVA_PATH=$(adb shell run-as $PKG sh -c "cd files/games/runtimes/$JRE && find . -maxdepth 4 -name java -type f 2>/dev/null | head -3" | tr -d '\r' | head -1)
echo "java at: ${JAVA_PATH:-<not found>}"
if [ -z "$JAVA_PATH" ]; then
  echo "CDS-PROBE no java binary in this runtime; layout above is the answer"
  exit 0
fi
JRE_DIR="files/games/runtimes/$JRE"
echo "--- java -version"
adb shell run-as $PKG sh -c "cd $JRE_DIR && LD_LIBRARY_PATH=lib:lib/$ARCH:. $JAVA_PATH -version 2>&1" | head -6
echo "--- java -Xshare:dump -Xlog:cds=info"
adb shell run-as $PKG sh -c "cd $JRE_DIR && LD_LIBRARY_PATH=lib:lib/$ARCH:. $JAVA_PATH -Xshare:dump -Xlog:cds=info 2>&1" | head -40
echo "--- archive on disk?"
adb shell run-as $PKG sh -c "cd $JRE_DIR && ls -l lib/$ARCH/server/*.jsa classes.jsa lib/$ARCH/*.jsa 2>&1" | head -6
echo "=== end CDS probe"
