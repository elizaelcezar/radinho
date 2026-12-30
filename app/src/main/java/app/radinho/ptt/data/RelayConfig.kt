package app.radinho.ptt.data

import app.radinho.ptt.BuildConfig
import app.radinho.ptt.protocol.ServerUrl

/**
 * Servidor de internet único do Radinho, embutido no build via
 * RADINHO_DEFAULT_RELAY_URL. O usuário não vê nem altera o endereço.
 */
object RelayConfig {
    fun defaultServerUrl(): String? {
        val raw = BuildConfig.DEFAULT_RELAY_URL.trim()
        if (raw.isEmpty()) return null
        return ServerUrl.normalize(raw, BuildConfig.DEBUG)
    }

    /** Servidor efetivo: sempre o padrão embutido no APK (ignora valor salvo antigo). */
    fun effectiveServer(prefs: Prefs): String = defaultServerUrl().orEmpty()

    fun effectiveServer(saved: String?, prefs: Prefs): String = effectiveServer(prefs)
}
