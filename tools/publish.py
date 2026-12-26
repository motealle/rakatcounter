import ftplib
import hashlib
import html
import io
import os
from pathlib import Path
import re
import ssl
import sys
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from datetime import datetime, timezone
import json
import uuid

version, version_name, output = sys.argv[1:]
if not re.fullmatch(r"\d{2}", version) or not re.fullmatch(r"[\d.]+", version_name):
    raise SystemExit("Invalid release number")

output = Path(output)
run = os.environ["GITHUB_RUN_ID"] + "-" + os.environ["GITHUB_RUN_ATTEMPT"]
apk = f"RakatCounter-{version}.apk"
feedback_enabled = int(version) >= 3
digest = hashlib.sha256((output / apk).read_bytes()).hexdigest()
app_cert = (output / "signature.txt").read_text().strip()
fa = str.maketrans("0123456789", "۰۱۲۳۴۵۶۷۸۹")

def page(title, body, style, home, footer=""):
    return f"""<!doctype html><html lang="fa" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>{html.escape(title)}</title><link rel="stylesheet" href="{style}"></head><body>
<header><a class="brand" href="{home}"><span>◈</span>رکعت‌شمار</a></header>
<main>{body}</main><footer><span>رکعت‌شمار · اندروید</span>{footer}</footer></body></html>""".encode()

