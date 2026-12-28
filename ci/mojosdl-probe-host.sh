#!/usr/bin/env bash
# Build the probe variant's SDL host.
#
# Their libSDL3.so registers its whole JNI table on git/mojo/sdl/SDLActivity
# (src/core/android/SDL_android.c: SDL_JAVA_PREFIX git_mojo_sdl) and exports only
# nativeSetupJNI dynamically. Their android-project template ships the same classes
# under org.libsdl.app, so nothing binds: the probe died at SDLActivity.java:433 with
# "No implementation found for org.libsdl.app.SDLActivity.nativeGetVersion()".
#
# This script takes their template Java, moves it into the package the library
# actually registers against, and applies the contract fixes the sample control
# proved necessary (run 51463340274, branch mojosdl-sample-control):
#   1. package org.libsdl.app -> git.mojo.sdl;
#   2. SDL.setupJNI(getInitSubsystems()) before their onCreate version check;
#   3. every JNINativeMethod table in SDL_android.c reconciled against the copied
#      classes, plus a no-op stub for each static callback their jni_bindings
#      classes declare and the template lacks, plus SDLCursor/GrabListener.
# The three patch functions are the control's, reused unchanged.
#
# Usage: ci/mojosdl-probe-host.sh [OUT_JAVA_DIR]
#   MOJOSDL_DIR  their pinned source tree   (default: MojoSDL)
#   OUT_JAVA_DIR the host classes           (default: ZalithLauncher/src/debug/java/git/mojo/sdl)
set -euo pipefail
err() { echo "::error::$*"; }

MOJOSDL=${MOJOSDL_DIR:-MojoSDL}
OUT=${1:-ZalithLauncher/src/debug/java/git/mojo/sdl}
TEMPLATE=$MOJOSDL/android-project/app/src/main/java/org/libsdl/app
REF=$MOJOSDL/jni_bindings/src/main/java/git/mojo/sdl
C_SRC=$MOJOSDL/src/core/android/SDL_android.c

for need in "$TEMPLATE" "$REF" "$C_SRC"; do
  [ -e "$need" ] || { err "probe host: missing $need"; echo "RESULT FAIL probe host: missing $need"; exit 1; }
done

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

echo "=== probe host: $TEMPLATE -> $OUT (package git.mojo.sdl)"
rm -rf "$OUT"
mkdir -p "$OUT"
cp "$TEMPLATE"/*.java "$OUT"/
# 1. their native registers JNI against git/mojo/sdl/*; the template's Java is org.libsdl.app
sed -i 's/org\.libsdl\.app/git.mojo.sdl/g' "$OUT"/*.java
# 5. two callbacks take their own helper types, so bring those across too
for extra in SDLCursor.java GrabListener.java; do
  if [ -f "$REF/$extra" ]; then cp "$REF/$extra" "$OUT/$extra"; fi
done
# 2. their library exports only nativeSetupJNI; bind the rest before the version check
patch_setupjni "$OUT/SDLActivity.java"
# 3. reconcile every JNINativeMethod table against the copied classes
patch_jni_declarations "$OUT" "$C_SRC"
# 4. stub the static callbacks their jni_bindings classes declare and the template lacks
for cls in SDLActivity SDLControllerManager SDLAudioManager SDLInputConnection HIDDeviceManager; do
  if [ -f "$REF/$cls.java" ] && [ -f "$OUT/$cls.java" ]; then
    patch_missing_callbacks "$OUT/$cls.java" "$REF/$cls.java" "$cls"
  else
    echo "  $cls: no reference or no template class, skipped"
  fi
done

grep -q 'SDL.setupJNI(getInitSubsystems());' "$OUT/SDLActivity.java" \
  || { err "probe host: setupJNI patch did not land"; echo "RESULT FAIL probe host: setupJNI"; exit 1; }
echo "=== probe host classes ($(ls "$OUT"/*.java | wc -l) files)"
ls "$OUT" | sed 's/^/  /'
echo "RESULT OK probe host"
