#!/usr/bin/env bash
# Build the LWJGL natives we ship for the game JVM, for one ABI, from a LWJGL source tree.
#
#   scripts/build-lwjgl-natives.sh <lwjgl-source-dir> <abi> <output-dir> [<lwjgl-version>]
#
# Why this exists: LWJGL publishes no Android natives. Two of its modules have C that has to be
# cross-compiled (core and opengl); everything else either is pure Java (sdl, glfw, vulkan, vma
# are bindings that dlopen a library) or is a third-party library we already ship (freetype,
# shaderc, stb, tinyfd, nanovg, spng). The third-party ones are copied from the AAR of the set we
# already ship, because their bytes do not depend on the LWJGL Java version.
#
# Two filters, both found by compiling rather than by guessing, and both are deliberate:
#
#  core: the generated io_uring bindings (org_lwjgl_system_linux_liburing_*) do not compile for
#        Android at all: there is no io_uring there, and those files assume glibc's errno and
#        sigset_t. They stay dropped.
#
#        libffi used to be dropped here as well, on the note that "Minecraft uses neither"
#        Upcalls nor LibFFI. Minecraft 26.4 falsified that: its Vulkan bootstrap calls
#        org.lwjgl.system.libffi.LibFFI.FFI_TYPE_DOUBLE through APIUtil.apiStdcall, and the
#        lwjgl-sdl bindings it uses for its window are built on libffi too (71 of their classes
#        reference it). Without libffi in liblwjgl.so both paths die with
#        UnsatisfiedLinkError. So libffi is now built for the target ABI and linked in.
#  opengl: five of the 194 generated files are Windows or X11 only (WGL, Win32 keyed mutex, Win32
#        semaphore, X11 sync object, and the WGL extension file). They include WindowsLWJGL.h or
#        X11 headers and cannot build for Android; the other 189 build clean.
#
# Everything is compiled for API 28, which is the floor our APKs use.
set -euo pipefail

SRC=${1:?usage: build-lwjgl-natives.sh <lwjgl-source-dir> <abi> <output-dir> [<version>]}
ABI=${2:?}
OUT=${3:?}
VERSION=${4:-3.4.3}

FFI_VERSION=${FFI_VERSION:-3.8.0}

case "$ABI" in
  arm64-v8a)   TARGET=aarch64-linux-android28; DEFINE=LWJGL_ARM64; FFI_ARCH=aarch64; HOST_TRIPLE=aarch64-linux-android ;;
  armeabi-v7a) TARGET=armv7a-linux-androideabi28; DEFINE=LWJGL_ARM32; FFI_ARCH=arm; HOST_TRIPLE=armv7a-linux-androideabi ;;
  x86)         TARGET=i686-linux-android28; DEFINE=LWJGL_X86; FFI_ARCH=x86; HOST_TRIPLE=i686-linux-android ;;
  x86_64)      TARGET=x86_64-linux-android28; DEFINE=LWJGL_X64; FFI_ARCH=x86; HOST_TRIPLE=x86_64-linux-android ;;
  *) echo "unknown abi: $ABI" >&2; exit 2 ;;
esac

NDK=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}
[ -n "$NDK" ] || { echo "set ANDROID_NDK_HOME" >&2; exit 2; }
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang --target=$TARGET"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"

M="$SRC/modules/lwjgl/core/src/main"
G="$SRC/modules/lwjgl/core/src/generated/c"
OM="$SRC/modules/lwjgl/opengl/src/main"
OG="$SRC/modules/lwjgl/opengl/src/generated/c"
DEST="$OUT/assets/app_runtime/lwjgl/$VERSION/natives/$ABI"
mkdir -p "$DEST"

COMMON="-O3 -fPIC -shared -pthread -DNDEBUG -DLWJGL_LINUX -D$DEFINE -U_FORTIFY_SOURCE -D_FORTIFY_SOURCE=0 -D_GNU_SOURCE -D_FILE_OFFSET_BITS=64"
INC="-I$M/c -I$M/c/linux -I$M/c/dependencies/miniz -I$M/c/libffi -I$M/c/libffi/$FFI_ARCH"
[ "$FFI_ARCH" = x86 ] && INC="$INC -DX86_64"

