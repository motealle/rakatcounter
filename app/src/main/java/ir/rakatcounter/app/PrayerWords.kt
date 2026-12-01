package ir.rakatcounter.app

internal enum class PrayerWord(val title: String, val stages: Set<Int> = emptySet()) {
    Takbir("الله اکبر", setOf(0, 1, 3, 4, 5)),
    Recitation("بسم الله الرحمن الرحیم"),
    Rise("سمع الله لمن حمده", setOf(2)),
    Tasbih("سبحان الله"),
    TasbihSequence("سه بار سبحان الله"),
    Salawat("صلوات"),
    Rising("بحول الله و قوته اقوم و اقعد", setOf(0)),
    Bow("ذکر رکوع"),
    Prostration("ذکر سجده");

    companion object {
        val samples = listOf(Takbir, Recitation, Rise, Tasbih, TasbihSequence, Salawat)

        fun match(text: String): List<PrayerWord> {
            val normalized = text.lowercase().replace(Regex("[\\u064B-\\u065F\\u0670\\u200Cـ]"), "")
                .replace('أ','ا').replace('إ','ا').replace('آ','ا').replace('ى','ی')
                .replace('ي','ی').replace('ك','ک').replace(Regex("[^\\p{L}]"), "")
            return tokens.findAll(normalized).map { found ->
                when {
                    found.value.startsWith("سمع") -> Rise
                    found.value.startsWith("بحول") -> Rising
                    found.value.startsWith("اللهم") -> Salawat
                    "العظیم" in found.value -> Bow
                    "الاعلی" in found.value -> Prostration
                    found.value.startsWith("سبحان") -> Tasbih
                    found.value.startsWith("بسم") -> Recitation
                    else -> Takbir
                }
            }.toList()
        }

        private val tokens = Regex("سمعاللهلمنحمده|بحولاللهوقوته[ا]?قومو[ا]?قعد|اللهمصلعلیمحمد(?:و(?:ال)?محمد)?|سبحانربیالعظیم|سبحانربیالاعلی|سبحانالله|بسمالله(?:الرحمنالرحیم)?|اللهاکبر")
    }
}

internal enum class VoiceMode(val title: String, val samples: Boolean, val transcript: Boolean) {
    Acoustic("پالس گفتار و حسگرها", false, false),
    Samples("نمونهٔ صدای من و حسگرها", true, false),
    Transcript("گفتار عربی محلی و حسگرها", false, true),
    Combined("نمونه + گفتار محلی + حسگرها", true, true);

    companion object {
        fun read(saved: String?, legacyTranscript: Boolean) =
            entries.firstOrNull { it.name == saved } ?: if (legacyTranscript) Combined else Samples
    }
}
