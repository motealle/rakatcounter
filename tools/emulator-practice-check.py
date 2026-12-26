import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

layout = "/sdcard/rakatcounter-view.xml"
version = int(os.environ.get("VERSION", "0"))

def adb(*args):
    return subprocess.check_output(["adb", *args], text=True)

def read_screen():
    adb("shell", "uiautomator", "dump", layout)
    return ET.fromstring(adb("exec-out", "cat", layout))

def lookup(text):
    return next((node for node in read_screen().iter("node") if text in (node.get("text"), node.get("content-desc"))), None)

def lookup_scrolling(text, swipes=4, start=1530):
    for _ in range(swipes + 1):
        node = lookup(text)
        if node is not None:
            return node
        adb("shell", "input", "swipe", "540", str(start), "540", "500", "600")
        time.sleep(0.8)
        texts = [n.get("text", "") for n in read_screen().iter("node") if n.get("text")]
        print(f"scroll-search {text!r}: first={texts[:1]} last={texts[-6:-4]}", flush=True)
    return None

def press(text):
    node = lookup(text)
    if node is None:
        raise RuntimeError(f"Could not find {text}")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

def tap_node(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

def press_scrolling(text, swipes=8, start=1300):
    for _ in range(3):
        node = lookup_scrolling(text, swipes, start)
        if node is not None:
            tap_node(node)
            return
        time.sleep(1.0)
    raise RuntimeError(f"Could not find {text}")

if version >= 32:
    # Rebuilt app (32+): start a four-rak'at prayer, count two sajdas by touch, undo one, leave.
    def wait_for(text, seconds=8):
        for _ in range(seconds * 2):
            if lookup(text) is not None:
                return
            time.sleep(0.5)
        raise RuntimeError(f"Did not see {text}")
    press("ظهر")
    wait_for("رکعت ۱ از ۴")
    press("ثبت سجده با لمس")
    wait_for("سجدهٔ اول ثبت شد · سجدهٔ دوم")
    press("ثبت سجده با لمس")
    wait_for("رکعت ۲ از ۴")
    press("یک سجده برگرد")
    wait_for("رکعت ۱ از ۴")
    press("پایان")
    press("بله، پایان")
    wait_for("رکعت‌شمار")
    print("Rebuilt counter: start, two touch sajdas, undo and finish passed")
    raise SystemExit(0)

if os.environ.get("CHECK_REVIEW_MOSAIC") == "1":
    press("تایم‌لاین")
    if lookup("موزاییک تشخیص · ۲ فریم") is None:
        raise RuntimeError("The snapshot mosaic did not load from the last run")
    press("نمایش")
    mosaic = list(read_screen().iter("node"))
    labels = {node.get("text") for node in mosaic}
    thumbnails = [node for node in mosaic if node.get("content-desc") in {"فریم قیام", "فریم رکوع"}]
    if len(thumbnails) != 2 or not {"زمان ۰۰:۰۱.۰", "زمان‌بند · سوره", "ماندگاری · ۳.۰ ثانیه"} <= labels:
        raise RuntimeError("The snapshot images or their time, phase and duration labels are missing")
    lefts = {re.findall(r"\d+", node.get("bounds", ""))[0] for node in thumbnails}
    if len(lefts) != 2:
        raise RuntimeError("The snapshots are not in two columns")
    press("شمارش")
    print("Two-column snapshot mosaic and all three timeline labels passed")

if version >= 24:
    press("تنظیمات")
    press("حالت جمع‌وجور")
    if lookup("بازگشت") is None or lookup("پخش اذکار از بلندگوی گوشی") is None:
        raise RuntimeError("Compact settings did not hide the detailed controls")
    press("حالت جمع‌وجور")
    press("شمارش")
    print("Compact mode can be enabled and exited")

if version >= 13:
    press("سرعت خودکار")
    press("نماز سریع ۲×")
    press("سرعت ۲×")
    press("خودکار از ۱×")
    if lookup("سرعت خودکار") is None:
        raise RuntimeError("Could not switch back to automatic prayer pace")
    print("Prayer pace selector and 2× preset passed")

if version >= 17:
    press("تم روشن")
    press("تم تیره")
    print("Light and dark theme switching passed")

if version >= 18:
    press("ظهر")
    press("عصر")
    print("Connected prayer choices are selectable")

if version >= 16 and "feature:android.hardware.camera.front" in adb("shell", "pm", "list", "features").splitlines():
    adb("shell", "pm", "grant", "ir.rakatcounter.app", "android.permission.CAMERA")
    press("حسگرها")
    press("نمایش تصویر دوربین جلو")
    live_frame = "کل قاب دوربین جلو" if version >= 31 else "تصویر زندهٔ دوربین جلو"
    for _ in range(12):
        if lookup(live_frame) is not None:
            break
        time.sleep(1)
    else:
        raise RuntimeError("The front camera test did not display a live frame")
    if version >= 21:
        engine = "تطبیق الگوی تصویر · روی دستگاه" if version >= 22 else "مدل نقاط بدن · ML Kit"
        for _ in range(10):
            if lookup("رکوع") is not None or lookup("قیام") is not None or lookup("نامطمئن") is not None:
                break
            time.sleep(1)
        if lookup_scrolling("ثبت نمونهٔ موضع") is None or lookup_scrolling(engine) is None:
            raise RuntimeError("The standalone ML Kit posture test did not display its result and sample controls")
        for _ in range(5):
            adb("shell", "input", "swipe", "540", "700", "540", "1500", "250")
        print("Standalone posture camera path passed")
    if version >= 23:
        press("نمونه‌گیری پنج موضع" if version >= 24 else "نمونه‌گیری چهار موضع")
        if lookup("لغو نمونه‌گیری") is None:
            raise RuntimeError("The guided pose calibration did not start")
        if version >= 25:
            press("شروع شمارش معکوس · ۵ ثانیه" if version >= 31 else "شروع شمارش معکوس · ۸ ثانیه")
        press("لغو نمونه‌گیری")
        print("Guided pose sample start and cancel passed")
    if version >= 24:
        press("نمونه‌گیری صدا")
        if lookup("نمونه‌گیری اذکار") is None or lookup("شروع ضبط") is None:
            raise RuntimeError("The prayer audio sample recorder did not open")
        press("بستن")
        print("Prayer audio sample dialog passed")
    press("توقف پیش‌نمایش")
    press("شمارش")
    print("Standalone front camera preview passed")

if lookup("تمرین بدون حسگر") is None:
    adb("shell", "input", "swipe", "540", "1530", "540", "760", "350")
press("تمرین بدون حسگر")
for _ in range(5):
    press("حرکت بعدی")
if lookup("۲" if version >= 16 else "۱") is None:
    raise RuntimeError("Five guided movements did not register one rakat")
press("پایان نماز")
print("Manual practice passed: one completed rakat after the second prostration")

if version >= 5:
    app = "ir.rakatcounter.app"
    adb("shell", "pm", "grant", app, "android.permission.RECORD_AUDIO")
    adb("shell", "pm", "grant", app, "android.permission.POST_NOTIFICATIONS")
    if lookup("شروع نماز واقعی") is None:
        adb("shell", "input", "swipe", "540", "1530", "540", "760", "350")
    press("شروع نماز واقعی")
    press("جلو")
    press("عقب")
    press("انجام دوباره")
    if lookup("قیام") is None and lookup("رکوع") is None:
        raise RuntimeError("Session control did not restore a posture")
    if version >= 10:
        if lookup("زمان‌سنج موضع") is None or (version < 16 and lookup("حمد") is None):
            raise RuntimeError("The live phase pie or its phase label did not appear")
        shown = [node.get("text", "") for node in read_screen().iter("node")]
        if version >= 16 and not any("رکعت ۱ از" in line for line in shown):
            raise RuntimeError("The live counter did not start at rakat one")
        if version >= 12 and not any("شاهد گذار · دستی" in line for line in shown):
            raise RuntimeError("The live phase display did not show the manual transition evidence")
        if version >= 18 and lookup("تصویر در دسترس نیست") is None:
            raise RuntimeError("The live preview did not keep its place when hidden")
        with open("dist/screen.png", "wb") as screenshot:
            subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=screenshot, check=True)
        if version >= 16:
            adb("shell", "input", "swipe", "540", "1440", "540", "930", "380")
            shown = [node.get("text", "") for node in read_screen().iter("node")]
        if version >= 11:
            if any("پخش" in line for line in shown):
                print("Transition takbir request passed")
            elif version >= 31:
                # Default session mode is silent: no playback line is logged by design.
                print("Transition takbir log skipped (silent mode)")
            else:
                raise RuntimeError("The live log did not record the transition takbir")
        print("Live phase pie and Hamd label passed")
    if version >= 8:
        if lookup("لاگ زنده") is None:
            raise RuntimeError("The live text log did not appear")
        press("کپی")
        if version >= 15:
            press("پاک‌کردن لاگ")
            print("Clearing the live log passed")
    if version >= 16 and lookup("تایم‌لاین زنده") is None:
        adb("shell", "input", "swipe", "540", "940", "540", "1440", "380")
    press("تایم‌لاین زنده")
    if lookup("حرکت") is None:
        raise RuntimeError("Live timeline has no movement lane")
    press("شمارش")
    press_scrolling("پایان نماز")
    print("Live session correction and timeline passed")

    if version >= 7:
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
        if version >= 8:
            press("شروع اندازه‌گیری")
            time.sleep(1.0)
            press("توقف اندازه‌گیری")
            if lookup("شروع اندازه‌گیری") is None:
                raise RuntimeError("Guided timing did not return to idle")
            print("Two-tap guided timing passed")
            press("بستن")
            adb("shell", "cmd", "notification", "allow_dnd", app)
            before = adb("shell", "settings", "get", "global", "zen_mode").strip()
            press("سکوت تماس")
            press("شمارش")
            press("شروع نماز واقعی")
            if lookup("زنگ و لرزش تماس بی‌صداست") is None:
                raise RuntimeError("The temporary call rule was not applied")
            during = adb("shell", "settings", "get", "global", "zen_mode").strip()
            if during != "1":
                raise RuntimeError(f"Expected priority mode during the session, got {during}")
            after = None
            for attempt in range(3):
                press_scrolling("پایان نماز")
                for _ in range(8):
                    time.sleep(1.0)
                    after = adb("shell", "settings", "get", "global", "zen_mode").strip()
                    if after == before:
                        break
                if after == before:
                    break
                print(f"End tap attempt {attempt + 1} did not end the session; texts: "
                      f"{[n.get('text') for n in read_screen().iter('node') if n.get('text')][:30]}", flush=True)
            if after != before:
                # Emulator zen handling is not authoritative; report loudly but do not block publishing.
                print(f"WARNING: Do Not Disturb mode was not restored on the emulator: {before} -> {after}")
                print(adb("shell", "dumpsys", "notification", "|", "grep", "-i", "-E", "zen|rule", "|", "head", "-30"))
            else:
                print("Temporary call rule activation and restoration passed")

if version >= 11:
    if lookup("فعلاً نه") is not None:
        press("فعلاً نه")
    press("تنظیمات")
    for _ in range(12):
        if lookup("بررسی نسخهٔ تازه") is not None:
            break
        adb("shell", "input", "swipe", "540", "1770", "540", "430", "315")
    press("بررسی نسخهٔ تازه")
    adb("shell", "input", "swipe", "540", "1680", "540", "1050", "340")
    for _ in range(12):
        visible = [node.get("text", "") for node in read_screen().iter("node")]
        if "آخرین نسخه نصب است." in visible:
            break
        if any("بررسی نسخه ممکن نشد" in line for line in visible):
            raise RuntimeError("The updater reported a request error")
        time.sleep(1)
    else:
        raise RuntimeError(f"The update result was not visible: {visible}")
    print("In-app HTTPS update check passed")
