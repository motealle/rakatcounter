# قواعد کار روی رکعت‌شمار

- برنامه اندروید (Kotlin + Compose) است؛ کد در `app/src/main/java/ir/rakatcounter/app/`. معماری در `doc/technology.md`.
- از نسخهٔ ۳۲ کد از صفر بازنویسی شده (شمارش با حسگر نزدیکی). کد نسخه‌های ۰۰ تا ۳۱ فقط در تگ `v0.31.0` و سندش در `doc/technology-31.md` است؛ بی‌درخواست مالک به آن برنگرد.
- سایت و بازبینی: `site/`؛ نشانی انتشار https://rc.motealle.ir/ (به‌روزرسانی: `/update.json`، نسخه‌ها: `/t/NN/`).
- انتشار فقط با `release/version.txt` و APK امضاشده `release/NN.apk` (گردش‌کار `release.yml`). نسخه‌ی منتشرشده را تغییر نده؛ نسخه‌ی تازه = شماره‌ی بعدی. کلید امضا و secretها را در repo نگذار.
- `site/darskhoon/` پروژه‌ی دیگری است که به‌صورت تاریخی در همین repo منتشر می‌شود؛ بدون درخواست صریح دست نزن.
- ساخت محلی: JDK 17 + Gradle 8.9 + Android SDK 35 (`gradle :app:assembleRelease`). آزمون شبیه‌ساز تشخیص: `gradle :app:testDebugUnitTest` (داده‌ی ساختگی؛ جای آزمون میدانی را نمی‌گیرد).
- تغییر دیدنی = نسخه‌ی تازه + به‌روزرسانی README/`doc/` مرتبط.
