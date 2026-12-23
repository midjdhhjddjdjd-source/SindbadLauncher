#!/usr/bin/env bash
# Reach the launcher's real screens on the emulator and take screenshots.
# Only screens we actually reach are captured; nothing is staged or mocked.
set -uo pipefail

PKG=com.sindbad.launcher.app
ACT=$PKG/com.movtery.zalithlauncher.ui.activities.SplashActivity
OUT=shots
mkdir -p "$OUT"

dump_ui() {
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

screen_text() {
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

tap_text() {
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

tap_frac() {
  # $1 = x fraction, $2 = y fraction
  local x y
  x=$(python3 -c "print(int($W*$1))")
  y=$(python3 -c "print(int($H*$2))")
  echo "tap_frac $1,$2 -> $x,$y"
  adb shell input tap "$x" "$y"
}

current_focus() {
  adb shell dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | sed 's/.*u0 //;s/}.*//'
}

tour_visible() {
  screen_text | grep -qi 'tap any blank\|tap here to\|اضغط على أي\|اضغط هنا'
}

dismiss_dialogs() {
  # 赞助/更新之类的对话框会盖住首页，先关掉
  local label
  for label in '^إغلاق$|^close$|^关闭$|^cancel$|^إلغاء$' '^ok$|^حسناً$|^确定$'; do
    tap_text "$label" && sleep 3 || true
  done
}

dismiss_tour() {
  # 新手引导的气泡会挡住界面；每次点一块真正空白的区域，一步步走完它
  local i text
  for i in $(seq 1 14); do
    text=$(screen_text)
    case "$text" in
      *"Tap any blank"*|*"Tap here to"*|*"Welcome to"*|*"اضغط على أي"*|*"اضغط هنا"*|*"مرحب"*)
        echo "tour[$i] visible, tapping blank area"
        tap_frac 0.5 0.15
        sleep 3
        ;;
      *) echo "tour[$i] clear"; return 0 ;;
    esac
  done
  return 1
}

wait_home() {
  local i focus
  for i in $(seq 1 40); do
    focus=$(current_focus)
    case "$focus" in
      *SplashActivity*) sleep 5 ;;
      *"$PKG"*) echo "home focus at $i: $focus"; return 0 ;;
      *) sleep 5 ;;
    esac
  done
  return 1
}

APK=$(find apks -name '*.apk' | head -1)
echo "apk=$APK"
adb install -r "$APK" || { echo "RESULT FAIL install"; exit 1; }

# 模拟器这块屏很小，按实际分辨率算比例坐标
WM=$(adb shell wm size | tr -d '\r' | tail -1)
W=$(echo "$WM" | sed 's/.*: *//' | cut -dx -f1)
H=$(echo "$WM" | sed 's/.*: *//' | cut -dx -f2)
echo "screen=${W}x${H}"

adb logcat -c
adb shell am start -n "$ACT" || true
sleep 12

# 启动屏要解包运行时，点 Install 直到离开
for i in $(seq 1 40); do
  focus=$(current_focus)
  echo "boot[$i] focus=$focus"
  case "$focus" in
    *SplashActivity*) tap_text '^install$|^تثبيت$|^安装$' || true; sleep 12 ;;
    *"$PKG"*) echo "left splash at $i"; break ;;
    *) sleep 10 ;;
  esac
done

wait_home || echo "RESULT FAIL never reached home"
dismiss_dialogs
dismiss_tour || echo "tour would not clear"
dismiss_dialogs

sleep 3
echo "=== 01 clean home: $(screen_text)"
adb exec-out screencap -p > "$OUT/01-home.png"

# 设置：先按 content-desc 找齿轮，找不到就按顶栏最右的位置点
before=$(screen_text)
tap_text '^settings$|^إعدادات$|^الإعدادات$|^设置$' || { echo "gear not found by text, using the top-right corner"; tap_frac 0.965 0.07; }
sleep 6
after=$(screen_text)
echo "=== 02 settings: $after"
if [ "$before" = "$after" ]; then
  echo "RESULT note: settings did not open (screen unchanged)"
else
  adb exec-out screencap -p > "$OUT/02-settings.png"
fi
adb shell input keyevent 4
sleep 3

# 账号管理：顶栏第二个人形图标，或卡片上的 Add Account
before=$(screen_text)
tap_text '^add account$|^إضافة حساب$|^添加账号$' || { echo "no add-account text, tapping the accounts icon"; tap_frac 0.80 0.07; }
sleep 6
after=$(screen_text)
echo "=== 03 accounts: $after"
if [ "$before" = "$after" ]; then
  echo "RESULT note: account manager did not open (screen unchanged)"
else
  adb exec-out screencap -p > "$OUT/03-accounts.png"
fi
adb shell input keyevent 4
sleep 3

# 版本列表
if tap_text 'no installed versions|versions|الإصدارات|النسخ'; then
  sleep 5
  echo "=== 04 versions: $(screen_text)"
  adb exec-out screencap -p > "$OUT/04-versions.png"
fi

# 切到阿拉伯语，再拍同一张首页
echo "=== switching locale to ar-EG"
adb root >/dev/null 2>&1
sleep 3
adb wait-for-device
adb shell "setprop persist.sys.locale ar-EG"
adb shell "setprop ctl.restart zygote" >/dev/null 2>&1 || adb shell "stop; start"
sleep 25
adb wait-for-device
echo "locale now: $(adb shell getprop persist.sys.locale | tr -d '\r')"

adb shell am start -n "$ACT" || true
sleep 20
wait_home || echo "RESULT FAIL no home after locale change"
dismiss_dialogs
dismiss_tour || echo "tour would not clear in Arabic"
dismiss_dialogs
sleep 3
echo "=== 05 home ar: $(screen_text)"
adb exec-out screencap -p > "$OUT/05-home-ar.png"

ls -l "$OUT"
adb shell pidof "$PKG" || echo "app process gone"
