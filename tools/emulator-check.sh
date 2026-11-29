#!/usr/bin/env bash
set -euo pipefail
adb shell wm size 1080x2160
adb shell wm density 440
adb shell settings put system font_scale 1.0
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0941
adb install "dist/RakatCounter-$VERSION.apk"
adb shell am start -W -n ir.rakatcounter.app/.MainActivity
for attempt in {1..15}; do
    adb shell uiautomator dump /sdcard/rakatcounter-view.xml >/dev/null
    if adb shell cat /sdcard/rakatcounter-view.xml | grep -Fq 'رکعت‌شمار'; then
        adb exec-out screencap -p > dist/screen.png
        test "$(wc -c < dist/screen.png)" -ge 15000
        exit 0
    fi
    sleep 1
done
echo 'Rakat Counter screen did not appear' >&2
exit 1
