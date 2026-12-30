package app.radinho.ptt.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.radinho.ptt.BuildConfig
import app.radinho.ptt.protocol.UpdateRelease
import app.radinho.ptt.protocol.UpdateReleaseParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Verifica a última release no GitHub, baixa o APK e abre o instalador do Android. */
object UpdateManager {
    const val LATEST_RELEASE_API =
        "https://api.github.com/repos/elizaelcezar/radinho/releases/latest"

    fun fetchLatest(): UpdateRelease? {
        val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Radinho/${BuildConfig.VERSION_NAME}")
            instanceFollowRedirects = true
        }
        val fromApi = try {
            if (conn.responseCode !in 200..299) null
            else {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                UpdateReleaseParser.parse(body)
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
        if (fromApi != null) return fromApi
        // Fallback sem API (evita limite de 60 req/h por IP): /releases/latest redireciona para a tag.
        return fetchFromLatestRedirect()
    }

    private fun fetchFromLatestRedirect(): UpdateRelease? {
        val conn = try {
            (URL("https://github.com/elizaelcezar/radinho/releases/latest").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Radinho/${BuildConfig.VERSION_NAME}")
            }
        } catch (_: Exception) {
            return null
        }
        return try {
            val code = conn.responseCode
            if (code !in 300..399) return null
            val location = conn.getHeaderField("Location")
            UpdateReleaseParser.releaseFromTag(UpdateReleaseParser.tagFromReleaseLocation(location))
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** Baixa o APK para filesDir/updates e devolve o arquivo pronto para instalar. */
    fun download(
        context: Context,
        release: UpdateRelease,
        onProgress: (Int) -> Unit,
    ): File {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val safeVersion = release.version.filter { it.isDigit() || it == '.' }
        val target = File(dir, "Radinho-$safeVersion.apk")
        val temp = File(dir, "Radinho-$safeVersion.apk.part")
        // O parâmetro download evita cache 404 de borda do GitHub logo após publicar a release.
        val downloadUrl = release.apkUrl + (if (release.apkUrl.contains('?')) "&" else "?") + "download=1"
        val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Radinho/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            var read = 0L
            var lastPercent = -1
            conn.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = ((read * 100) / total).coerceIn(0, 100).toInt()
                            if (pct != lastPercent) {
                                lastPercent = pct
                                onProgress(pct)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (read < 1024) throw IllegalStateException("APK inválido")
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            onProgress(100)
            return target
        } catch (e: Exception) {
            runCatching { temp.delete() }
            throw e
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
