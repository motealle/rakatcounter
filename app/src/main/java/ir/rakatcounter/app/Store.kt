package ir.rakatcounter.app

import android.content.Context

/** Settings and the short list of past prayers, kept on the phone only. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("rc32", Context.MODE_PRIVATE)

    var vibrate: Boolean
        get() = prefs.getBoolean("vibrate", true)
        set(v) = prefs.edit().putBoolean("vibrate", v).apply()
    var sound: Boolean
        get() = prefs.getBoolean("sound", false)
        set(v) = prefs.edit().putBoolean("sound", v).apply()
    var auto: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) = prefs.edit().putBoolean("auto", v).apply()
    var dim: Boolean
        get() = prefs.getBoolean("dim", true)
        set(v) = prefs.edit().putBoolean("dim", v).apply()

    data class Entry(val at: Long, val name: String, val done: Int, val total: Int)

    fun history(): List<Entry> = prefs.getString("history", "").orEmpty().lines().mapNotNull { line ->
        val p = line.split('|')
        if (p.size != 4) null
        else runCatching { Entry(p[0].toLong(), p[1], p[2].toInt(), p[3].toInt()) }.getOrNull()
    }

    fun record(e: Entry) {
        val all = (listOf(e) + history()).take(12)
        prefs.edit().putString("history", all.joinToString("\n") { "${it.at}|${it.name}|${it.done}|${it.total}" }).apply()
    }
}