echo "== libffi $FFI_VERSION for $ABI"
mkdir -p "$OUT"
OUT_ABS=$(cd "$OUT" && pwd)
# configure 只接受绝对路径的 --prefix
FFI_PREFIX="$OUT_ABS/libffi/$ABI"
if [ ! -f "$FFI_PREFIX/lib/libffi.a" ]; then
  mkdir -p "$FFI_PREFIX"
  work=$(mktemp -d)
  curl -sSL "https://github.com/libffi/libffi/releases/download/v$FFI_VERSION/libffi-$FFI_VERSION.tar.gz" -o "$work/ffi.tar.gz"
  tar -xzf "$work/ffi.tar.gz" -C "$work"
  (
    cd "$work/libffi-$FFI_VERSION"
    ./configure --host="$HOST_TRIPLE" --prefix="$FFI_PREFIX" \
      --enable-static --disable-shared --disable-docs \
      CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang --target=$TARGET" \
      AR="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar" \
      RANLIB="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ranlib" \
      CFLAGS="-O3 -fPIC" > "$work/configure.log" 2>&1 || { tail -40 "$work/configure.log"; exit 1; }
    make -j"$(nproc)" > "$work/make.log" 2>&1 || { tail -40 "$work/make.log"; exit 1; }
    make install > "$work/install.log" 2>&1 || { tail -40 "$work/install.log"; exit 1; }
  )
  rm -rf "$work"
fi
[ -f "$FFI_PREFIX/lib/libffi.a" ] || { echo "libffi did not build for $ABI" >&2; exit 1; }
ls -l "$FFI_PREFIX/lib/libffi.a"

echo "== core for $ABI"
CORE_SRC=$(ls $M/c/*.c $G/*.c $G/linux/*.c $M/c/dependencies/miniz/*.c \
  | grep -v 'liburing')
# libffi 自己的头文件优先，保证结构和链接进去的库是同一版
# LWJGL 自带的头文件优先：它对应 3.8.0，和这里链接的库必须同版本
$CC $COMMON $INC -I"$FFI_PREFIX/include" -o "$DEST/liblwjgl.so" $CORE_SRC -L"$FFI_PREFIX/lib" -lffi
"$STRIP" --strip-unneeded "$DEST/liblwjgl.so"

echo "== opengl for $ABI"
GL_SRC=$(ls "$OG"/*.c | grep -v -E 'WGL|Win32|X11|GLX')
$CC $COMMON $INC -I"$OM/c" -I"$OM/c/linux" -o "$DEST/liblwjgl_opengl.so" $GL_SRC
"$STRIP" --strip-unneeded "$DEST/liblwjgl_opengl.so"

echo "== third-party natives copied from the set we already ship"
PREV=${PREV_AAR:-ZalithLauncher/libs/lwjgl-$VERSION-natives-release.aar}
# 没有同版本的 AAR 时退回我们已经在发的那一套：第三方库的字节与 LWJGL 的 Java 版本无关
[ -f "$PREV" ] || PREV=ZalithLauncher/libs/lwjgl-3.4.3-natives-release.aar
[ -f "$PREV" ] || { echo "no previous natives AAR to copy third-party libraries from" >&2; exit 1; }
TMP=$(mktemp -d)
unzip -q "$PREV" "assets/app_runtime/lwjgl/*/natives/$ABI/*" -d "$TMP"
for f in "$TMP"/assets/app_runtime/lwjgl/*/natives/"$ABI"/*.so; do
  case "$(basename "$f")" in
    liblwjgl.so|liblwjgl_opengl.so) continue ;;
  esac
  cp "$f" "$DEST/"
done
rm -rf "$TMP"

echo "== SDL3, if the SDL AAR carries this ABI"
SDL_AAR=${SDL_AAR:-ZalithLauncher/libs/SDL-release.aar}
TMP=$(mktemp -d)
if unzip -q "$SDL_AAR" "jni/$ABI/libSDL3.so" -d "$TMP" 2>/dev/null; then
  cp "$TMP/jni/$ABI/libSDL3.so" "$DEST/"
  echo "   added libSDL3.so"
else
  echo "   no libSDL3.so for $ABI in $SDL_AAR"
fi
rm -rf "$TMP"

ls -l "$DEST"
sha256sum "$DEST"/*.so
