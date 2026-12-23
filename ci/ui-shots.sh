#!/usr/bin/env bash
# Reach the launcher's real home screen on the emulator and take screenshots.
# Only screens we actually reach are captured; nothing is staged.
set -uo pipefail

PKG=com.sindbad.launcher.app
OUT=shots
mkdir -p "$OUT"

tap_text() {
  # $1 = regex over text/content-desc, taps the centre of the first match
  local pattern="$1"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1 || return 1
  local bounds
  bounds=$(python3 - "$pattern" <<'PY'
import re, sys, xml.etree.ElementTree as ET
pattern = sys.argv[1]
try:
    tree = ET.parse('/tmp/ui.xml')
except Exception:
    sys.exit(1)
for node in tree.iter('node'):
    text = (node.get('text') or '') + ' ' + (node.get('content-desc') or '')
    if re.search(pattern, text, re.I):
        b = node.get('bounds') or ''
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', b)
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
)
  [ -n "$bounds" ] || return 1
  adb shell input tap $bounds
  return 0
}

current_focus() {
  adb shell dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | sed 's/.*u0 //;s/}.*//'
}

APK=$(find ZalithLauncher/build/outputs -name '*x86_64*.apk' | head -1)
if [ -z "$APK" ]; then
  APK=$(find apks -name '*.apk' | head -1)
fi
echo "apk=$APK"
adb install -r "$APK" || { echo "RESULT FAIL install"; exit 1; }

adb logcat -c
adb shell am start -n "$PKG/com.movtery.zalithlauncher.ui.activities.SplashActivity" || true

# 启动屏会要求点一次 Install 才解包运行时；先点，再等它离开启动屏
for i in $(seq 1 12); do
  sleep 5
  tap_text '^install$|تثبيت' && echo "tapped install" || true
  focus=$(current_focus)
  echo "focus[$i]=$focus"
  case "$focus" in
    *SplashActivity*) continue ;;
    *"$PKG"*) break ;;
  esac
done

# 等启动屏真正消失，最多 8 分钟（离线版要解包四个运行时）
for i in $(seq 1 96); do
  focus=$(current_focus)
  echo "wait[$i]=$focus"
  case "$focus" in
    *SplashActivity*) sleep 5 ;;
    *"$PKG"*) break ;;
    *) sleep 5 ;;
  esac
done

# Accept whatever agreement dialog the launcher shows, if any
for label in 'agree|accept|continue|ok|موافق|أوافق|同意|确定|接受'; do
  tap_text "$label" && sleep 3 || true
done

sleep 5
adb exec-out screencap -p > "$OUT/01-after-splash.png"
echo "=== ui after splash"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml /tmp/ui-home.xml >/dev/null 2>&1 && python3 - <<'PY'
import xml.etree.ElementTree as ET
try:
    tree = ET.parse('/tmp/ui-home.xml')
except Exception:
    print("(no ui dump)")
    raise SystemExit(0)
seen = []
for node in tree.iter('node'):
    for key in ('text', 'content-desc'):
        value = node.get(key)
        if value and value.strip():
            seen.append(value.strip())
print(' | '.join(dict.fromkeys(seen))[:2000])
PY

adb exec-out screencap -p > "$OUT/02-home.png"

if tap_text 'settings|设置|الإعدادات'; then
  sleep 4
  adb exec-out screencap -p > "$OUT/03-settings.png"
  echo "captured settings"
fi

if tap_text 'download|install|versions|installed|版本|下载|تثبيت'; then
  sleep 4
  adb exec-out screencap -p > "$OUT/04-more.png"
  echo "captured more"
fi

ls -l "$OUT"
adb shell pidof "$PKG" || echo "app process gone"
