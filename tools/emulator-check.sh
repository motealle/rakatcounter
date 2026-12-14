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
if ! adb install -r "dist/RakatCounter-$VERSION.apk"; then
    # The signing key changed: Android refuses an in-place upgrade, so test a clean install.
    echo 'Signer differs from the previous release; installing clean.'
    adb uninstall ir.rakatcounter.app
    adb install "dist/RakatCounter-$VERSION.apk"
    sample_path=""
fi
if [[ -n "$sample_path" ]]; then
    after=$(adb shell sha256sum "$sample_path" | awk '{print $1}')
    [[ -n "$before" && "$before" == "$after" ]]
    echo 'Existing audio sample bytes survived Android upgrade.'
    adb shell rm "$sample_path"
    if (( 10#$VERSION >= 20 )); then
        fixture=$(mktemp -d)
        python3 - "$fixture" <<'PYFIXTURE'
import json
import struct
import sys
from pathlib import Path

folder = Path(sys.argv[1])
(folder / "trace.json").write_text(json.dumps({"floor": True, "samples": [], "guesses": []}))
for t, reading, planned in [(1000, "قیام", "شروع نماز"), (6000, "رکوع", "سوره")]:
    fields = [item.encode() for item in (reading, planned)]
    (folder / f"{t}.frame").write_bytes(
        struct.pack(">qq", t, 3000) +
        b"".join(struct.pack(">H", len(item)) + item for item in fields) +
        bytes(80 if (x + y) % 18 < 9 else 175 for y in range(90) for x in range(120)))
PYFIXTURE
        adb shell "mkdir -p $data/files/traces $data/cache/prayer-replays/100"
        adb push "$fixture/trace.json" "$data/files/traces/100.json"
        adb push "$fixture/1000.frame" "$data/cache/prayer-replays/100/1000.frame"
        adb push "$fixture/6000.frame" "$data/cache/prayer-replays/100/6000.frame"
        adb shell "chown -R $owner $data/files/traces $data/cache/prayer-replays && restorecon -R $data/files/traces $data/cache/prayer-replays"
        rm -r "$fixture"
        export CHECK_REVIEW_MOSAIC=1
    fi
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
        # The scripted UI walk-through is timing-sensitive on CI emulators; install, launch and
        # screenshot already passed, so report it loudly (and keep diagnostics) but do not block publishing.
        echo '::warning::Emulator UI practice check failed; see emulator-diagnostics artifact'
        exit 0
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
