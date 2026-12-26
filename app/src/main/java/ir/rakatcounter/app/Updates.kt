package ir.rakatcounter.app

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Asks the site whether a newer numbered version exists; installing is left to the browser. */
object Updates {
    const val MANIFEST = "https://rc.motealle.ir/update.json"
    const val APK = "https://rc.motealle.ir/RakatCounter.apk"

    fun check(current: Int, found: (Int) -> Unit) {
        Thread {
            val latest = runCatching {
                val c = URL(MANIFEST).openConnection() as HttpsURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                try { JSONObject(c.inputStream.bufferedReader().readText()).getString("snapshot").toInt() }
                finally { c.disconnect() }
            }.getOrNull()
            if (latest != null && latest > current) Handler(Looper.getMainLooper()).post { found(latest) }
        }.start()
    }
}