def app_page(prefix, archive, stylesheet, home, footer):
    number = version.translate(fa)
    extra = ("<p>بیپ‌های ملودیک قابل‌آزمایش و بازخورد اختیاری در بخش تنظیمات در دسترس‌اند.</p>"
        if feedback_enabled else "")
    if int(version) >= 5:
        extra += "<p>زمان‌بندی برگرفته از ثبت یک نماز واقعی، تایم‌لاین همگام و اصلاح زندهٔ وضعیت در این نسخه آمادهٔ آزمون است.</p>"
    if int(version) >= 7:
        extra += "<p>در نسخهٔ ۰۷ می‌توانید هشت فاصلهٔ رکعت اول را تنظیم کنید و پس از جلسه رضایتتان را ثبت کنید.</p>"
    if int(version) >= 8:
        extra += "<p>در نسخهٔ ۰۸، زمان‌سنجی با دو لمس، تشخیص خودکار سطح ثابت و سکوت موقت تماس‌ها اضافه شده‌اند.</p>"
    if int(version) >= 9:
        extra += "<p>در نسخهٔ ۰۹، نمونهٔ شخصی ذکرها، گفتار محلی، لاگ رنگی و محاسبهٔ اوقات با موقعیت گوشی در دسترس‌اند. گذارهای بدون قرینه با هشدار مشخص می‌شوند.</p>"
    if int(version) >= 10:
        extra += "<p>در نسخهٔ ۱۰، زمان‌سنج دایره‌ای وضعیت‌ها، مکث متناسب با موضع و بررسی به‌روزرسانی از داخل برنامه در دسترس‌اند.</p>"
    if int(version) >= 11:
        extra += "<p>در نسخهٔ ۱۱، مکث‌ها کوتاه‌تر شده‌اند، زمان انتظار در دایرهٔ جداگانه دیده می‌شود و تکبیر گذار دوباره پخش می‌شود.</p>"
    if int(version) >= 12:
        extra += f'<p>نسخهٔ ۱۲ پنجرهٔ زودهنگام گذار و نمایش دلیل تمدید را اضافه می‌کند. <a href="{prefix}technology.md" download>دانلود سند فنی Markdown</a></p>'
    if int(version) >= 13:
        extra += "<p>نسخهٔ ۱۳ تنظیم سرعت ۰٫۷۵× تا ۲× و تطبیق خودکار با ریتم ذکرهای تشخیص‌داده‌شده را اضافه می‌کند.</p>"
    if int(version) >= 14:
        extra += "<p>در نسخهٔ ۱۴، شنیدن تکبیر با پالس سبز اعلام می‌شود و قنوت زمان‌سنج جداگانه دارد.</p>"
    if int(version) >= 15:
        extra += "<p>در نسخهٔ ۱۵، قرینهٔ تصویری اختیاری برای گوشیِ روی زمین، حالت ساعت با حسگر مچ و پاک‌کردن لاگ اضافه شده‌اند.</p>"
    if int(version) >= 16:
        extra += "<p>در نسخهٔ ۱۶، شمارهٔ رکعت جاری از یک شروع می‌شود و آزمون دوربین جلو پیش‌نمایش رنگی ۵۰۰ × ۵۰۰ دارد.</p>"
    if int(version) >= 17:
        extra += "<p>در نسخهٔ ۱۷، تصویر می‌تواند گذار را تأیید یا متوقف کند. رابط، تم روشن و تیره، راهنمای قاب دوربین و نماد متحرک نمازگزار دارد.</p>"
    if int(version) >= 18:
        extra += "<p>در نسخهٔ ۱۸، تایم‌لاین گذارها بازپخش دوثانیه‌ای دارد. تصویر دوربین و حسگر نور جداگانه نمایش داده می‌شوند و رفتار پخش ذکر پایان رکوع اصلاح شده است.</p>"
    if int(version) >= 19:
        extra += "<p>در نسخهٔ ۱۹، شمارش روی سطح ثابت با دوربین منتظر تأیید وضعیت می‌ماند. فریم تأیید کنار بازپخش هر گذار دیده می‌شود.</p>"
    if int(version) >= 20:
        extra += "<p>در نسخهٔ ۲۰، انتظار تأیید محدود است، شمارش از تصویر و صدا برای همگام‌سازی کمک می‌گیرد و تایم‌لاین موزاییک تشخیص‌ها را نشان می‌دهد.</p>"
    if int(version) >= 21:
        extra += "<p>در نسخهٔ ۲۱، مدل نقاط بدن، آزمون پیش از نماز، ثبت نمونهٔ تصویری، موزاییک PNG و آزمون گفتار عربی Vosk اضافه شده‌اند.</p>"
    if int(version) >= 22:
        extra += "<p>در نسخهٔ ۲۲، تطبیق الگوی تصویر و صدای نمونه‌گیری‌شده روی گوشی انجام می‌شود و به بستهٔ مدل جداگانه نیاز ندارد.</p>"
    if int(version) >= 23:
        extra += "<p>در نسخهٔ ۲۳، راهنمای نمونه‌گیری چهار موضع با شمارش معکوس سه‌ثانیه‌ای و بررسی تفاوت تصویرها اضافه شده است.</p>"
    if int(version) >= 24:
        extra += "<p>در نسخهٔ ۲۴، نمونهٔ قنوت، تشخیص گذارهای سریع، زمان‌بندی تشهد، پخش از بلندگوی گوشی و حالت جمع‌وجور اضافه شده‌اند.</p>"
    if int(version) >= 25:
        extra += "<p>در نسخهٔ ۲۵، نمونه‌گیری هر موضع با شروع دستی و فرصت بیشتر انجام می‌شود و قنوت جداگانه هم قابل ثبت است. تطبیق اذکار ضبط‌شده در همان پنجره آزمایش می‌شود.</p>"
    if int(version) >= 26:
        extra += "<p>در نسخهٔ ۲۶، نماز روی زمین یک ضبط فشردهٔ محلی برای بازبینی می‌سازد. اپ از موضع‌ها و زمان‌های تأییدشده یاد می‌گیرد و سپس صدا و تصویر را پاک می‌کند.</p>"
    if int(version) >= 32:
        return page("رکعت‌شمار برای اندروید", f"""
<section class="hero"><div>
  <span class="badge">اندروید · نسخهٔ {number} · بازسازی از صفر</span>
  <h1>رکعت‌شمار</h1>
  <p class="lead">گوشی را رو به بالا جلوی مهر بگذارید. هر بار که در سجده سرتان روی حسگر بالای صفحه می‌آید، یک سجده شمرده می‌شود و هر دو سجده یک رکعت.</p>
  <div class="actions"><a class="cta" href="{prefix}{apk}" download>دانلود APK نسخهٔ {number}</a><a href="{archive}">آرشیو نسخه‌ها</a></div>
  <p class="meta">اندروید ۸ به بالا · نسخهٔ {version_name} · بدون دوربین، میکروفن و موقعیت</p>
</div><figure><img src="{prefix}screen.png" alt="اسکرین‌شات واقعی صفحهٔ اول در اندروید"><figcaption>صفحهٔ اول · نسخهٔ {number}</figcaption></figure></section>
<section class="grid">
<article><h2>یک لمس برای شروع</h2><p>صبح، ظهر، عصر، مغرب، عشا، نافله یا هر نماز یک تا چهار رکعتی.</p></article>
<article><h2>شمارش با حسگر نزدیکی</h2><p>لرزش کوتاه برای سجده، دوتایی برای رکعت، سه‌تایی برای تشهد رکعت دوم و بلند برای پایان. اگر حسگر نبود، با لمس.</p></article>
<article><h2>اصلاح آسان</h2><p>دکمهٔ «یک سجده برگرد»، صفحهٔ کم‌نور در نماز و فهرست نمازهای اخیر روی خود گوشی.</p></article>
</section>
<p class="meta"><a href="{prefix}signing-certificate.pem">گواهی عمومی امضا</a> · <a href="{prefix}SHA256SUMS">SHA-256 فایل نصب</a> · <a href="{prefix}technology.md" download>سند فنی</a><br><code>{html.escape(app_cert)}</code></p>
<p class="meta">نسخهٔ ۳۲ بدون استفاده از کد نسخه‌های پیشین از نو نوشته شده است. نسخه‌های ۰۰ تا ۳۱ (دوربین، صدا، اوقات شرعی) در آرشیو می‌مانند.</p>
""", stylesheet, home, footer)
    latest = int(version) >= 4
    lead = ("در جیب یا روی زمین، بدون کالیبراسیون دستی شروع کنید و شواهد هر تشخیص را در تایم‌لاین ببینید."
        if latest else "رکعت‌های نماز را با کالیبره‌کردن حرکت گوشی بشمارید و پیش از استفاده، نتیجه را در یک جلسهٔ تمرین بررسی کنید.")
    feature = ("<h2>تایم‌لاین تشخیص</h2><p>نمودار حرکت و صدا را مرور کنید و حدس‌ها را تأیید یا رد کنید.</p>"
        if latest else "<h2>کالیبراسیون جیب</h2><p>برای شلوار، پیراهن و عبا، نمونه‌های حرکت را جداگانه ذخیره کنید.</p>")
    setup = ("اعلان‌های ملایم صوتی و لرزشی قابل تنظیم‌اند. حالت روی زمین بر قرینه‌های صوتی متکی است."
        if latest else "مکبّر بلوتوث به ثبت نمونهٔ صدا، آزمون خاموش و آزمایش بلندگو نیاز دارد.")
    return page("رکعت‌شمار برای اندروید", f"""
<section class="hero"><div>
  <span class="badge">اندروید · نسخهٔ {number}</span>
  <h1>رکعت‌شمار</h1>
  <p class="lead">{lead}</p>
  <div class="actions"><a class="cta" href="{prefix}{apk}" download>دانلود APK نسخهٔ {number}</a><a href="{archive}">آرشیو نسخه‌ها</a></div>
  <p class="meta">اندروید ۸ به بالا · نسخهٔ {version_name} · شمارش با صفحهٔ خاموش و آزمون مکبّر</p>
</div><figure><img src="{prefix}screen.png" alt="اسکرین‌شات واقعی صفحهٔ شمارش در اندروید"><figcaption>صفحهٔ شمارش · نسخهٔ {number}</figcaption></figure></section>
<section class="grid">
<article><h2>شمارش رکعت</h2><p>رکعت پس از سجدهٔ دوم ثبت می‌شود. نماز واجب یا نافله را از داخل برنامه انتخاب کنید.</p></article>
<article>{feature}</article>
<article><h2>آزمایش حسگرها</h2><p>دریافت حرکت، مجاورت، نور و سطح صدای میکروفن را روی همان دستگاه بررسی کنید.</p></article>
</section>
<p class="meta"><a href="{prefix}signing-certificate.pem">گواهی عمومی امضا</a> · <a href="{prefix}SHA256SUMS">SHA-256 فایل نصب</a><br><code>{html.escape(app_cert)}</code></p>
{extra}
<p class="meta">شمارش پس از شروع جلسه با صفحهٔ خاموش ادامه می‌یابد. پیشنهاد نماز از اوقات محاسباتی شهر استفاده می‌کند. {setup}</p>
""", stylesheet, home, footer)

