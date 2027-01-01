package app.radinho.ptt.protocol

import java.net.URI

/**
 * Validação e normalização do endereço do servidor de internet.
 * - sem esquema, https:// → wss://
 * - http:///ws:// → ws:// (sem TLS). Em release, ws:// só é aceito para loopback,
 *   redes privadas/link-local ou nomes .local; em debug (allowPublicPlaintext=true)
 *   também é aceito para qualquer host.
 * - sem caminho (ou "/") → "/ws"; caminhos explícitos são preservados.
 *
 * Obs.: o manifesto mantém usesCleartextTraffic=true para o WebSocket local (ws://);
 * a restrição de TLS para hosts públicos é aplicada aqui na validação.
 */
object ServerUrl {
    const val PATH_DEFAULT = "/ws"
    const val PLACEHOLDER = "wss://seu-servidor.com/ws"
    const val ERROR_EMPTY = "Informe o endereço do servidor."
    const val ERROR_INVALID = "Endereço inválido. Exemplo: wss://seu-servidor.com/ws"
    const val ERROR_TLS = "Use wss:// para servidores na internet. ws:// só é aceito em rede local."

    data class Result(val url: String?, val error: String?) {
        val ok: Boolean get() = url != null
    }

    fun check(raw: String?, allowPublicPlaintext: Boolean = false): Result {
        var s = raw?.trim().orEmpty()
        if (s.isEmpty()) return Result(null, ERROR_EMPTY)
        if (s.any { it.isWhitespace() }) return Result(null, ERROR_INVALID)
        if (!s.contains("://")) {
            s = "wss://$s"
        }
        val uri = try {
            URI(s)
        } catch (_: Exception) {
            return Result(null, ERROR_INVALID)
        }
        val scheme = uri.scheme?.lowercase() ?: return Result(null, ERROR_INVALID)
        val mapped = when (scheme) {
            "wss" -> "wss"
            "ws" -> "ws"
            "https" -> "wss"
            "http" -> "ws"
            else -> return Result(null, ERROR_INVALID)
        }
        if (uri.userInfo != null) return Result(null, ERROR_INVALID)
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return Result(null, ERROR_INVALID)
        if (host.any { it.isWhitespace() }) return Result(null, ERROR_INVALID)
        val port = uri.port
        if (port != -1 && port !in 1..65535) return Result(null, ERROR_INVALID)
        if (mapped == "ws" && !allowPublicPlaintext && !isLocalOrPrivateHost(host)) {
            return Result(null, ERROR_TLS)
        }
        var path = uri.rawPath.orEmpty()
        if (path.isBlank() || path == "/") path = PATH_DEFAULT
        if (!path.startsWith("/")) path = "/$path"
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        val portPart = if (port != -1) ":$port" else ""
        return Result("$mapped://$host$portPart$path$query", null)
    }

    fun normalize(raw: String?, allowPublicPlaintext: Boolean = false): String? =
        check(raw, allowPublicPlaintext).url

    fun isValid(raw: String?, allowPublicPlaintext: Boolean = false): Boolean =
        normalize(raw, allowPublicPlaintext) != null

    fun isPlaintext(url: String?): Boolean = url?.startsWith("ws://", ignoreCase = true) == true

    /** Converte a origem do WebSocket (ws/wss) para HTTP(s) e monta um endpoint REST. */
    fun httpEndpoint(wsUrl: String?, pathAndQuery: String): String? {
        val checked = check(wsUrl, allowPublicPlaintext = true).url ?: return null
        val uri = try {
            URI(checked)
        } catch (_: Exception) {
            return null
        }
        val scheme = when (uri.scheme?.lowercase()) {
            "wss" -> "https"
            "ws" -> "http"
            else -> return null
        }
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val port = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$port/${pathAndQuery.trimStart('/')}"
    }

    fun channelsEndpoint(wsUrl: String?, name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
        return httpEndpoint(wsUrl, "/channels?name=$encoded")
    }

    /** Hosts aceitos com ws:// em release: loopback, faixas privadas/link-local, .local. */
    fun isLocalOrPrivateHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        // Faixas IPv6 só valem para literal IPv6 (contém ':'), nunca por prefixo de domínio.
        if (h.contains(':')) {
            if (h == "::1" || h == "0:0:0:0:0:0:0:1") return true
            // IPv6 link-local (fe80::/10) e unique local (fc00::/7)
            if (h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb")) return true
            if (h.startsWith("fc") || h.startsWith("fd")) return true
            return false
        }
        val parts = h.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 && it == n.toString() } ?: return false }
        val a = octets[0]
        val b = octets[1]
        return when {
            a == 127 -> true // 127.0.0.0/8
            a == 10 -> true // 10.0.0.0/8
            a == 172 && b in 16..31 -> true // 172.16.0.0/12
            a == 192 && b == 168 -> true // 192.168.0.0/16
            a == 169 && b == 254 -> true // 169.254.0.0/16 (link-local)
            else -> false
        }
    }
}
