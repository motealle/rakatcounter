import re
import subprocess
import time
import xml.etree.ElementTree as ET

layout = "/sdcard/rakatcounter-view.xml"

def adb(*args):
    return subprocess.check_output(["adb", *args], text=True)

def read_screen():
    adb("shell", "uiautomator", "dump", layout)
    return ET.fromstring(adb("exec-out", "cat", layout))

def lookup(text):
    return next((node for node in read_screen().iter("node") if node.get("text") == text), None)

def press(text):
    node = lookup(text)
    if node is None:
        raise RuntimeError(f"Could not find {text}")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

if lookup("تمرین بدون حسگر") is None:
    adb("shell", "input", "swipe", "540", "1530", "540", "760", "350")
press("تمرین بدون حسگر")
for _ in range(5):
    press("حرکت بعدی")
if lookup("۱") is None:
    raise RuntimeError("Five guided movements did not register one rakat")
press("پایان جلسه")
print("Manual practice passed: one completed rakat after the second prostration")

if __import__("os").environ.get("VERSION") in ("05", "06", "07", "08"):
    app = "ir.rakatcounter.app"
    adb("shell", "pm", "grant", app, "android.permission.RECORD_AUDIO")
    adb("shell", "pm", "grant", app, "android.permission.POST_NOTIFICATIONS")
    if lookup("شروع شمارش با حسگر") is None:
        adb("shell", "input", "swipe", "540", "1530", "540", "760", "350")
    press("شروع شمارش با حسگر")
    press("جلو")
    press("عقب")
    press("انجام دوباره")
    if lookup("قیام") is None and lookup("رکوع") is None:
        raise RuntimeError("Session control did not restore a posture")
    press("تایم‌لاین زنده")
    if lookup("حرکت") is None:
        raise RuntimeError("Live timeline has no movement lane")
    press("شمارش")
    press("پایان جلسه")
    print("Live session correction and timeline passed")

    if __import__("os").environ.get("VERSION") in ("07", "08"):
        if lookup("این جلسه چطور بود؟") is None:
            raise RuntimeError("End of session did not show satisfaction prompt")
        press("فعلاً نه")
        if lookup("تنظیم زمان‌بندی رکعت اول") is None:
            adb("shell", "input", "swipe", "540", "1550", "540", "760", "380")
        press("تنظیم زمان‌بندی رکعت اول")
        if lookup("ویرایش") is None:
            press("تنظیمات")
        press("ویرایش")
        if lookup("سورهٔ حمد") is None:
            raise RuntimeError("First-rakat timing editor did not open")
        print("End-session satisfaction prompt and first-rakat editor passed")
        if __import__("os").environ.get("VERSION") == "08":
            press("شروع اندازه‌گیری")
            time.sleep(1.0)
            # The live elapsed time intentionally changes the button's text.
            stop = next((node for node in read_screen().iter("node")
                if (node.get("text") or "").startswith("توقف ·")), None)
            if stop is None:
                raise RuntimeError("Guided timing did not start")
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", stop.get("bounds", "")))
            adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
            if lookup("شروع اندازه‌گیری") is None:
                raise RuntimeError("Guided timing did not return to idle")
            print("Two-tap guided timing passed")
