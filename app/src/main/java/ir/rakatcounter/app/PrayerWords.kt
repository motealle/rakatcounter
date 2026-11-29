package ir.rakatcounter.app

internal enum class PrayerWord(val title: String, val stages: Set<Int>) {
    Takbir("الله اکبر", setOf(0,1,3,4,5)),
    Tasbih("سبحان الله", setOf()),
    Rise("سمع الله لمن حمده", setOf(2)),
    Rising("بحول الله و قوته اقوم و اقعد", setOf(0)),
    Recitation("بسم الله", setOf()),
    Bow("سبحان ربی العظیم", setOf()),
    Prostration("سبحان ربی الاعلی", setOf());

    companion object {
        fun match(text: String): PrayerWord? {
            val normalized = text.lowercase().replace(Regex("[\\u064B-\\u065F\\u0670\\u200Cـ]"), "")
                .replace('أ','ا').replace('إ','ا').replace('آ','ا').replace('ى','ی')
                .replace('ي','ی').replace('ك','ک').replace(Regex("[^\\p{L}]"), "")
            return when {
                "سمعاللهلمنحمده" in normalized -> Rise
                "بحولالله" in normalized && ("اقوم" in normalized || "اقعد" in normalized) -> Rising
                "سبحانربیالعظیم" in normalized -> Bow
                "سبحانربیالاعلی" in normalized -> Prostration
                "سبحانالله" in normalized -> Tasbih
                "بسمالله" in normalized -> Recitation
                "اللهاکبر" in normalized -> Takbir
                else -> null
            }
        }
    }
}
