#!/usr/bin/env bash
# Build MojoSDL (zlib) from a pinned upstream revision for the two ABIs we ship.
# Nothing here is published; this only proves the build and produces the .so files.
set -uo pipefail

MOJOSDL_REPO="${MOJOSDL_REPO:-https://github.com/MojoLauncher/MojoSDL.git}"
MOJOSDL_SHA="${MOJOSDL_SHA:-4c885be285a358eafd217777a3ec45dd883c3f29}"
SRC=MojoSDL
OUT=mojosdl-out
mkdir -p "$OUT"

: "${ANDROID_NDK_HOME:=${ANDROID_NDK_LATEST_HOME:-}}"
if [ -z "$ANDROID_NDK_HOME" ] || [ ! -d "$ANDROID_NDK_HOME" ]; then
  echo "RESULT FAIL no NDK (ANDROID_NDK_HOME=$ANDROID_NDK_HOME)"
  exit 1
fi
echo "ndk=$ANDROID_NDK_HOME"
echo "ndk version file: $(cat "$ANDROID_NDK_HOME/source.properties" 2>/dev/null | tr '\n' ' ')"

# pinned clone
rm -rf "$SRC"
git init -q "$SRC"
git -C "$SRC" remote add origin "$MOJOSDL_REPO"
git -C "$SRC" fetch -q --depth 1 origin "$MOJOSDL_SHA" || { echo "RESULT FAIL fetch $MOJOSDL_SHA"; exit 1; }
git -C "$SRC" checkout -q FETCH_HEAD
echo "checked out $(git -C "$SRC" rev-parse HEAD)"
echo "license: $(head -1 "$SRC/LICENSE.txt")"

overall=0
for ABI in arm64-v8a x86_64; do
  echo "================ build $ABI"
  BUILD="build-$ABI"
  rm -rf "$BUILD"
  cmake -S "$SRC" -B "$BUILD" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" \
    -DANDROID_PLATFORM=android-24 \
    -DCMAKE_BUILD_TYPE=Release \
    -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TESTS=OFF -DSDL_EXAMPLES=OFF \
    -DSDL_INSTALL=OFF \
    > "$OUT/configure-$ABI.log" 2>&1
  cfg=$?
  echo "configure exit=$cfg (log: $OUT/configure-$ABI.log)"
  if [ $cfg -ne 0 ]; then
    tail -40 "$OUT/configure-$ABI.log"
    overall=1
    continue
  fi
  cmake --build "$BUILD" --parallel 4 > "$OUT/build-$ABI.log" 2>&1
  bld=$?
  echo "build exit=$bld (log: $OUT/build-$ABI.log)"
  echo "warnings: $(grep -c -i 'warning:' "$OUT/build-$ABI.log" 2>/dev/null)"
  echo "errors:   $(grep -c -i 'error:' "$OUT/build-$ABI.log" 2>/dev/null)"
  if [ $bld -ne 0 ]; then
    grep -i -m 25 'error:' "$OUT/build-$ABI.log"
    overall=1
    continue
  fi
  so=$(find "$BUILD" -name 'libSDL3.so' | head -1)
  if [ -n "$so" ]; then
    cp "$so" "$OUT/libSDL3-$ABI.so"
    echo "libSDL3.so $ABI bytes=$(stat -c%s "$so")"
    "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" -d "$so" 2>/dev/null | grep -E 'SONAME|NEEDED' | sed 's/^/  /'
    "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm" -D --defined-only "$so" 2>/dev/null | grep -c 'Java_' | sed 's/^/  JNI symbols: /'
  else
    echo "RESULT FAIL no libSDL3.so for $ABI"
    overall=1
  fi
done

echo "=== jni bindings java sources"
find "$SRC/jni_bindings/src" -name '*.java' -o -name '*.kt' 2>/dev/null | head -40
echo "=== android-project java sources"
find "$SRC/android-project/app/src" -name '*.java' -o -name '*.kt' 2>/dev/null | head -40

echo "RESULT exit=$overall"
exit 0
