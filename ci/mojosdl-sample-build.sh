#!/usr/bin/env bash
# Build MojoSDL's own android-project sample from a pinned upstream revision pair
# (MojoSDL + mojoexec), for x86_64 only, and package it with the libSDL3.so and
# libmojoexec.so built here. Nothing of the launcher is built; nothing is published.
#
# The sample is their template, their Activity and their manifest. Two build
# adaptations are needed and are listed in the summary this script prints:
#   1. their app/build.gradle hooks an externalNativeBuild task that cannot exist
#      when the template's own SDL subdirectory is not present, so the hook is
#      dropped and the native build is skipped (-PEXCLUDE_NATIVE_LIBS);
#   2. their native registers its JNI methods against git/mojo/sdl/SDLActivity
#      (src/core/android/SDL_android.c: SDL_JAVA_PREFIX git_mojo_sdl), while the
#      android-project template's Java is org.libsdl.app, so a second variant
#      renames the sample's Java package to match their own native.
set -uo pipefail

# Every failure also becomes a GitHub annotation, because the job log itself needs
# a token to read; annotations are readable without one.
err() { echo "::error::$*"; }
dump() { # logfile lines prefix
  tail -"${2:-8}" "$1" 2>/dev/null | sed 's/^/::error::  /'
}

MOJOSDL_SHA="${MOJOSDL_SHA:-b997051f89c348168788730e732979e1af2aa995}"
MOJOEXEC_SHA="${MOJOEXEC_SHA:-9ec4b836e93900135bad823eaac16ebc81cf6b98}"
MOJOSDL_REPO="${MOJOSDL_REPO:-https://github.com/MojoLauncher/MojoSDL.git}"
MOJOEXEC_REPO="${MOJOEXEC_REPO:-https://github.com/MojoLauncher/mojoexec.git}"
ABI=x86_64
API=24
OUT=mojosdl-sample-out
mkdir -p "$OUT"

: "${ANDROID_NDK_HOME:=${ANDROID_NDK_LATEST_HOME:-}}"
if [ -z "${ANDROID_NDK_HOME:-}" ] || [ ! -d "$ANDROID_NDK_HOME" ]; then
  echo "RESULT FAIL no NDK (ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-})"
  err "no NDK: ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-} ANDROID_NDK_LATEST_HOME=${ANDROID_NDK_LATEST_HOME:-}"
  exit 1
fi
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
echo "ndk=$ANDROID_NDK_HOME"
echo "ndk revision: $(grep -h 'Pkg.Revision' "$ANDROID_NDK_HOME/source.properties" 2>/dev/null)"
echo "ANDROID_NDK_HOME=$ANDROID_NDK_HOME" >> "${GITHUB_ENV:-/dev/null}"

# ---------------------------------------------------------------- pinned sources
fetch() { # repo sha dir
  rm -rf "$3"; git init -q "$3"; git -C "$3" remote add origin "$1"
  git -C "$3" fetch -q --depth 1 origin "$2" || { echo "RESULT FAIL fetch $1 $2"; err "git fetch failed for $1 at $2"; exit 1; }
  git -C "$3" checkout -q FETCH_HEAD
  echo "  $3 = $(git -C "$3" rev-parse HEAD)"
}
echo "=== pinned sources"
fetch "$MOJOSDL_REPO" "$MOJOSDL_SHA" MojoSDL
fetch "$MOJOEXEC_REPO" "$MOJOEXEC_SHA" MojoExec
echo "mojosdl license: $(head -1 MojoSDL/LICENSE.txt)"
echo "mojoexec license: $(head -1 MojoExec/LICENSE)"

# ------------------------------------------------------------------- mojoexec
# Known adaptation 1: mojoexec's fake_dlfcn.c uses bool without <stdbool.h>.
echo "=== build mojoexec ($ABI)"
rm -rf "mjbuild-$ABI"
cmake -S MojoExec -B "mjbuild-$ABI" \
  -DCMAKE_C_FLAGS="-include stdbool.h" \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" -DANDROID_PLATFORM="android-$API" -DCMAKE_BUILD_TYPE=Release \
  > "$OUT/mojoexec-configure-$ABI.log" 2>&1
