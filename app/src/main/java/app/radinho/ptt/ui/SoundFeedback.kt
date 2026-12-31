package app.radinho.ptt.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Avisos sonoros curtos e distintos para ações e eventos da interface. */
enum class UiSound {
    TAP,
    PTT_START,
    PTT_STOP,
    PEER_JOIN,
    PEER_LEAVE,
    ROOM_CREATED,
    ROOM_ENTERED,
    PRIVATE,
    ALL,
    SUCCESS,
    ERROR,
}

/**
 * Sintetiza tons curtos estilo comunicador (bips/chirps de rádio PTT) em memória,
 * sem arquivos/recursos extras. Pode ser desligado nas Configurações ("Sons da interface").
 */
object SoundFeedback {
    @Volatile
    var enabled: Boolean = true

    private const val SAMPLE_RATE = 22050
    private const val MAX_AMPLITUDE = 0.30

    private val handler = Handler(Looper.getMainLooper())

    /** Segmento de tom: frequência em Hz (0 = silêncio) e duração em ms. */
    private data class Tone(val hz: Int, val ms: Int)

    private fun wave(vararg tones: Tone): ShortArray {
        val total = tones.sumOf { (SAMPLE_RATE * it.ms) / 1000 }
        val out = ShortArray(total)
        var offset = 0
        for (tone in tones) {
            val count = (SAMPLE_RATE * tone.ms) / 1000
            if (tone.hz > 0) {
                val fade = min(count / 4, SAMPLE_RATE / 250) // ~4 ms
                for (i in 0 until count) {
                    val raw = sin(2.0 * PI * tone.hz * i / SAMPLE_RATE) * MAX_AMPLITUDE
                    val env = when {
                        i < fade -> i.toDouble() / fade
                        i >= count - fade -> (count - i).toDouble() / fade
                        else -> 1.0
                    }
                    out[offset + i] = (raw * env * Short.MAX_VALUE).toInt().toShort()
                }
            }
            offset += count
        }
        return out
    }

    private fun playPcm(pcm: ShortArray) {
        if (!enabled || pcm.isEmpty()) return
        val run: () -> Unit = {
            if (enabled) {
                runCatching {
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(SAMPLE_RATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(pcm.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    val durationMs = (pcm.size * 1000L) / SAMPLE_RATE
                    handler.postDelayed({
                        runCatching { track.stop(); track.release() }
                        Unit
                    }, durationMs + 120L)
                    Unit
                }
            }
        }
        // Toca imediatamente quando já estamos na main thread (ex.: bip de PTT antes
        // de o microfone entrar em modo comunicação); fora dela, agenda no handler.
        if (Looper.myLooper() == Looper.getMainLooper()) run() else handler.post(run)
    }

    fun play(sound: UiSound) {
        if (!enabled) return
        when (sound) {
            UiSound.TAP -> playPcm(wave(Tone(700, 22)))
            // Bip curto de "pronto para falar" (PTT apertado).
            UiSound.PTT_START -> playPcm(wave(Tone(1175, 65)))
            // Roger beep de fim de transmissão: dois tons descendentes de rádio.
            UiSound.PTT_STOP -> playPcm(wave(Tone(1175, 55), Tone(0, 45), Tone(880, 90)))
            UiSound.PEER_JOIN -> playPcm(wave(Tone(880, 50), Tone(0, 25), Tone(1320, 70)))
            UiSound.PEER_LEAVE -> playPcm(wave(Tone(1320, 55), Tone(0, 25), Tone(780, 80)))
            UiSound.ROOM_CREATED -> playPcm(
                wave(Tone(880, 55), Tone(0, 20), Tone(1108, 55), Tone(0, 20), Tone(1480, 85))
            )
            UiSound.ROOM_ENTERED -> playPcm(wave(Tone(1320, 55), Tone(0, 20), Tone(1760, 65)))
            UiSound.PRIVATE -> playPcm(
                wave(Tone(1568, 45), Tone(0, 70), Tone(1568, 45))
            )
            UiSound.ALL -> playPcm(wave(Tone(880, 65), Tone(0, 20), Tone(1320, 70)))
            UiSound.SUCCESS -> playPcm(wave(Tone(1108, 55), Tone(0, 20), Tone(1480, 80)))
            UiSound.ERROR -> playPcm(wave(Tone(440, 85), Tone(0, 25), Tone(370, 115)))
        }
    }
}
