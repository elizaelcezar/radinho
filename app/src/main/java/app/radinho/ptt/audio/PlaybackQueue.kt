package app.radinho.ptt.audio

/**
 * Fila curta de reprodução (lógica pura, testável em JVM).
 * Mantém no máximo [maxFrames] quadros (padrão 20 = 400 ms); ao lotar, descarta o mais antigo
 * para voltar ao tempo real em vez de acumular atraso.
 */
class PlaybackQueue(val maxFrames: Int = DEFAULT_MAX_FRAMES) {
    private val frames = ArrayDeque<ByteArray>()

    val size: Int get() = frames.size
    val isEmpty: Boolean get() = frames.isEmpty()

    /** Adiciona ao fim; retorna true se descartou o quadro mais antigo. */
    fun offer(packet: ByteArray): Boolean {
        var dropped = false
        while (frames.size >= maxFrames) {
            frames.removeFirst()
            dropped = true
        }
        frames.addLast(packet)
        return dropped
    }

    fun poll(): ByteArray? = if (frames.isEmpty()) null else frames.removeFirst()

    fun clear() = frames.clear()

    companion object {
        const val FRAME_MS = 20
        const val DEFAULT_MAX_FRAMES = 20 // ~400 ms para absorver rajadas/jitter sem cortar a fala
    }
}
