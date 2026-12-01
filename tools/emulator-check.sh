#!/usr/bin/env bash
set -euo pipefail
adb shell wm size 1080x2160
adb shell wm density 440
adb shell settings put system font_scale 1.0
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0941
if (( 10#$VERSION > 0 )); then
    printf -v previous '%02d' "$((10#$VERSION - 1))"
    if [[ -f "release/$previous.apk" ]]; then
        adb install "release/$previous.apk"
    fi
fi
sample_path=""
if (( 10#$VERSION >= 15 )) && [[ -f "release/$previous.apk" ]]; then
    adb root || true
    adb wait-for-device
    if [[ "$(adb shell id -u | tr -d '\r')" == "0" ]]; then
        data=/data/user/0/ir.rakatcounter.app
        owner=$(adb shell stat -c '%u:%g' "$data" | tr -d '\r')
        [[ "$owner" =~ ^[0-9]+:[0-9]+$ ]]
        sample_path="$data/files/sample-Takbir.pcm"
        adb shell "mkdir -p $data/files && dd if=/dev/zero of=$sample_path bs=6400 count=2 && chown $owner $data/files $sample_path && restorecon -R $data/files"
        before=$(adb shell sha256sum "$sample_path" | awk '{print $1}')
    else
        echo 'Sample persistence fixture skipped because emulator ADB root was unavailable.'
    fi
fi
adb install -r "dist/RakatCounter-$VERSION.apk"
if [[ -n "$sample_path" ]]; then
    after=$(adb shell sha256sum "$sample_path" | awk '{print $1}')
    [[ -n "$before" && "$before" == "$after" ]]
    echo 'Existing audio sample bytes survived Android upgrade.'
    adb shell rm "$sample_path"
    adb unroot
    adb wait-for-device
fi
adb shell settings put secure anr_show_background 0
adb shell am force-stop com.google.android.apps.nexuslauncher
adb shell am start -W -n ir.rakatcounter.app/.MainActivity
for attempt in {1..15}; do
    adb shell uiautomator dump /sdcard/rakatcounter-view.xml >/dev/null
    adb exec-out cat /sdcard/rakatcounter-view.xml > /tmp/rakatcounter-view.xml
    if grep -F 'رکعت‌شمار' /tmp/rakatcounter-view.xml >/dev/null; then
        adb exec-out screencap -p > dist/screen.png
        test "$(wc -c < dist/screen.png)" -ge 15000
        if python3 tools/emulator-practice-check.py; then
            test "$(wc -c < dist/screen.png)" -ge 15000
            exit 0
        fi
        mkdir -p diagnostics
        adb exec-out screencap -p > diagnostics/emulator.png
        adb exec-out cat /sdcard/rakatcounter-view.xml > diagnostics/view.xml
        adb logcat -d -b crash -t 80
        adb logcat -d -s PrayerPixelCamera:*
        exit 1
    fi
    sleep 1
done
mkdir -p diagnostics
adb exec-out screencap -p > diagnostics/emulator.png
cp /tmp/rakatcounter-view.xml diagnostics/view.xml
adb logcat -d -b crash -t 80
python3 - <<'PYXML'
import xml.etree.ElementTree as ET
root = ET.parse("diagnostics/view.xml")
print([(n.get("package"), n.get("text")) for n in root.iter("node") if n.get("text")])
PYXML
echo 'Rakat Counter screen did not appear' >&2
exit 1
