package app.radinho.ptt.protocol

/** Release mais recente do GitHub com o APK para atualização in-app. */
data class UpdateRelease(
    val version: String,
    val apkUrl: String,
    val notes: String? = null,
)

/** Parser e comparação de versões (puro, testável em JVM). */
object UpdateReleaseParser {
    private val VERSION_RE = Regex("^[0-9]+(\\.[0-9]+)*$")

    fun parse(jsonText: String): UpdateRelease? {
        val root = try {
            Json.parse(jsonText) as? Map<*, *> ?: return null
        } catch (_: Exception) {
            return null
        }
        val tag = (root["tag_name"] as? String)?.trim()?.removePrefix("v")?.removePrefix("V")
            ?: return null
        if (!VERSION_RE.matches(tag)) return null
        val assets = root["assets"] as? List<*> ?: emptyList<Any?>()
        var apkUrl: String? = null
        for (raw in assets) {
            val asset = raw as? Map<*, *> ?: continue
            val name = asset["name"] as? String ?: continue
            val url = asset["browser_download_url"] as? String ?: continue
            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                apkUrl = url
                break
            }
        }
        val url = apkUrl ?: return null
        val notes = (root["body"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        return UpdateRelease(tag, url, notes)
    }

    /** Fallback sem a API do GitHub: monta a release a partir da tag do redirecionamento /releases/latest. */
    fun releaseFromTag(rawTag: String?): UpdateRelease? {
        val tag = rawTag?.trim()?.removePrefix("v")?.removePrefix("V")?.substringBefore('?')?.substringBefore('/')
            ?: return null
        if (!VERSION_RE.matches(tag)) return null
        val url = "https://github.com/elizaelcezar/radinho/releases/download/v$tag/Radinho-$tag.apk"
        return UpdateRelease(tag, url, null)
    }

    fun tagFromReleaseLocation(location: String?): String? {
        val loc = location?.trim() ?: return null
        val marker = "/releases/tag/"
        val idx = loc.indexOf(marker)
        if (idx < 0) return null
        return loc.substring(idx + marker.length).substringBefore('?').substringBefore('#')
    }

    private fun parts(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
            .split('.')
            .mapNotNull { seg -> seg.takeWhile { it.isDigit() }.takeIf { it.isNotEmpty() }?.toIntOrNull() }

    /** true quando [latest] é estritamente mais nova que [current]. */
    fun isNewer(latest: String, current: String): Boolean {
        val a = parts(latest)
        val b = parts(current)
        if (a.isEmpty()) return false
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
