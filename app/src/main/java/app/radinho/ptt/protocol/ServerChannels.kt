package app.radinho.ptt.protocol

/** Resposta de GET /channels?name=... (canais em que o nome participa no servidor). */
object ServerChannelsParser {
    fun parse(jsonText: String): List<String> {
        val root = try {
            Json.parse(jsonText) as? Map<*, *> ?: return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        val rooms = root["rooms"] as? List<*> ?: return emptyList()
        return rooms.mapNotNull { raw ->
            val room = raw as? Map<*, *> ?: return@mapNotNull null
            (room["code"] as? String)?.takeIf { Validation.isValidRoom(it) }
        }.distinct()
    }
}
