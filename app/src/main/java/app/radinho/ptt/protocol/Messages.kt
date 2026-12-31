package app.radinho.ptt.protocol

/** Participante da sala. */
data class PeerInfo(val id: Int, val name: String, val online: Boolean = true)

/** Mensagens cliente → hub/servidor. */
sealed interface ClientMessage {
    data class Hello(val v: Int, val id: Int?, val name: String, val room: String?, val ownerKey: String? = null) : ClientMessage
    /** Define o destinatário do áudio direto (0 limpa e volta a falar para o canal). */
    data class DirectTarget(val v: Int, val to: Int) : ClientMessage
    /** Atualiza o nome exibido sem sair da sala. */
    data class Rename(val v: Int, val name: String) : ClientMessage
    /** Comandos do proprietário da sala. */
    data class Kick(val v: Int, val target: Int) : ClientMessage
    data class Block(val v: Int, val target: Int) : ClientMessage
    data class DeleteRoom(val v: Int) : ClientMessage
    data object Ping : ClientMessage
    data object Unknown : ClientMessage
}

/** Mensagens hub/servidor → cliente. */
sealed interface ServerMessage {
    data class Welcome(val v: Int, val id: Int, val room: String?) : ServerMessage
    data class Presence(val v: Int, val peers: List<PeerInfo>, val ownerId: Int? = null, val removed: List<Int> = emptyList()) : ServerMessage
    data class Busy(val v: Int) : ServerMessage
    data class Pong(val v: Int) : ServerMessage
    data class ErrorMsg(val v: Int, val code: String, val message: String) : ServerMessage
    data object Unknown : ServerMessage
}

object Messages {
    const val VERSION = 1
    const val HELLO_TIMEOUT_MS = 5_000L
    const val FLOOR_TIMEOUT_MS = 350L
    const val BUSY_THROTTLE_MS = 250L
    private val OWNER_KEY_RE = Regex("^[A-Za-z0-9_-]{8,64}$")

    fun hello(id: Int, name: String, room: String? = null, ownerKey: String? = null, v: Int = VERSION): String {
        val map = linkedMapOf<String, Any?>(
            "t" to "hello",
            "v" to v,
            "id" to id,
            "name" to name,
        )
        if (room != null) map["room"] = room
        if (ownerKey != null) map["ownerKey"] = ownerKey
        return Json.stringify(map)
    }

    fun ping(): String = "{\"t\":\"ping\"}"

    fun leave(): String = "{\"t\":\"leave\",\"v\":$VERSION}"

    /** Comando de áudio direto: [to] é o id do participante ou null/0 para falar com todos. */
    fun directTarget(to: Int?, v: Int = VERSION): String =
        "{\"t\":\"dm\",\"v\":$v,\"to\":${to ?: 0}}"

    fun rename(name: String, v: Int = VERSION): String = Json.stringify(
        linkedMapOf("t" to "name", "v" to v, "name" to name)
    )

    fun kick(target: Int, v: Int = VERSION): String =
        "{\"t\":\"kick\",\"v\":$v,\"target\":$target}"

    fun block(target: Int, v: Int = VERSION): String =
        "{\"t\":\"block\",\"v\":$v,\"target\":$target}"

    fun deleteRoom(v: Int = VERSION): String = "{\"t\":\"delete\",\"v\":$v}"

    fun welcome(id: Int, room: String? = null, v: Int = VERSION): String {
        val map = linkedMapOf<String, Any?>("t" to "welcome", "v" to v, "id" to id)
        if (room != null) map["room"] = room
        return Json.stringify(map)
    }

    fun presence(peers: List<PeerInfo>, ownerId: Int? = null, v: Int = VERSION): String {
        val map = linkedMapOf<String, Any?>(
            "t" to "presence",
            "v" to v,
            "peers" to peers.map { peer ->
                linkedMapOf<String, Any?>("id" to peer.id, "name" to peer.name).also { m ->
                    if (!peer.online) m["online"] = false
                }
            },
        )
        if (ownerId != null) map["owner"] = ownerId
        return Json.stringify(map)
    }

    fun busy(v: Int = VERSION): String = "{\"t\":\"busy\",\"v\":$v}"

    fun pong(v: Int = VERSION): String = "{\"t\":\"pong\",\"v\":$v}"

    fun error(code: String, message: String, v: Int = VERSION): String = Json.stringify(
        linkedMapOf("t" to "error", "v" to v, "code" to code, "message" to message)
    )

