package ir.rakatcounter.app

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal class UpdateException(val reason: String) : Exception(reason)

internal data class AvailableUpdate(val snapshot: String, val name: String, val code: Int, val sha256: String)

internal class AppUpdate(private val context: Context) {
    private val host = "https://rc.motealle.ir"
    private val folder get() = File(context.cacheDir, "updates").apply { mkdirs() }
    private val pm get() = context.packageManager

    fun latest(): AvailableUpdate? = request("$host/update.json") { input ->
        val bytes = ByteArray(4096)
        var used = 0
        while (used < bytes.size) {
            val count = input.read(bytes, used, bytes.size - used)
            if (count < 0) break
            used += count
        }
        if (used >= bytes.size) throw UpdateException("پاسخ سرور بزرگ‌تر از حد انتظار است.")
        val data = JSONObject(String(bytes, 0, used, Charsets.UTF_8))
        val snapshot = data.getString("snapshot")
        val version = data.getString("versionName")
        val code = data.getInt("versionCode")
        val sha = data.getString("sha256")
        if (!(snapshot.matches(Regex("[0-9]{2}")) && snapshot.toInt() + 1 == code) ||
            !(version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")) && sha.matches(Regex("[a-f0-9]{64}"))))
            throw UpdateException("اطلاعات نسخه در سرور معتبر نیست.")
        AvailableUpdate(snapshot, version, code, sha).takeIf { code > code(installed()) }
    }

    fun download(update: AvailableUpdate): File {
        val file = File(folder, "RakatCounter-${update.snapshot}.apk")
        folder.listFiles()?.filter { it != file }?.forEach { it.delete() }
        if (file.exists() && runCatching { validate(file, update) }.isSuccess) return file
        val partial = File(folder, "rakatcounter-partial.apk")
        try {
            request("$host/t/${update.snapshot}/${file.name}") { input ->
                partial.outputStream().use { out ->
                    val bytes = ByteArray(16384)
                    var size = 0L
                    while (true) {
                        val count = input.read(bytes)
                        if (count < 0) break
                        size += count
                        if (size > 40L * 1024 * 1024) throw UpdateException("فایل نسخه بزرگ‌تر از حد مجاز است.")
                        out.write(bytes, 0, count)
                    }
                }
            }
            validate(partial, update)
            if (!partial.renameTo(file)) throw UpdateException("ذخیرهٔ فایل دریافتی ممکن نشد.")
            return file
        } finally {
            partial.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun installed(): PackageInfo = pm.getPackageInfo(context.packageName, signingFlag)

    @Suppress("DEPRECATION")
    private fun validate(file: File, update: AvailableUpdate) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val bytes = ByteArray(16384)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != update.sha256)
            throw UpdateException("اثر انگشت فایل با سرور نمی‌خواند؛ دوباره دریافت کنید.")
        val archive = pm.getPackageArchiveInfo(file.absolutePath, signingFlag)
            ?: throw UpdateException("فایل دریافتی بستهٔ اندروید سالم نیست.")
        val current = installed()
        val signer = signatures(current)
        if (archive.packageName != context.packageName || archive.versionName != update.name ||
            code(archive) != update.code.toLong())
            throw UpdateException("نام بسته یا شمارهٔ نسخهٔ فایل با اعلام سرور نمی‌خواند.")
        if (code(archive) <= code(current)) throw UpdateException("این نسخه از نسخهٔ نصب‌شده جدیدتر نیست.")
        if (signer.isEmpty() || signer != signatures(archive))
            throw UpdateException("امضای فایل با امضای برنامهٔ نصب‌شده یکی نیست؛ نصب انجام نمی‌شود.")
    }

    @Suppress("DEPRECATION")
    private fun code(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signatures(info: PackageInfo) =
        (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)
            ?.toSet().orEmpty()

    @Suppress("DEPRECATION")
    private val signingFlag get() =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    private fun <T> request(url: String, read: (InputStream) -> T): T {
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 20_000
        connection.useCaches = false
        connection.instanceFollowRedirects = false
        try {
            val status = connection.responseCode
            if (status != 200) throw UpdateException("سرور پاسخ $status داد.")
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }
}
