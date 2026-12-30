package app.radinho.ptt.audio

import app.radinho.ptt.protocol.AudioPacket

/**
 * Política de buffers de áudio (lógica pura, testável em JVM).
 * - Reprodução: mínimo de 4 quadros (~80 ms) e pelo menos 2× o minBuffer do aparelho.
 * - Captura: mínimo de 8 quadros (~160 ms) e pelo menos 2× o minBuffer do aparelho.
 *   Buffer maior na captura não adiciona latência quando o worker lê continuamente;
 *   apenas evita overrun quando a CPU atrasa.
 */
object AudioBufferPolicy {
    const val FRAME_SAMPLES = AudioPacket.ULAW_SAMPLES // 320 amostras = 20 ms a 16 kHz
    const val FRAME_BYTES_PCM16 = FRAME_SAMPLES * 2 // 640 bytes por quadro
    const val PLAYBACK_MIN_FRAMES = 6 // ~120 ms (absorve jitter de 4G sem cortar)
    const val CAPTURE_MIN_FRAMES = 8 // ~160 ms

    fun playbackBufferBytes(minBufferBytes: Int): Int {
        val min = minBufferBytes.coerceAtLeast(0)
        return maxOf(
            FRAME_BYTES_PCM16,
            min * 2,
            FRAME_BYTES_PCM16 * PLAYBACK_MIN_FRAMES,
        )
    }

    fun captureBufferBytes(minBufferBytes: Int): Int {
        val min = minBufferBytes.coerceAtLeast(0)
        return maxOf(
            FRAME_BYTES_PCM16,
            min * 2,
            FRAME_BYTES_PCM16 * CAPTURE_MIN_FRAMES,
        )
    }
}
