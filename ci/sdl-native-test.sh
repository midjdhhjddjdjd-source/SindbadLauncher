#!/usr/bin/env bash
# 把最小原生 SDL3 测试编进 debug APK。走的是和真实游戏一样的加载路径：
# SDLActivity 加载 libSDL3.so，再加载带 main 的 libsdltest.so。
set -euo pipefail

OUT_DIR=ZalithLauncher/src/debug/jniLibs/x86_64
mkdir -p "$OUT_DIR"

TC="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
CLANG="$TC/x86_64-linux-android26-clang"
if [ ! -x "$CLANG" ]; then
  echo "RESULT FAIL no clang at $CLANG"
  exit 1
fi

INCLUDE_DIR=${SDL_INCLUDE_DIR:-MojoSDL/include}
LIB_DIR=${SDL_LIB_DIR:-mojosdl-out}
if [ ! -d "$INCLUDE_DIR/SDL3" ]; then
  echo "RESULT FAIL no SDL3 headers at $INCLUDE_DIR"
  exit 1
fi
if [ ! -f "$LIB_DIR/libSDL3-x86_64.so" ]; then
  echo "RESULT FAIL no libSDL3-x86_64.so in $LIB_DIR"
  exit 1
fi

# 用一个叫 libSDL3.so 的链接文件去连，这样 DT_NEEDED 记的是运行时的真名
LINK_DIR=$(mktemp -d)
ln -sf "$PWD/$LIB_DIR/libSDL3-x86_64.so" "$LINK_DIR/libSDL3.so"

"$CLANG" -shared -fPIC -O2 -Wall \
  -I "$INCLUDE_DIR" \
  -o "$OUT_DIR/libsdltest.so" \
  ci/sdl-native-test/main.c \
  -L "$LINK_DIR" -lSDL3 -llog

echo "RESULT OK libsdltest.so $(stat -c%s "$OUT_DIR/libsdltest.so") bytes"
"$TC/llvm-nm" -D --defined-only "$OUT_DIR/libsdltest.so" | grep -E " T SDL_main" || {
  echo "RESULT FAIL libsdltest.so does not export SDL_main"
  exit 1
}
