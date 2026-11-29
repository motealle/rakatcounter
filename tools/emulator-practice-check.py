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
