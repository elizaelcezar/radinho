package app.radinho.ptt.protocol

/** Descoberta de hosts Radinho na LAN (UDP 8988) e parsing de endereço manual. */
object Discovery {
    const val UDP_PORT = 8988
    const val DEFAULT_TCP_PORT = 8989
    const val PORT_ATTEMPTS = 10
    const val DISCOVER_MESSAGE = "RADINHO_DISCOVER_V1"
    const val DISCOVER_TIMEOUT_MS = 3000L

    data class HostInfo(
        val name: String,
        val host: String,
        val port: Int,
        val auto: Boolean = false,
        val node: String? = null,
        /** Código de sala anunciado pelo host no Automático (null = sala aberta sem código). */
        val room: String? = null,
    ) {
        val key: String get() = "$host:$port"
    }

    data class Address(val host: String, val port: Int)

    private val NODE_REGEX = Regex("^[0-9a-fA-F]{8}$")

    fun buildAnnounce(
        port: Int,
        name: String,
        auto: Boolean = false,
        node: String? = null,
        room: String? = null,
    ): String {
        val map = linkedMapOf<String, Any?>(
            "app" to "radinho",
            "v" to 1,
            "port" to port,
            "name" to Validation.sanitizeName(name, 24, "Radinho"),
        )
        if (auto) {
            map["auto"] = 1
            node?.takeIf { NODE_REGEX.matches(it) }?.let { map["node"] = it.lowercase() }
            room?.takeIf { Validation.isValidRoom(it) }?.let { map["room"] = it }
        }
        return Json.stringify(map)
    }

    fun parseAnnounce(text: String, fromHost: String): HostInfo? {
        val root = try {
            Json.parse(text) as? Map<*, *>
        } catch (_: Exception) {
            null
        } ?: return null
        if (root["app"] != "radinho") return null
        // v e port precisam ser inteiros exatos (rejeita 1.9, 8989.9 etc.).
        val v = Validation.parseIntExact(root["v"]) ?: return null
        if (v != 1) return null
        val port = Validation.parseIntExact(root["port"]) ?: return null
        if (port !in 1..65535) return null
        val name = Validation.sanitizeName(root["name"] as? String, 24, "Radinho")
        // Campos opcionais do modo Automático (implementações antigas os ignoram).
        val autoFlag = Validation.parseIntExact(root["auto"])
        val auto = autoFlag == 1
        val node = if (auto) {
            (root["node"] as? String)?.takeIf { NODE_REGEX.matches(it) }?.lowercase()
        } else {
            null
        }
        // Sala opcional no Automático: só aceita código válido de 6 dígitos.
        val room = if (auto) {
            (root["room"] as? String)?.takeIf { Validation.isValidRoom(it) }
        } else {
            null
        }
        return HostInfo(name, fromHost, port, auto, node, room)
    }

    /**
     * Aceita "IP", "IP:porta" ou hostname simples (sem esquema). Porta padrão 8989.
     * Retorna null se o endereço ou a porta forem inválidos.
     */
    fun parseHostPort(raw: String?): Address? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.any { it.isWhitespace() } || s.contains("://")) return null
        val colon = s.lastIndexOf(':')
        val host: String
        val port: Int
        if (colon >= 0) {
            host = s.substring(0, colon)
            val portText = s.substring(colon + 1)
            if (portText.isEmpty() || !portText.all { it.isDigit() }) return null
            port = portText.toIntOrNull() ?: return null
            if (port !in 1..65535) return null
        } else {
            host = s
            port = DEFAULT_TCP_PORT
        }
        if (host.isEmpty() || host.length > 253) return null
        val isIpv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)
        if (isIpv4) {
            val parts = host.split('.').map { it.toIntOrNull() ?: return null }
            if (parts.any { it !in 0..255 }) return null
        } else {
            if (!Regex("^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$").matches(host)) return null
            if (host.contains("..")) return null
        }
        return Address(host, port)
    }
}
