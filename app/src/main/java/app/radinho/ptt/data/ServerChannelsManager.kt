package app.radinho.ptt.data

import app.radinho.ptt.protocol.ServerChannelsParser
import app.radinho.ptt.protocol.ServerUrl
import java.net.HttpURLConnection
import java.net.URL

/** Busca no relay os canais em que o nome do usuário participa (roster persistido). */
object ServerChannelsManager {
    fun fetch(serverUrl: String, name: String): List<String> {
        val endpoint = ServerUrl.channelsEndpoint(serverUrl, name) ?: return emptyList()
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 7000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Radinho/${app.radinho.ptt.BuildConfig.VERSION_NAME}")
            instanceFollowRedirects = true
        }
        return try {
            if (conn.responseCode !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            ServerChannelsParser.parse(text)
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