def names(ftp):
    return {entry.rstrip("/").rsplit("/", 1)[-1] for entry in ftp.nlst()}

def fetch(ftp, remote):
    content = io.BytesIO()
    ftp.retrbinary("RETR " + remote, content.write)
    return content.getvalue()

def upload(ftp, remote, data):
    ftp.storbinary("STOR " + remote, io.BytesIO(data))
    if fetch(ftp, remote) != data:
        raise RuntimeError("Transfer verification failed")

def replace(ftp, remote, data):
    stage = remote + ".pending-" + run
    upload(ftp, stage, data)
    ftp.rename(stage, remote)
    if fetch(ftp, remote) != data:
        raise RuntimeError("Published file differs")

server = os.environ["FTP_SERVER"].strip()
address = urlsplit(server if "://" in server else "//" + server)
if not address.hostname or address.scheme not in ("", "ftp", "ftps"):
    raise SystemExit("Invalid FTP endpoint")
context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
context.check_hostname = False
context.verify_mode = ssl.CERT_NONE

snapshot = {name: (output / name).read_bytes() for name in
    (apk, "screen.png", "signature.txt", "signing-certificate.pem")}
snapshot["style.css"] = Path("site/style.css").read_bytes()
snapshot["sahel.woff2"] = Path("site/sahel.woff2").read_bytes()
snapshot["sahel-license.txt"] = Path("site/sahel-license.txt").read_bytes()
snapshot["SHA256SUMS"] = f"{digest}  {apk}\n".encode()
if int(version) >= 12:
    snapshot["technology.md"] = Path("doc/technology.md").read_bytes()
