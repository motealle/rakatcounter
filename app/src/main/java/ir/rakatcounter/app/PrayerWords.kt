package ir.rakatcounter.app

internal enum class PrayerWord(val title: String, val stages: Set<Int> = emptySet()) {
    Takbir("الله اکبر", setOf(0, 1, 3, 4, 5)),
    Iqama("اذکار اقامه"),
    IqamaEnd("پایان اقامه"),
    QadQamat("قد قامت الصلاة"),
    Recitation("بسم الله الرحمن الرحیم"),
    Rise("سمع الله لمن حمده", setOf(2)),
    Tasbih("سبحان الله"),
    TasbihSequence("سه بار سبحان الله"),
    Salawat("رب صل علی محمد و آل محمد"),
    Qunut("دعای قنوت"),
    Rising("بحول الله و قوته اقوم و اقعد", setOf(0)),
    Salam("السلام علیکم و رحمت الله و برکاته"),
    Bow("ذکر رکوع"),
    Prostration("ذکر سجده");

    companion object {
        val samples = listOf(Takbir, Recitation, Rise, Rising, Tasbih, TasbihSequence,
            Salawat, Salam, Qunut, Bow, Prostration, QadQamat, IqamaEnd)
    }
}

internal enum class VoiceMode(val title: String, val samples: Boolean) {
    Acoustic("پالس گفتار و حسگرها", false),
    Samples("تطبیق نمونهٔ صوتی و حسگرها", true);

    companion object {
        fun read(saved: String?) = if (saved == Acoustic.name) Acoustic else Samples
    }
}