    fun parseClientMessage(text: String): ClientMessage? {
        val root = parseObjectOrNull(text) ?: return null
        return when (root["t"]) {
            "hello" -> {
                // hello exige v inteiro e igual a 1; ausente ou divergente é inválido.
                val v = Validation.parseIntExact(root["v"]) ?: return null
                if (v != VERSION) return null
                val id = Validation.parseIntId(root["id"])
                val name = Validation.sanitizeName(root["name"] as? String, Validation.MAX_NAME_LENGTH)
                val room = (root["room"] as? String)?.takeIf { Validation.isValidRoom(it) }
                val ownerKey = (root["ownerKey"] as? String)?.takeIf { OWNER_KEY_RE.matches(it) }
                ClientMessage.Hello(v, id, name, room, ownerKey)
            }
            "dm" -> {
                val v = Validation.parseIntExact(root["v"]) ?: return null
                if (v != VERSION) return null
                val to = Validation.parseIntExact(root["to"]) ?: return null
                if (to !in 0..Validation.MAX_ID) return null
                ClientMessage.DirectTarget(v, to)
            }
            "kick", "block" -> {
                val v = Validation.parseIntExact(root["v"]) ?: return null
                if (v != VERSION) return null
                val target = Validation.parseIntExact(root["target"]) ?: return null
                if (target !in 1..Validation.MAX_ID) return null
                if (root["t"] == "kick") ClientMessage.Kick(v, target) else ClientMessage.Block(v, target)
            }
            "delete" -> {
                val v = Validation.parseIntExact(root["v"]) ?: return null
                if (v != VERSION) return null
                ClientMessage.DeleteRoom(v)
            }
            "name" -> {
                val v = Validation.parseIntExact(root["v"]) ?: return null
                if (v != VERSION) return null
                val raw = root["name"] as? String ?: return null
                val name = Validation.sanitizeName(raw, Validation.MAX_NAME_LENGTH, "")
                if (name.isBlank()) return null
                ClientMessage.Rename(v, name)
            }
            "ping" -> ClientMessage.Ping
            else -> ClientMessage.Unknown
        }
    }

    fun parseServerMessage(text: String): ServerMessage? {
        val root = parseObjectOrNull(text) ?: return null
        val v = (root["v"] as? Number)?.toInt() ?: VERSION
        return when (root["t"]) {
            "welcome" -> {
                val id = Validation.parseIntId(root["id"]) ?: return null
                val room = (root["room"] as? String)?.takeIf { Validation.isValidRoom(it) }
                ServerMessage.Welcome(v, id, room)
            }
            "presence" -> {
                val rawPeers = root["peers"] as? List<*> ?: return null
                val peers = ArrayList<PeerInfo>(rawPeers.size)
                val seen = HashSet<Int>()
                for (item in rawPeers) {
                    val map = item as? Map<*, *> ?: continue
                    val id = Validation.parseIntId(map["id"]) ?: continue
                    if (!seen.add(id)) continue
                    val name = Validation.sanitizeName(map["name"] as? String, Validation.MAX_NAME_LENGTH)
                    val online = map["online"] as? Boolean ?: true
                    peers.add(PeerInfo(id, name, online))
                }
                val ownerId = Validation.parseIntId(root["owner"])
                val removedRaw = root["removed"] as? List<*> ?: emptyList<Any?>()
                val removed = removedRaw.mapNotNull { (it as? Number)?.toInt() }
                ServerMessage.Presence(v, peers, ownerId, removed)
            }
            "busy" -> ServerMessage.Busy(v)
            "pong" -> ServerMessage.Pong(v)
            "error" -> {
                val code = (root["code"] as? String)?.takeIf { it.isNotBlank() } ?: "error"
                val message = (root["message"] as? String)?.take(200) ?: ""
                ServerMessage.ErrorMsg(v, code, message)
            }
            else -> ServerMessage.Unknown
        }
    }

    /** Mensagem amigável para um código de erro do servidor. */
    fun errorMessageFor(code: String, serverMessage: String = ""): String = when (code) {
        "bad_room" -> "Código de canal inválido."
        "room_full" -> "Canal cheio (máximo ${Validation.MAX_PARTICIPANTS} pessoas)."
        "bad_hello" -> "Não foi possível entrar no canal."
        "kicked" -> "Você foi removido do canal pelo proprietário."
        "blocked" -> "Você foi bloqueado neste canal pelo proprietário."
        "room_deleted" -> "O canal foi encerrado pelo proprietário."
        "not_owner" -> "Apenas o proprietário do canal pode fazer isso."
        else -> serverMessage.takeIf { it.isNotBlank() } ?: "Não foi possível entrar no canal."
    }

    private fun parseObjectOrNull(text: String): Map<*, *>? {
        if (text.length > 4096) return null
        return try {
            Json.parse(text) as? Map<*, *>
        } catch (_: Exception) {
            null
        }
    }
}
