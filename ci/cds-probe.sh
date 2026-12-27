#!/usr/bin/env bash
# 能不能在这台机器上做 CDS：直接用它自己的 java 跑 -Xshare:dump，看 JVM 自己怎么说。
# 这一条不通，后面全部作废，所以先问这一条。路径一律用绝对路径，不靠 cd。
set -uo pipefail
PKG=com.sindbad.launcher.app.debug
BASE=/data/user/0/$PKG/files/games/runtimes
ARCH=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
echo "=== CDS probe (abi=$ARCH)"
echo "--- runtimes under $BASE"
adb shell run-as $PKG ls -la "$BASE" 2>&1 | head -20
echo "--- any java binary under $BASE (depth 4)"
JAVA_PATH=$(adb shell run-as $PKG find "$BASE" -maxdepth 4 -name java -type f 2>/dev/null | tr -d '\r' | head -1)
echo "java: ${JAVA_PATH:-<not found>}"
if [ -z "$JAVA_PATH" ]; then
  echo "--- tree (depth 3), so the layout itself is the answer"
  adb shell run-as $PKG find "$BASE" -maxdepth 3 2>/dev/null | head -40
  echo "=== end CDS probe"
  exit 0
fi
JRE_DIR=$(dirname "$(dirname "$JAVA_PATH")")
echo "--- java -version from $JAVA_PATH"
adb shell run-as $PKG sh -c "cd $JRE_DIR && LD_LIBRARY_PATH=lib:lib/$ARCH:. $JAVA_PATH -version 2>&1" | head -8
echo "--- java -Xshare:dump -Xlog:cds=info"
adb shell run-as $PKG sh -c "cd $JRE_DIR && LD_LIBRARY_PATH=lib:lib/$ARCH:. $JAVA_PATH -Xshare:dump -Xlog:cds=info 2>&1" | head -40
echo "--- archive on disk?"
adb shell run-as $PKG sh -c "cd $JRE_DIR && ls -l lib/$ARCH/server/*.jsa lib/$ARCH/*.jsa classes.jsa 2>&1" | head -6
echo "=== end CDS probe"
