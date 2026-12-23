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

# MojoSDL 的 CMakeLists 在 export() 里引用了一个本项目里并不存在的 mojoexec 目标
# （Mojo 自己的集成库提供的）。用 CMAKE_PROJECT_INCLUDE 补一个空的 INTERFACE 目标，
# 不改上游源码就能配置通过。
STUB="$PWD/mojoexec-stub.cmake"
cat > "$STUB" <<'CMAKE'
if(NOT TARGET mojoexec)
  add_library(mojoexec INTERFACE)
endif()
CMAKE
echo "stub: $STUB"

overall=0
for ABI in arm64-v8a x86_64; do
  echo "================ build $ABI"
  BUILD="build-$ABI"
  rm -rf "$BUILD"
  cmake -S "$SRC" -B "$BUILD" \
    -DCMAKE_PROJECT_INCLUDE="$STUB" \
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
    NM="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"
    echo "  symbols our Java bindings call:"
    for sym in SDL_Init SDL_InitSubSystem SDL_CreateWindow SDL_PushEvent SDL_PollEvent SDL_Quit SDL_CreateSystemCursor SDL_SetCursor SDL_GetDefaultCursor SDL_SetRelativeMouseMode SDL_GetError; do
      if "$NM" -D --defined-only "$so" 2>/dev/null | grep -q " T $sym$"; then echo "    $sym yes"; else echo "    $sym NO"; fi
    done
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