snapshot["index.html"] = app_page("", "../", "style.css", "../../", '<a href="../">همهٔ نسخه‌ها</a>')

stage = "FTP login"
try:
    with ftplib.FTP_TLS(context=context, timeout=45) as ftp:
        ftp.connect(address.hostname, address.port or 21)
        ftp.login(os.environ["FTP_USER"], os.environ["FTP_PASS"])
        ftp.prot_p()
        if address.path:
            ftp.cwd(address.path)
        root = ftp.pwd()
        stage = "preserve FTP test"
        if "ftp-test.html" not in names(ftp):
            upload(ftp, "ftp-test.html", fetch(ftp, "index.html"))
        stage = "create immutable version"
        if "t" not in names(ftp):
            ftp.mkd("t")
        ftp.cwd("t")
        versions = sorted(name for name in names(ftp) if re.fullmatch(r"\d{2}", name))
        if version in versions:
            if any(fetch(ftp, f"{version}/{name}") != data for name, data in snapshot.items()):
                raise RuntimeError("Version exists with different bytes; increment the version")
        else:
            # Versions 29 and 30 were never published (their runs failed before publishing),
            # so the archive may skip numbers; it must still only move forward.
            if versions and int(version) <= int(versions[-1]):
                raise RuntimeError("Version must be newer than the latest archived version")
            pending = "pending-" + run
            ftp.mkd(pending)
            for name, data in snapshot.items():
                upload(ftp, f"{pending}/{name}", data)
            ftp.rename(pending, version)
            versions.append(version)
        if versions[-1] != version:
            raise RuntimeError("Latest landing must not be rolled back")
        stage = "publish archive"
        notes = {"32": "بازسازی از صفر · شمارش با حسگر نزدیکی", "31": "آخرین نسخهٔ دوربین و صدا"}
        links = "".join(f'<article><h2><a href="{number}/">نسخهٔ {number.translate(fa)}</a></h2>'
            + (f'<p>{notes[number]}</p>' if number in notes else '')
            + f'<a href="{number}/RakatCounter-{number}.apk" download>دانلود APK</a></article>'
            for number in reversed(versions))
        replace(ftp, "index.html", page("آرشیو رکعت‌شمار",
            f'<h1>نسخه‌ها</h1><div class="versions">{links}</div>', "../rakatcounter.css", "../"))
        ftp.cwd(root)
        if feedback_enabled:
            stage = "publish feedback endpoint"
            if "feedback-store" not in names(ftp):
                ftp.mkd("feedback-store")
            replace(ftp, "feedback-store/.htaccess", Path("site/feedback/deny.htaccess").read_bytes())
            replace(ftp, "feedback.php", Path("site/feedback/feedback.php").read_bytes())
            stage = "verify public HTTPS feedback"
            probe = str(uuid.uuid4())
            request = Request("https://rc.motealle.ir/feedback.php",
                json.dumps({"id": probe, "version": version, "kind": "probe"}).encode(),
                {"content-type": "application/json"}, method="POST")
            with urlopen(request, timeout=20) as response:
                if response.status != 201 or json.load(response).get("id") != probe:
                    raise RuntimeError("Probe rejected")
            events = "feedback-store/events-" + datetime.now(timezone.utc).date().isoformat() + ".php"
            if probe.encode() not in fetch(ftp, events):
                raise RuntimeError("Probe was not persisted")
            try:
                with urlopen("https://rc.motealle.ir/" + events, timeout=15):
                    raise RuntimeError("Feedback log is publicly readable")
            except HTTPError as e:
                if e.code not in (403, 404):
                    raise
            print("Verified HTTPS feedback submission, FTP persistence and non-public event log")

        stage = "publish landing"
        replace(ftp, "rakatcounter.css", snapshot["style.css"])
        replace(ftp, "sahel.woff2", snapshot["sahel.woff2"])
        replace(ftp, "index.html", app_page(f"t/{version}/", "t/", "rakatcounter.css", "./",
            '<a href="ftp-test.html">صفحهٔ تست FTP</a>'))
        replace(ftp, "RakatCounter.apk", snapshot[apk])
        if int(version) >= 10:
            manifest = json.dumps({"snapshot": version, "versionName": version_name,
                "versionCode": int(version) + 1, "sha256": digest}).encode()
            replace(ftp, "update.json", manifest)
            with urlopen(f"https://rc.motealle.ir/update.json?v={version}", timeout=20) as response:
                if response.read(4096) != manifest:
                    raise RuntimeError("The public update manifest differs")
        print(f"Verified index.html, t/index.html and immutable t/{version}/{apk}")
        ftp.quit()
except Exception as error:
    raise SystemExit(f"FTP deployment failed at {stage} ({type(error).__name__})") from None
