package ir.rakatcounter.app

/** One prayer the user can pick on the home screen. */
data class Prayer(val name: String, val rakats: Int)

val PRESETS = listOf(
    Prayer("صبح", 2), Prayer("ظهر", 4), Prayer("عصر", 4),
    Prayer("مغرب", 3), Prayer("عشا", 4), Prayer("نافله", 2),
)

/** What the phone should signal after a step. */
enum class Cue { SAJDA, RAKAT, TASHAHHUD, DONE }

/**
 * The whole count is a single number: sajdas done so far. Two sajdas close one rak'at.
 * Everything shown on screen is derived from it, so undo is just "one less".
 */
data class Count(val total: Int, val sajdas: Int = 0) {
    init { require(total in 1..4 && sajdas in 0..total * 2) }

    val done get() = sajdas >= total * 2
    /** Rak'at the worshipper is in now (1-based); stays on the last one when done. */
    val rakat get() = minOf(sajdas / 2 + 1, total)
    /** Sajdas already done inside the current rak'at (0 or 1). */
    val inRakat get() = if (done) 2 else sajdas % 2

    fun next(): Pair<Count, Cue>? {
        if (done) return null
        val c = copy(sajdas = sajdas + 1)
        val cue = when {
            c.done -> Cue.DONE
            c.sajdas % 2 == 1 -> Cue.SAJDA
            c.sajdas == 4 && total > 2 -> Cue.TASHAHHUD
            else -> Cue.RAKAT
        }
        return c to cue
    }

    fun back(): Count = if (sajdas == 0) this else copy(sajdas = sajdas - 1)

    /** A short line under the big number telling what comes now. */
    fun hint(): String = when {
        done -> "تشهد و سلام · نماز تمام شد"
        inRakat == 1 -> "سجدهٔ اول ثبت شد · سجدهٔ دوم"
        sajdas == 4 && total > 2 -> "تشهد، سپس برخیزید"
        rakat == 1 -> "حمد و سوره"
        rakat == 2 -> "حمد و سوره، قنوت"
        else -> "تسبیحات اربعه"
    }
}

/** Persian digits for everything the user reads. */
fun Int.fa(): String = toString().map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
