#!/usr/bin/env bash
# Reach the launcher's real home screen on the emulator and take screenshots.
# Only screens we actually reach are captured; nothing is staged or mocked.
set -uo pipefail

PKG=com.sindbad.launcher.app
OUT=shots
mkdir -p "$OUT"

dump_ui() {
  # $1 = local file to write the hierarchy into
  local out="$1" i
  for i in 1 2 3 4 5; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    if adb shell cat /sdcard/ui.xml > "$out" 2>/dev/null && grep -q '<hierarchy' "$out"; then
      return 0
    fi
    sleep 2
  done
  return 1
}

tap_text() {
  # $1 = regex over text/content-desc; taps the centre of the first match
  local pattern="$1" bounds
  dump_ui /tmp/ui.xml || { echo "dump failed while looking for /$pattern/"; return 1; }
  bounds=$(python3 - "$pattern" /tmp/ui.xml <<'PY'
import re, sys, xml.etree.ElementTree as ET
pattern, path = sys.argv[1], sys.argv[2]
try:
    tree = ET.parse(path)
except Exception as exc:
    print("PARSE_FAIL %s" % exc, file=sys.stderr)
    sys.exit(1)
for node in tree.iter('node'):
    fields = [(node.get('text') or '').strip(), (node.get('content-desc') or '').strip()]
    if any(f and re.search(pattern, f, re.I) for f in fields):
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds') or '')
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
print("NO_MATCH", file=sys.stderr)
sys.exit(1)
PY
) || { echo "no tap target for /$pattern/"; return 1; }
  echo "tap /$pattern/ at $bounds"
  adb shell input tap $bounds
  return 0
}

screen_text() {
  # prints every visible text/content-desc on the current screen
  dump_ui /tmp/ui-now.xml || { echo "(no ui dump)"; return 1; }
  python3 - /tmp/ui-now.xml <<'PY'
import sys, xml.etree.ElementTree as ET
try:
    tree = ET.parse(sys.argv[1])
except Exception:
    print("(no ui dump)")
    raise SystemExit(0)
seen = []
for node in tree.iter('node'):
    for key in ('text', 'content-desc'):
        value = node.get(key)
        if value and value.strip():
            seen.append(value.strip())
print(' | '.join(dict.fromkeys(seen))[:1500])
PY
}

current_focus() {
  adb shell dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | sed 's/.*u0 //;s/}.*//'
}

APK=$(find ZalithLauncher/build/outputs -name '*x86_64*.apk' 2>/dev/null | head -1)
if [ -z "$APK" ]; then
  APK=$(find apks -name '*.apk' | head -1)
fi
echo "apk=$APK"
adb install -r "$APK" || { echo "RESULT FAIL install"; exit 1; }

adb logcat -c
adb shell am start -n "$PKG/com.movtery.zalithlauncher.ui.activities.SplashActivity" || true
sleep 15

# 启动屏要求点一次 Install 才解包运行时（离线版要解四个运行时，可能要几分钟）。
# 每 15 秒看一次：还在启动屏就再点一次 Install，并把屏幕文字写进日志。
left_splash=0
for i in $(seq 1 40); do
  focus=$(current_focus)
  echo "step[$i] focus=$focus"
  case "$focus" in
    *SplashActivity*)
      echo "step[$i] text: $(screen_text)"
      tap_text '^install$|^تثبيت$|^安装$' || true
      sleep 15
      ;;
    *"$PKG"*)
      echo "left splash at step $i: $focus"
      left_splash=1
      break
      ;;
    *)
      sleep 10
      ;;
  esac
done
echo "left_splash=$left_splash"

# 首次启动可能弹出协议/欢迎框
for label in 'agree|accept|continue|ok|got it|موافق|أوافق|متابعة|同意|确定|接受|继续'; do
  tap_text "$label" && sleep 3 || true
done

sleep 5
echo "=== screen after splash: $(screen_text)"
adb exec-out screencap -p > "$OUT/01-after-splash.png"

sleep 8
echo "=== home screen: $(screen_text)"
adb exec-out screencap -p > "$OUT/02-home.png"

if tap_text 'settings|设置|الإعدادات'; then
  sleep 5
  echo "=== settings screen: $(screen_text)"
  adb exec-out screencap -p > "$OUT/03-settings.png"
  adb shell input keyevent 4
  sleep 3
fi

if tap_text 'versions|version list|installed|download|版本|下载|الإصدارات'; then
  sleep 5
  echo "=== second screen: $(screen_text)"
  adb exec-out screencap -p > "$OUT/04-more.png"
fi

ls -l "$OUT"
adb shell pidof "$PKG" || echo "app process gone"
