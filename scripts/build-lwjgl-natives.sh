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
# core: the generated io_uring bindings (org_lwjgl_system_linux_liburing_*) do not compile for
#       Android at all: there is no io_uring there, and those files assume glibc's errno and
#       sigset_t. They are filtered out, so the LibIOURing and LibURing APIs are absent;
#       Minecraft uses neither.
#
#       org_lwjgl_system_Upcalls.c and the three org_lwjgl_system_libffi_* bindings used to be
#       filtered out as well, because LWJGL ships only libffi's headers (modules/lwjgl/core/src/
#       main/c/libffi, 3.8.0) and not its sources, so linking them left the ffi_* symbols
#       undefined. That is what made every LibFFI class fail to initialise on device with
#       NoClassDefFoundError and no way back: a poisoned <clinit> stays poisoned for the life of
#       the process, and 71 of the 519 org/lwjgl/sdl classes reference LibFFI, so this is not
#       limited to versions that use callbacks. libffi itself is a small public tarball, so we
#       build it here, statically, per ABI and link it into liblwjgl.so. Set LIBFFI_SRC to a
#       libffi 3.8.0 source tree (the version the shipped headers describe).
#
# opengl: five of the 194 generated files are Windows or X11 only (WGL, Win32 keyed mutex, Win32
#        semaphore, X11 sync object, and the WGL extension file). They include WindowsLWJGL.h or
#        X11 headers and cannot build for Android; the other 189 build clean.
#
# Everything is compiled for API 28, which is the floor our APKs use.
set -euo pipefail

SRC=${1:?usage: build-lwjgl-natives.sh <lwjgl-source-dir> <abi> <output-dir> [<version>]}
ABI=${2:?}
OUT=${3:?}
VERSION=${4:-3.4.3}

# 64-bit targets keep 16 KB page alignment, which is what we ship today and what new devices
# require; without this flag the linker defaults to 4 KB and the .so silently regresses.
case "$ABI" in
  arm64-v8a)   TARGET=aarch64-linux-android28; DEFINE=LWJGL_ARM64; FFI_ARCH=aarch64
               FFI_HOST=aarch64-linux-android; ALIGN=-Wl,-z,max-page-size=16384 ;;
  armeabi-v7a) TARGET=armv7a-linux-androideabi28; DEFINE=LWJGL_ARM32; FFI_ARCH=arm
               FFI_HOST=arm-linux-androideabi; ALIGN= ;;
  x86)         TARGET=i686-linux-android28; DEFINE=LWJGL_X86; FFI_ARCH=x86
               FFI_HOST=i686-linux-android; ALIGN= ;;
  x86_64)      TARGET=x86_64-linux-android28; DEFINE=LWJGL_X64; FFI_ARCH=x86
               FFI_HOST=x86_64-linux-android; ALIGN=-Wl,-z,max-page-size=16384 ;;
  *) echo "unknown abi: $ABI" >&2; exit 2 ;;
esac

NDK=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}
[ -n "$NDK" ] || { echo "set ANDROID_NDK_HOME" >&2; exit 2; }
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang --target=$TARGET"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
TOOLBIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"

M="$SRC/modules/lwjgl/core/src/main"
G="$SRC/modules/lwjgl/core/src/generated/c"
OM="$SRC/modules/lwjgl/opengl/src/main"
OG="$SRC/modules/lwjgl/opengl/src/generated/c"
DEST="$OUT/assets/app_runtime/lwjgl/$VERSION/natives/$ABI"
mkdir -p "$DEST"

# libffi, static, for this ABI. Out-of-tree build so the source tree stays clean.
echo "== libffi for $ABI"
FFI_SRC=${LIBFFI_SRC:?set LIBFFI_SRC to a libffi source tree (3.8.0)}
FFI_BUILD=$(mktemp -d)
trap 'rm -rf "$FFI_BUILD"' EXIT
(
  cd "$FFI_BUILD"
  CC="$CC" CXX="$TOOLBIN/clang++ --target=$TARGET" \
  AR="$TOOLBIN/llvm-ar" RANLIB="$TOOLBIN/llvm-ranlib" STRIP="$STRIP" NM="$TOOLBIN/llvm-nm" \
  "$FFI_SRC/configure" --host="$FFI_HOST" --build=x86_64-pc-linux-gnu \
    --enable-static --disable-shared --disable-docs --disable-multi-os-directory \
    --prefix="$FFI_BUILD/out"
  make -j"$(nproc 2>/dev/null || echo 2)"
  make install
)
FFI_LIB="$FFI_BUILD/out/lib/libffi.a"
[ -f "$FFI_LIB" ] || { echo "libffi did not produce $FFI_LIB" >&2; exit 1; }

COMMON="-O3 -fPIC -shared -pthread -DNDEBUG -DLWJGL_LINUX -D$DEFINE -U_FORTIFY_SOURCE -D_FORTIFY_SOURCE=0 -D_GNU_SOURCE -D_FILE_OFFSET_BITS=64 -Wl,--exclude-libs,ALL $ALIGN"
INC="-I$M/c -I$M/c/linux -I$M/c/dependencies/miniz -I$M/c/libffi -I$M/c/libffi/$FFI_ARCH"
[ "$FFI_ARCH" = x86 ] && INC="$INC -DX86_64"

echo "== core for $ABI"
CORE_SRC=$(ls $M/c/*.c $G/*.c $G/linux/*.c $M/c/dependencies/miniz/*.c \
  | grep -v 'liburing')
$CC $COMMON $INC -o "$DEST/liblwjgl.so" $CORE_SRC "$FFI_LIB"
"$STRIP" --strip-unneeded "$DEST/liblwjgl.so"

echo "== opengl for $ABI"
GL_SRC=$(ls "$OG"/*.c | grep -v -E 'WGL|Win32|X11|GLX')
$CC $COMMON $INC -I"$OM/c" -I"$OM/c/linux" -o "$DEST/liblwjgl_opengl.so" $GL_SRC
"$STRIP" --strip-unneeded "$DEST/liblwjgl_opengl.so"

echo "== third-party natives copied from the set we already ship"
PREV=${PREV_AAR:-ZalithLauncher/libs/lwjgl-3.4.3-natives-release.aar}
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
