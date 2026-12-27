#!/usr/bin/env bash
# Emulator run + screenshot for MeowProxy Android.
#
# This lives in a script file on purpose: the
# reactivecircus/android-emulator-runner `script:` input executes each
# line separately via `sh -c`, so multi-line constructs (if/else/fi,
# heredocs) in that input fail with shell syntax errors. The workflow
# therefore calls this file with a single line:
#   script: bash .github/scripts/emulator-test.sh
#
# MEOWPROXY_SUB_URL (from the repository secret, never printed) is
# passed through the step env. Without it we only screenshot the
# disconnected app; with it we auto-import, auto-connect, accept the
# VPN permission dialog, and screenshot the connected state.

# Per-ABI splits: the x86_64 emulator takes the x86_64 split,
# falling back to the universal APK.
APK=android/app/build/outputs/apk/release/app-x86_64-release.apk
if [ ! -f "$APK" ]; then
  APK=android/app/build/outputs/apk/release/app-universal-release.apk
fi
echo "installing $APK"
adb install -r "$APK"

if [ -z "${MEOWPROXY_SUB_URL:-}" ]; then
  adb shell am start -n com.even.meowproxy/.MainActivity
  sleep 10
  adb exec-out screencap -p > android-screenshot.png
  test -s android-screenshot.png
  echo "MEOWPROXY_SUB_URL secret not set; screenshot only (disconnected), no live connect test."
  ls -lh android-screenshot.png
else
  # Single-quote the URL inside the device shell so & / ? in the
  # subscription link are not interpreted by adb shell.
  adb shell "am start -n com.even.meowproxy/.MainActivity --es sub_url '$MEOWPROXY_SUB_URL' --ez auto_connect true"
  sleep 15
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1 || true
  python3 - <<'PYEOF'
import re, subprocess, xml.etree.ElementTree as ET
try:
    tree = ET.parse("ui.xml")
except Exception as e:
    print("no ui dump:", e); raise SystemExit(0)
for node in tree.iter("node"):
    text = (node.get("text") or "").strip()
    if text in ("OK", "Allow", "允许", "确定"):
        m = re.findall(r"\d+", node.get("bounds") or "")
        if len(m) == 4:
            x = (int(m[0]) + int(m[2])) // 2
            y = (int(m[1]) + int(m[3])) // 2
            print("tapping VPN dialog button:", text, x, y)
            subprocess.run(["adb", "shell", "input", "tap", str(x), str(y)])
            break
PYEOF
  sleep 20
  adb exec-out screencap -p > android-screenshot.png
  adb shell dumpsys connectivity | grep -i -A2 -B2 vpn | head -40 || true
  adb logcat -d -t 300 | grep -i -E "meowproxy|libbox|sing-box" | tail -50 || true
  test -s android-screenshot.png
fi
