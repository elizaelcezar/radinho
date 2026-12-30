package app.radinho.ptt.data

import app.radinho.ptt.protocol.Json
import app.radinho.ptt.protocol.Validation
import app.radinho.ptt.ui.Mode

/** Pessoa vista em um canal; guardada apenas no aparelho (sem servidor/upload). */
data class Contact(
    val name: String,
    val channel: String? = null,
    val mode: Mode = Mode.INTERNET,
    val seenAt: Long = 0L,
)

/** Serialização e regras puras da lista de contatos (JVM testável). */
object ContactBook {
    const val MAX = 50

    fun parse(raw: String?): List<Contact> {
        if (raw.isNullOrBlank()) return emptyList()
        val list = try {
            Json.parse(raw) as? List<*> ?: return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        return list.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val name = Validation.sanitizeName(map["n"] as? String, Validation.MAX_NAME_LENGTH, "")
            if (name.isBlank()) return@mapNotNull null
            val channel = (map["c"] as? String)?.takeIf { Validation.isValidRoom(it) }
            val modeName = map["m"] as? String
            val mode = Mode.values().firstOrNull { it.name.equals(modeName, ignoreCase = true) } ?: Mode.INTERNET
            val seenAt = (map["t"] as? Number)?.toLong() ?: 0L
            Contact(name, channel, mode, seenAt)
        }.distinctBy { it.name }.take(MAX)
    }

    fun encode(contacts: List<Contact>): String = Json.stringify(
        contacts.take(MAX).map { c ->
            linkedMapOf<String, Any?>(
                "n" to c.name,
                "c" to c.channel,
                "m" to c.mode.name,
                "t" to c.seenAt,
            )
        }
    )

    /** Adiciona/atualiza mantendo o mais recente primeiro; nunca duplica pelo nome. */
    fun upsert(
        contacts: List<Contact>,
        name: String,
        channel: String?,
        mode: Mode,
        seenAt: Long,
    ): List<Contact> {
        val clean = Validation.sanitizeName(name, Validation.MAX_NAME_LENGTH, "")
        if (clean.isBlank()) return contacts
        val existing = contacts.firstOrNull { it.name == clean }
        if (existing != null && existing.channel == channel && existing.mode == mode) {
            // Mesmo canal/modo: não reescreve só por atualização de presença.
            return contacts
        }
        val updated = Contact(clean, channel?.takeIf { Validation.isValidRoom(it) }, mode, seenAt)
        return (listOf(updated) + contacts.filterNot { it.name == clean }).take(MAX)
    }
}