echo "configure exit=$?"
cmake --build "mjbuild-$ABI" --parallel 4 > "$OUT/mojoexec-build-$ABI.log" 2>&1
echo "build exit=$?"
ls -l "mjbuild-$ABI"/*.so 2>/dev/null | sed 's/^/  /'

# ---------------------------------------------------------------------- SDL3
# Known adaptation 2: MojoSDL's CMakeLists exports a mojoexec target that only
# exists inside Mojo's own integration tree; inject an INTERFACE target so the
# configure step passes without editing their sources.
echo "=== build MojoSDL libSDL3.so ($ABI)"
cat > mojoexec-stub.cmake <<'CMAKE'
if(NOT TARGET mojoexec)
  add_library(mojoexec INTERFACE)
endif()
CMAKE
rm -rf "build-$ABI"
cmake -S MojoSDL -B "build-$ABI" \
  -DCMAKE_PROJECT_INCLUDE="$PWD/mojoexec-stub.cmake" \
  -DCMAKE_C_FLAGS="-I$PWD/MojoExec/include" \
  -DCMAKE_SHARED_LINKER_FLAGS="-L$PWD/mjbuild-$ABI -lmojoexec" \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" -DANDROID_PLATFORM="android-$API" -DCMAKE_BUILD_TYPE=Release \
  -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TESTS=OFF -DSDL_EXAMPLES=OFF -DSDL_INSTALL=OFF \
  > "$OUT/configure-$ABI.log" 2>&1
cfg=$?
echo "configure exit=$cfg"
if [ $cfg -ne 0 ]; then tail -40 "$OUT/configure-$ABI.log"; err "MojoSDL cmake configure failed"; dump "$OUT/configure-$ABI.log" 10; echo "RESULT FAIL configure"; exit 1; fi
cmake --build "build-$ABI" --parallel 4 > "$OUT/build-$ABI.log" 2>&1
bld=$?
echo "build exit=$bld"
if [ $bld -ne 0 ]; then grep -i -m 25 'error:' "$OUT/build-$ABI.log"; err "MojoSDL build failed"; dump "$OUT/build-$ABI.log" 10; echo "RESULT FAIL build"; exit 1; fi
sdlso=$(find "build-$ABI" -name 'libSDL3.so' | head -1)
[ -n "$sdlso" ] || { echo "RESULT FAIL no libSDL3.so"; exit 1; }
cp "$sdlso" "$OUT/libSDL3.so"                 # unstripped: kept for addr2line
for so in "mjbuild-$ABI"/lib*.so; do [ -f "$so" ] && cp "$so" "$OUT/$(basename "$so")"; done
[ -f "$OUT/libmojoexec.so" ] || { echo "RESULT FAIL no libmojoexec.so"; exit 1; }
echo "libSDL3.so bytes=$(stat -c%s "$OUT/libSDL3.so")  libmojoexec.so bytes=$(stat -c%s "$OUT/libmojoexec.so")"
echo "--- libSDL3.so NEEDED / SONAME"
"$TOOLCHAIN/llvm-readelf" -d "$OUT/libSDL3.so" | grep -E 'SONAME|NEEDED' | sed 's/^/  /'
echo "--- JNI package the built library registers against"
"$TOOLCHAIN/llvm-nm" -D --defined-only "$OUT/libSDL3.so" | grep -o 'Java_[a-z_]*SDLActivity_nativeSetupJNI' | head -3 | sed 's/^/  /'

# ----------------------------------------------------- the sample's own libmain
# Their template builds libmain.so from app/jni/src/YourSourceHere.c, linking
# SDL3::SDL3. With -PEXCLUDE_NATIVE_LIBS Gradle skips that, so the same source is
# compiled here against the libSDL3.so we just built, which is what we want to test.
echo "=== build libmain.so from their app/jni/src/YourSourceHere.c"
CC="$TOOLCHAIN/${ABI}-linux-android${API}-clang"
build_main() { # src out
  "$CC" -shared -fPIC -O1 -o "$2" "$1" -IMojoSDL/include -L"$OUT" -lSDL3 2>&1 | head -20
  echo "  $(basename "$2") bytes=$(stat -c%s "$2" 2>/dev/null) main-symbol=$("$TOOLCHAIN/llvm-nm" -D --defined-only "$2" 2>/dev/null | grep -c ' T SDL_main$')"
  [ -f "$2" ] || { err "could not compile $(basename "$2") from $1"; return 1; }
}
build_main MojoSDL/android-project/app/jni/src/YourSourceHere.c "$OUT/libmain-sample.so"
build_main ci/mojosdl-sample-window-probe.c "$OUT/libmain-window.so"


# --------------------------------------------------------------- gradle
# Their android-project ships gradle/wrapper/gradle-wrapper.properties but no
# gradle-wrapper.jar (upstream .gitignore drops it), so ./gradlew cannot start:
# "Could not find or load main class org.gradle.wrapper.GradleWrapperMain".
# Use a real Gradle instead. 8.12 is what their own wrapper properties pin, and
# AGP 8.7.3 needs at least 8.9 (developer.android.com/build/releases/
# agp-8-7-0-release-notes: Gradle minimum 8.9, default 8.9, JDK 17).
GRADLE_VERSION="${GRADLE_VERSION:-8.12}"
ensure_gradle() {
  if [ -n "${GRADLE_BIN:-}" ] && [ -x "${GRADLE_BIN:-}" ]; then
    echo "gradle: $GRADLE_BIN"
    return 0
  fi
  local base="${RUNNER_TEMP:-/tmp}"
  local dir="$base/gradle-$GRADLE_VERSION"
  if [ ! -x "$dir/bin/gradle" ]; then
    echo "gradle: downloading $GRADLE_VERSION"
    curl -sSL -o "$base/gradle-$GRADLE_VERSION-bin.zip" \
      "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" || { err "gradle download failed"; return 1; }
    unzip -q -o "$base/gradle-$GRADLE_VERSION-bin.zip" -d "$base" || { err "gradle unzip failed"; return 1; }
  fi
  GRADLE_BIN="$dir/bin/gradle"
  [ -x "$GRADLE_BIN" ] || { err "no gradle binary at $GRADLE_BIN"; return 1; }
  echo "gradle: $GRADLE_BIN ($("$GRADLE_BIN" --version 2>/dev/null | grep -m1 '^Gradle '))"
}

# ------------------------------------------------------------------- variants
# gradle edit: drop the externalNativeBuild hook, set namespace/applicationId
gradle_edit() { # file pkg appid
  python3 - "$1" "$2" "$3" <<'PY'
import re, sys
path, pkg, appid = sys.argv[1], sys.argv[2], sys.argv[3]
src = open(path).read().splitlines(True)
out, i = [], 0
while i < len(src):
    line = src[i]
    if 'applicationVariants.all' in line:
        depth = 0
        while i < len(src):
            depth += src[i].count('{') - src[i].count('}')
            i += 1
            if depth <= 0:
                break
        continue
    out.append(line)
    i += 1
src = ''.join(out)
# no native build happens here, so the template's pinned NDK is irrelevant and
# would only make AGP try to resolve it
src = re.sub(r'\n\s*ndkVersion\s*=.*', '', src)
src = re.sub(r'namespace\s*=\s*"[^"]*"', 'namespace = "%s"' % pkg, src)
src = re.sub(r'(versionName\s+"1\.0")', r'\1\n        applicationId "%s"' % appid, src, count=1)
open(path, 'w').write(src)
PY
}


# Their android-project calls nativeGetVersion() in onCreate(), before onStart() runs
# SDL.setupJNI(). That works with upstream SDL3, whose version script exports every
# JNI entry point. MojoSDL's libSDL3.so exports exactly one: SDL_dynapi.sym lists
# Java_git_mojo_sdl_SDLActivity_nativeSetupJNI, and every other JNI method is bound
# by RegisterNatives from inside nativeSetupJNI. So the first JNI call in onCreate
# dies with "No implementation found ... nativeGetVersion". Register first, then
# check the version - which is the order their own host integration uses.
patch_setupjni() { # java file
  python3 - "$1" <<'PY2'
import sys
path = sys.argv[1]
src = open(path).read()
needle = "        if (!mBrokenLibraries) {\n            String expected_version"
add = ("        if (!mBrokenLibraries) {\n"
       "            // MojoSDL exports only nativeSetupJNI dynamically; bind the rest first.\n"
       "            SDL.setupJNI(getInitSubsystems());\n"
       "            String expected_version")
if needle not in src:
    sys.exit("patch point not found in " + path)
open(path, "w").write(src.replace(needle, add, 1))
PY2
  grep -q 'SDL.setupJNI(getInitSubsystems());' "$1" && echo "  patched: setupJNI before the version check" || { err "setupJNI patch failed"; return 1; }
}


# Third mismatch: their JNINativeMethod tables and their upstream-derived android-project
# classes disagree. RegisterNatives is all-or-nothing: one wrong entry raises
# NoSuchMethodError, leaves it pending, and the VM aborts on the next JNI call
# ("JNI DETECTED ERROR ... FindClass called with pending exception"). Their own
# jni_bindings classes are the reference; SDLActivity alone differs in four entries.
# So take every declaration from their tables themselves - fix the ones whose types
# differ, add the ones that are absent, leave identical ones (and their parameter
# names) alone - for every class the library registers.
patch_jni_declarations() { # java source dir, SDL_android.c
  python3 - "$1" "$2" <<'PY3'
import os, re, sys
java_dir, c_path = sys.argv[1], sys.argv[2]
c = open(c_path).read()
types = {'Z': 'boolean', 'I': 'int', 'F': 'float', 'V': 'void', 'J': 'long',
         'D': 'double', 'B': 'byte', 'S': 'short', 'C': 'char'}

def parse_sig(sig):
    i, params = 1, []
    while sig[i] != ')':
        arr = 0
        while sig[i] == '[':
            arr += 1; i += 1
        if sig[i] == 'L':
            j = sig.index(';', i); t = sig[i + 1:j].split('/')[-1]; i = j + 1
        else:
            t = types[sig[i]]; i += 1
        params.append(t + '[]' * arr)
    r = sig[i + 1:]
    ret = 'void' if r == 'V' else (r[1:-1].split('/')[-1] if r[0] == 'L' else types[r])
    return ret, params

def types_of(ret, params_text):
    ps = [x.strip() for x in params_text.split(',') if x.strip()]
    return ret, [re.sub(r'\s+\w+$', '', x).strip() for x in ps]

total_fixed = total_added = 0
for cls in re.findall(r'static JNINativeMethod (\w+)_tab\[\]', c):
    tab_name = cls
    java_path = os.path.join(java_dir, cls + '.java')
    if not os.path.exists(java_path):
        print("  %s: no %s.java in the template, skipped" % (cls, cls))
        continue
    m = re.search(r'static JNINativeMethod ' + tab_name + r'_tab\[\] = \{(.*?)\n\};', c, re.S)
    if not m:
        continue
    entries = re.findall(r'\{\s*"([A-Za-z0-9_]+)"\s*,\s*"([^"]+)"', m.group(1))
    src = open(java_path).read()
    fixed, added, last_end = [], [], -1
    for name, sig in entries:
        ret, params = parse_sig(sig)
        pat = re.compile(r'(?m)^([ \t]*(?:public\s+static|static\s+public|static)\s+native\s+)([A-Za-z0-9_<>\[\]\.]+)\s+' +
                         name + r'\s*\(([^)]*)\)\s*;', re.S)
        mm = pat.search(src)
        if mm:
            last_end = max(last_end, mm.end())
            if types_of(mm.group(2), mm.group(3)) != (ret, params):
                want = '%s%s %s(%s);' % (
                    mm.group(1), ret, name,
                    ', '.join('%s a%d' % (t, k) for k, t in enumerate(params)))
                fixed.append((mm.group(0).strip(), want.strip()))
                src = src[:mm.start()] + want + src[mm.end():]
        else:
            added.append('    public static native %s %s(%s);' % (
                ret, name, ', '.join('%s a%d' % (t, k) for k, t in enumerate(params))))
    if added:
        if last_end < 0:
            print("  %s: no native declarations found, skipped" % cls)
            continue
        block = "\n    // added by the sample control: their JNINativeMethod table needs these\n" + "\n".join(added)
        src = src[:last_end] + block + src[last_end:]
    if fixed or added:
        open(java_path, 'w').write(src)
    print("  %s: %d rewritten, %d added (of %d table entries)" % (cls, len(fixed), len(added), len(entries)))
    for old, new in fixed:
        print("    was: %s" % old)
        print("    now: %s" % new)
    for ln in added:
        print("    added: %s" % ln.strip())
    total_fixed += len(fixed)
    total_added += len(added)
print("  total: %d rewritten, %d added" % (total_fixed, total_added))
PY3
}


# Fourth mismatch: their native looks up callbacks on their Java classes that the
# template does not define - nativeSetupJNI does GetStaticMethodID("onSDLInit") and
# SDLControllerManager.nativeSetupJNI does GetStaticMethodID("joystickOpen"), each
# fatal: the pending NoSuchMethodError aborts the VM on the next JNI call. Their own
# jni_bindings classes are the reference for what the library expects, so add a no-op
# stub for every static method they declare that the template class lacks. The stubs
# only keep registration alive; the control does not depend on them.
patch_missing_callbacks() { # template java file, their jni_bindings java file, class name
  python3 - "$1" "$2" "$3" <<'PY3'
import re, sys
java_path, ref_path, cls = sys.argv[1], sys.argv[2], sys.argv[3]
ref = open(ref_path).read()
src = open(java_path).read()
stubs = []
for m in re.finditer(r'(?:public\s+)?static\s+(?!native)([A-Za-z0-9_<>\[\]\.]+)\s+([A-Za-z0-9_]+)\s*\(([^)]*)\)\s*\{', ref):
    ret, name, params = m.group(1), m.group(2), m.group(3).strip()
    if re.search(r'\b' + name + r'\s*\(', src):
        continue

    def param_types(text):
        out = []
        for part in text.split(','):
            part = part.strip()
            if not part:
                continue
            toks = [x for x in part.split() if x != 'final']
            t = toks[0] if len(toks) > 1 else toks[0]
            out.append(t.replace('[]', '').split('.')[-1])
        return out
    resolvable = {'int', 'boolean', 'float', 'long', 'double', 'byte', 'short', 'char',
                  'String', 'Object', 'Surface', 'Activity', 'Bitmap', 'Runnable',
                  'SDLCursor', 'GrabListener', 'CursorChangeCallback', 'CursorWarpCallback',
                  'AssetManager', 'Intent', 'IntentFilter', 'BroadcastReceiver',
                  'MotionEvent', 'KeyEvent', 'InputEvent', 'Context'}
    unknown = [t for t in param_types(params) if t not in resolvable]
    if unknown:
        print("  skip %s.%s: parameter types not in the template (%s)" % (cls, name, ', '.join(unknown)))
        continue
    body = {'void': '{ }', 'boolean': '{ return false; }', 'int': '{ return 0; }',
            'long': '{ return 0; }', 'float': '{ return 0f; }'}.get(ret, '{ return null; }')
    stubs.append('    // added by the sample control: their native looks this up\n'
                 '    public static %s %s(%s) %s' % (ret, name, params, body))
if not stubs:
    print("  %s: no missing callbacks" % cls)
    sys.exit(0)
# insert inside the class body, not at the end of the file: SDLActivity.java keeps a
# second top-level class (SDLMain) after it, and stubs dropped there compile but land
# on the wrong class, which is exactly the failure being fixed.
lines = src.splitlines(True)
try:
    first = next(i for i, l in enumerate(lines)
                 if re.search(r'\bclass\s+' + cls + r'\b', l))
except StopIteration:
    sys.exit("class %s not found in %s" % (cls, java_path))
depth, end = 0, None
for i in range(first, len(lines)):
    depth += lines[i].count('{') - lines[i].count('}')
    if depth == 0 and i > first:
        end = i
        break
if end is None:
    sys.exit("could not find the end of class %s in %s" % (cls, java_path))
lines[end:end] = ["\n"] + [st + "\n" for st in stubs]
open(java_path, 'w').write(''.join(lines))
print("  %s: added %d callback stubs: %s" % (cls, len(stubs), ', '.join(x.split('(')[0].split()[-1] for x in stubs)))
PY3
}

make_variant() { # name pkg appid mainlib pkgrename
  local name=$1 pkg=$2 appid=$3 mainlib=$4 rename=$5
  local V="variant-$name"
  echo "=== variant $name (namespace=$pkg applicationId=$appid)"
  rm -rf "$V"
  cp -r MojoSDL/android-project "$V"
  gradle_edit "$V/app/build.gradle" "$pkg" "$appid"
  if [ "$rename" = yes ]; then
    # their native registers JNI against git/mojo/sdl/*; the template's Java is
    # org.libsdl.app. Rename the sample's own Java package to match the library.
    mkdir -p "$V/app/src/main/java/git/mojo"
    mv "$V/app/src/main/java/org/libsdl/app" "$V/app/src/main/java/git/mojo/sdl"
    rmdir "$V/app/src/main/java/org/libsdl" "$V/app/src/main/java/org" 2>/dev/null
    grep -rl 'org\.libsdl\.app' "$V/app/src/main/java" "$V/app/src/main/AndroidManifest.xml" 2>/dev/null \
      | xargs -r sed -i 's/org\.libsdl\.app/git.mojo.sdl/g'
    patch_setupjni "$V/app/src/main/java/git/mojo/sdl/SDLActivity.java" || return 1
    patch_jni_declarations "$V/app/src/main/java/git/mojo/sdl" MojoSDL/src/core/android/SDL_android.c || return 1
    # two of the callbacks their class declares take their own helper types, so bring
    # those across too (both are self-contained: android.graphics.Bitmap only)
    for extra in SDLCursor.java GrabListener.java; do
      [ -f "MojoSDL/jni_bindings/src/main/java/git/mojo/sdl/$extra" ] && \
        cp "MojoSDL/jni_bindings/src/main/java/git/mojo/sdl/$extra" "$V/app/src/main/java/git/mojo/sdl/"
    done
    for cls in SDLActivity SDLControllerManager SDLAudioManager SDLInputConnection HIDDeviceManager; do
      ref="MojoSDL/jni_bindings/src/main/java/git/mojo/sdl/$cls.java"
      tpl="$V/app/src/main/java/git/mojo/sdl/$cls.java"
      [ -f "$ref" ] && [ -f "$tpl" ] || continue
      patch_missing_callbacks "$tpl" "$ref" "$cls" || return 1
    done
  fi
  mkdir -p "$V/app/src/main/jniLibs/$ABI"
  cp "$OUT/libSDL3.so" "$OUT/libmojoexec.so" "$V/app/src/main/jniLibs/$ABI/"
  for so in "$OUT"/liblinkerhook*.so; do [ -f "$so" ] && cp "$so" "$V/app/src/main/jniLibs/$ABI/"; done
  cp "$OUT/$mainlib" "$V/app/src/main/jniLibs/$ABI/libmain.so"
  ( cd "$V" && "$GRADLE_BIN" --no-daemon --console=plain assembleDebug -PEXCLUDE_NATIVE_LIBS ) \
    > "$OUT/gradle-$name.log" 2>&1
  local g=$?
  echo "  gradle exit=$g (log: $OUT/gradle-$name.log)"
  local apk="$V/app/build/outputs/apk/debug/app-debug.apk"
  if [ $g -ne 0 ] || [ ! -f "$apk" ]; then
    echo "  RESULT $name FAIL no apk"
    grep -i -m 20 -E 'error|FAILURE|what went wrong' "$OUT/gradle-$name.log" | sed 's/^/    /'
    err "gradle build failed for $name"
    grep -i -m 8 -E 'error|FAILURE:|What went wrong|Caused by' "$OUT/gradle-$name.log" | sed 's/^/::error::  /'
    return 1
  fi
  cp "$apk" "$OUT/$name.apk"
  echo "  apk bytes=$(stat -c%s "$OUT/$name.apk")"
  unzip -l "$OUT/$name.apk" | grep -E 'lib/'"$ABI"'/.*\.so' | sed 's/^/    /'
  return 0
}

ensure_gradle || exit 1
make_variant sample-asis   org.libsdl.app  org.libsdl.app         libmain-sample.so no  || echo "note: sample-asis did not build"
make_variant sample-pkgfix git.mojo.sdl    git.mojo.sdl.sample    libmain-sample.so yes || { err "sample-pkgfix did not build"; echo "RESULT FAIL sample-pkgfix"; exit 1; }
make_variant window-probe  git.mojo.sdl    git.mojo.sdl.window    libmain-window.so yes || { err "window-probe did not build"; echo "RESULT FAIL window-probe"; exit 1; }

echo "=== adaptations applied to their template (nothing else changed)"
echo "  1. app/build.gradle: dropped the applicationVariants hook that depends on externalNativeBuild;"
echo "     built with -PEXCLUDE_NATIVE_LIBS and supplied libSDL3.so, libmojoexec.so, libmain.so in jniLibs/$ABI."
echo "  2. sample-pkgfix / window-probe: sample Java package org.libsdl.app -> git.mojo.sdl to match the"
echo "     JNI package their own native registers against."
echo "  3. sample-pkgfix / window-probe: SDL.setupJNI() called before the onCreate version check, because"
echo "     their libSDL3.so exports only nativeSetupJNI dynamically and binds the rest via RegisterNatives."
echo "     sample-pkgfix / window-probe also get every JNI declaration taken from their own tables (SDLActivity differs in 4)"
echo "     plus a no-op stub for each static callback their own jni_bindings classes declare and theirs lack,"
echo "     with SDLCursor.java and GrabListener.java copied in for the two that take their own helper types."
echo "  4. window-probe: their main() extended with SDL_CreateWindow + logs (our addition, control stays sample-pkgfix)."
echo "RESULT OK build"
