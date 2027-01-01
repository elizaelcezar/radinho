package app.radinho.ptt.data

import app.radinho.ptt.protocol.Validation
import app.radinho.ptt.ui.Mode

/**
 * Sala salva no aparelho: o código de 6 dígitos e o modo em que foi criada.
 * O modo é preservado para que, ao selecionar/entrar na sala, o app mude para
 * o transporte correto (Automático local/BT/Internet ou Internet dedicado).
 */
data class SavedRoom(val code: String, val mode: Mode) {
    val chipLabel: String get() = "$code · ${mode.title}"
}

/** Serialização e regras puras da lista de salas (sem dependência de Android). */
object RoomBook {
    const val MAX = 16
    private const val SEP = ','
    private const val MODE_SEP = ':'

    fun parse(raw: String?): List<SavedRoom> {
        if (raw.isNullOrBlank()) return emptyList()
        val parsed = raw.split(SEP).mapNotNull { token ->
            val trimmed = token.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val parts = trimmed.split(MODE_SEP, limit = 2)
            val code = parts[0].trim()
            if (!Validation.isValidRoom(code)) return@mapNotNull null
            val mode = parts.getOrNull(1)?.let { name ->
                Mode.values().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            } ?: Mode.AUTO
            SavedRoom(code, mode)
        }
        return parsed.distinctBy { it.code }.takeLast(MAX)
    }

    fun encode(rooms: List<SavedRoom>): String =
        rooms.asSequence()
            .filter { Validation.isValidRoom(it.code) }
            .distinctBy { it.code }
            .toList()
            .takeLast(MAX)
            .joinToString(SEP.toString()) { "${it.code}$MODE_SEP${it.mode.name}" }

    /**
     * Adiciona uma sala se o código ainda não existir. Duplicatas nunca são criadas:
     * se o código já estiver salvo, a sala e seu modo de criação originais são mantidos.
     */
    fun add(rooms: List<SavedRoom>, room: SavedRoom): List<SavedRoom> {
        if (!Validation.isValidRoom(room.code)) return rooms
        if (rooms.any { it.code == room.code }) return rooms
        return (rooms + room).distinctBy { it.code }.takeLast(MAX)
    }

    /** Junta duas listas preservando o modo original das salas já salvas. */
    fun merge(rooms: List<SavedRoom>, extra: List<SavedRoom>): List<SavedRoom> =
        extra.fold(rooms) { acc, room -> add(acc, room) }

    fun remove(rooms: List<SavedRoom>, code: String?): List<SavedRoom> =
        if (code == null) rooms else rooms.filterNot { it.code == code }

    fun find(rooms: List<SavedRoom>, code: String?): SavedRoom? =
        code?.let { c -> rooms.firstOrNull { it.code == c } }

    fun modeOf(rooms: List<SavedRoom>, code: String?): Mode? = find(rooms, code)?.mode
}
