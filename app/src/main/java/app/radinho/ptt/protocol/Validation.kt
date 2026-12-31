package app.radinho.ptt.protocol

import kotlin.random.Random

/** Regras de validação do protocolo v1 (nome, sala, id). */
object Validation {
    const val MAX_NAME_LENGTH = 24
    const val NAME_FALLBACK = "Convidado"
    const val MAX_PARTICIPANTS = 16
    const val MAX_ID = 65535
    private val ROOM_REGEX = Regex("^[0-9]{6}$")

    /**
     * Nome aparado, sem caracteres de controle, com 1..[maxLength] caracteres.
     * Usa [fallback] quando o resultado fica vazio.
     */
    fun sanitizeName(raw: String?, maxLength: Int = MAX_NAME_LENGTH, fallback: String = NAME_FALLBACK): String {
        if (raw == null) return fallback
        val filtered = buildString {
            for (ch in raw) {
                val type = Character.getType(ch)
                // Remove controles ISO e caracteres Unicode de formatação (bidi, zero-width, etc.).
                if (!ch.isISOControl() && type != Character.FORMAT.toInt()) append(ch)
            }
        }.trim()
        if (filtered.isEmpty()) return fallback
        val limited = if (filtered.length <= maxLength) filtered else truncateCodePoints(filtered, maxLength)
        return limited.ifEmpty { fallback }
    }

    private fun truncateCodePoints(s: String, maxCodePoints: Int): String {
        val end = s.offsetByCodePoints(0, s.codePointCount(0, s.length).coerceAtMost(maxCodePoints))
        return s.substring(0, end).trimEnd()
    }

    fun isValidRoom(room: String?): Boolean = room != null && ROOM_REGEX.matches(room)

    fun generateRoom(random: Random = Random.Default): String =
        (0 until 6).joinToString("") { random.nextInt(10).toString() }

    /** Sorteia um código de 6 dígitos que ainda não esteja em [existing] (salas salvas/atual). */
    fun generateUniqueRoom(existing: Collection<String>, random: Random = Random.Default): String {
        val used = existing.toSet()
        repeat(128) {
            val candidate = generateRoom(random)
            if (candidate !in used) return candidate
        }
        // Fallback determinístico para Random degenerado: varre 000000..999999.
        for (i in 0 until 1_000_000) {
            val candidate = i.toString().padStart(6, '0')
            if (candidate !in used) return candidate
        }
        return generateRoom(random)
    }

    fun isValidId(id: Int?): Boolean = id != null && id in 1..MAX_ID

    fun newClientId(random: Random = Random.Default): Int = random.nextInt(1, MAX_ID + 1)

    /** Mantém o id pedido se estiver livre e válido; caso contrário sorteia um id livre. */
    fun allocateId(requested: Int?, used: Set<Int>, random: Random = Random.Default): Int {
        if (isValidId(requested) && requested !in used) return requested!!
        var candidate = newClientId(random)
        var attempts = 0
        while (candidate in used && attempts < 128) {
            candidate = newClientId(random)
            attempts++
        }
        if (candidate !in used) return candidate
        for (id in 1..MAX_ID) if (id !in used) return id
        return 1
    }

    /** Inteiro exato vindo do JSON (rejeita 1.9, 1e20, strings etc.). */
    fun parseIntExact(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
        is Number -> {
            val d = value.toDouble()
            if (!d.isFinite() || d != kotlin.math.floor(d) || d < Int.MIN_VALUE || d > Int.MAX_VALUE) null else d.toInt()
        }
        else -> null
    }

    /** id de participante 1..65535; retorna null para valores fora da faixa. */
    fun parseIntId(value: Any?): Int? = parseIntExact(value)?.takeIf { it in 1..MAX_ID }
}
