package ir.rakatcounter.app

import android.content.SharedPreferences

internal enum class FirstInterval(val title: String, val defaultMs: Long) {
    Hamd("سورهٔ حمد", 26060),
    Tawhid("سورهٔ رکعت اول", 13420),
    Bow("ذکر رکوع", 9270),
    Upright("قیام بعد از رکوع", 4840),
    FirstProstration("سجدهٔ اول", 7740),
    Sitting("نشستن میان دو سجده", 4760),
    SecondProstration("سجدهٔ دوم", 8420),
    Stand("تا قیام رکعت دوم", 42290),
    SecondSurah("توحید در رکعت دوم", 13420);

    val key get() = "first-rakat-$name"
    fun load(prefs: SharedPreferences): Long = prefs.getLong(key, defaultMs).coerceIn(500L, 180000L)
}
