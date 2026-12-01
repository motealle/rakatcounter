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
        check(used < bytes.size)
        val data = JSONObject(String(bytes, 0, used, Charsets.UTF_8))
        val snapshot = data.getString("snapshot")
        val version = data.getString("versionName")
        val code = data.getInt("versionCode")
        val sha = data.getString("sha256")
        check(snapshot.matches(Regex("[0-9]{2}")) && snapshot.toInt() + 1 == code)
        check(version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")) && sha.matches(Regex("[a-f0-9]{64}")))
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
                        check(size <= 40L * 1024 * 1024)
                        out.write(bytes, 0, count)
                    }
                }
            }
            validate(partial, update)
            check(partial.renameTo(file))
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
        check(digest.digest().joinToString("") { "%02x".format(it) } == update.sha256)
        val archive = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, signingFlag))
        val current = installed()
        val signer = signatures(current)
        check(archive.packageName == context.packageName && archive.versionName == update.name &&
            code(archive) == update.code.toLong() && code(archive) > code(current) &&
            signer.isNotEmpty() && signer == signatures(archive))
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
            check(connection.responseCode == 200)
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }
}
