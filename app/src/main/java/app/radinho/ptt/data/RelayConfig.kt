package app.radinho.ptt.data

import app.radinho.ptt.BuildConfig
import app.radinho.ptt.protocol.ServerUrl

/**
 * Servidor de internet padrão embutido no build via RADINHO_DEFAULT_RELAY_URL
 * (local.properties ou variável de ambiente). Vazio = usuário configura manualmente.
 */
object RelayConfig {
    fun defaultServerUrl(): String? {
        val raw = BuildConfig.DEFAULT_RELAY_URL.trim()
        if (raw.isEmpty()) return null
        return ServerUrl.normalize(raw, BuildConfig.DEBUG)
    }

    /** Servidor efetivo: o salvo pelo usuário tem prioridade sobre o padrão do build. */
    fun effectiveServer(prefs: Prefs): String =
        prefs.serverUrl ?: defaultServerUrl().orEmpty()

    fun effectiveServer(saved: String?, prefs: Prefs): String =
        saved?.takeIf { it.isNotBlank() } ?: effectiveServer(prefs)
}
