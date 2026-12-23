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
#        sigset_t. org_lwjgl_system_Upcalls.c needs libffi, and LWJGL ships only libffi's headers,
#        not its sources, so the link leaves 28 undefined ffi_* symbols. Dropping both means the
#        LWJGL Upcalls and LibIOURing APIs are absent; Minecraft uses neither.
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

case "$ABI" in
  arm64-v8a)   TARGET=aarch64-linux-android28; DEFINE=LWJGL_ARM64; FFI_ARCH=aarch64 ;;
  armeabi-v7a) TARGET=armv7a-linux-androideabi28; DEFINE=LWJGL_ARM32; FFI_ARCH=arm ;;
  x86)         TARGET=i686-linux-android28; DEFINE=LWJGL_X86; FFI_ARCH=x86 ;;
  x86_64)      TARGET=x86_64-linux-android28; DEFINE=LWJGL_X64; FFI_ARCH=x86 ;;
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

echo "== core for $ABI"
CORE_SRC=$(ls $M/c/*.c $G/*.c $G/linux/*.c $M/c/dependencies/miniz/*.c \
  | grep -v 'liburing' | grep -v 'Upcalls' | grep -v 'libffi_')
$CC $COMMON $INC -o "$DEST/liblwjgl.so" $CORE_SRC
"$STRIP" --strip-unneeded "$DEST/liblwjgl.so"

echo "== opengl for $ABI"
GL_SRC=$(ls "$OG"/*.c | grep -v -E 'WGL|Win32|X11|GLX')
$CC $COMMON $INC -I"$OM/c" -I"$OM/c/linux" -o "$DEST/liblwjgl_opengl.so" $GL_SRC
"$STRIP" --strip-unneeded "$DEST/liblwjgl_opengl.so"

echo "== third-party natives copied from the set we already ship"
PREV=${PREV_AAR:-ZalithLauncher/libs/lwjgl-3.4.1-natives-release.aar}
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
