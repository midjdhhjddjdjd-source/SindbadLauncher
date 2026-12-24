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

# Sindbad 的改动（见 patches/ 和 NOTICE.md）：两个导出入口，让加载了自己那份
# libSDL3 的 JVM 把 JavaVM、activity 类和窗口注入进去，从而不需要 SDLActivity。
for p in patches/*.patch; do
  [ -e "$p" ] || continue
  if ! git -C "$SRC" apply --check "$PWD/$p" 2>/dev/null; then
    echo "RESULT FAIL patch does not apply: $p"
    exit 1
  fi
  git -C "$SRC" apply "$PWD/$p" || { echo "RESULT FAIL patch $p"; exit 1; }
  echo "applied $(basename "$p")"
done
# 打了补丁就该在这两处看到我们的名字；看不到就是补丁没落到树上
echo "after patch: c=$(grep -c 'SDL_Android_InjectJNI' "$SRC/src/core/android/SDL_android.c" 2>/dev/null) "\
     "sym=$(grep -c 'SDL_Android_InjectJNI' "$SRC/src/dynapi/SDL_dynapi.sym" 2>/dev/null)"
echo "license: $(head -1 "$SRC/LICENSE.txt")"

# MojoSDL 的 CMakeLists 在 export() 里引用了一个本项目里并不存在的 mojoexec 目标
# （Mojo 自己的集成库提供的）。用 CMAKE_PROJECT_INCLUDE 补一个空的 INTERFACE 目标，
# 不改上游源码就能配置通过。
# MojoSDL 依赖 MojoLauncher/mojoexec（MIT）的头文件和库：先按同一 ABI 构建它
MOJOEXEC_REPO="${MOJOEXEC_REPO:-https://github.com/MojoLauncher/mojoexec.git}"
MOJOEXEC_SHA="${MOJOEXEC_SHA:-52e770a6699b44ed708f74316e01fc43a98666da}"
rm -rf MojoExec
git init -q MojoExec
git -C MojoExec remote add origin "$MOJOEXEC_REPO"
git -C MojoExec fetch -q --depth 1 origin "$MOJOEXEC_SHA" || { echo "RESULT FAIL fetch mojoexec"; exit 1; }
git -C MojoExec checkout -q FETCH_HEAD
echo "mojoexec $(git -C MojoExec rev-parse HEAD) license=$(head -1 MojoExec/LICENSE)"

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
  MJB="mjbuild-$ABI"
  rm -rf "$MJB"
  # mojoexec 的 fake_dlfcn.c 用了 bool 却没有 include <stdbool.h>，用编译参数补上，不改上游源码
  cmake -S MojoExec -B "$MJB" \
    -DCMAKE_C_FLAGS="-include stdbool.h" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-24 -DCMAKE_BUILD_TYPE=Release \
    > "$OUT/mojoexec-configure-$ABI.log" 2>&1
  echo "mojoexec configure exit=$?"
  cmake --build "$MJB" --parallel 4 > "$OUT/mojoexec-build-$ABI.log" 2>&1
  echo "mojoexec build exit=$?"
  ls -l "$MJB"/*.so 2>/dev/null | sed 's/^/  /'
  for f in "$MJB"/lib*.so; do [ -f "$f" ] && cp "$f" "$OUT/$(basename "$f" .so)-$ABI.so"; done
  cmake -S "$SRC" -B "$BUILD" \
    -DCMAKE_PROJECT_INCLUDE="$STUB" \
    -DCMAKE_C_FLAGS="-I$PWD/MojoExec/include" \
    -DCMAKE_SHARED_LINKER_FLAGS="-L$PWD/$MJB -lmojoexec" \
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
    NM_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"
    if [ -x "$NM_BIN" ]; then
      SYMS=$(mktemp)
      { "$NM_BIN" -D --defined-only "$so" 2>/dev/null || true; } > "$SYMS"
      echo "nm: SDL_Init exported=$(grep -c ' T SDL_Init' "$SYMS")"
      echo "nm: total dynamic symbols=$(wc -l < "$SYMS")"
      echo "nm: lines matching Inject:"
      grep -i inject "$SYMS" || echo "  (none)"
      for sym in SDL_Android_InjectJNI SDL_Android_InjectWindow; do
        if ! grep -q "$sym" "$SYMS"; then
          echo "RESULT FAIL $sym is not in the dynamic symbol table of $ABI libSDL3.so"
          rm -f "$SYMS"
          exit 1
        fi
      done
      rm -f "$SYMS"
      echo "inject entry points exported for $ABI"
    fi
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
