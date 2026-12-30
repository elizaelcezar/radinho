package app.radinho.ptt.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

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
 * Sintetiza tons curtos via ToneGenerator (sem arquivos/recursos extras).
 * Pode ser desligado nas Configurações ("Sons da interface").
 */
object SoundFeedback {
    @Volatile
    var enabled: Boolean = true

    private val handler = Handler(Looper.getMainLooper())
    private var generator: ToneGenerator? = null

    private fun generator(): ToneGenerator? {
        if (generator == null) {
            generator = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 45) }.getOrNull()
        }
        return generator
    }

    private fun tone(code: Int, durationMs: Int, delayMs: Long = 0L) {
        val run = {
            if (enabled) {
                runCatching { generator()?.startTone(code, durationMs) }
            }
        }
        if (delayMs <= 0L) handler.post(run) else handler.postDelayed(run, delayMs)
    }

    fun play(sound: UiSound) {
        if (!enabled) return
        when (sound) {
            UiSound.TAP -> tone(ToneGenerator.TONE_PROP_BEEP, 35)
            UiSound.PTT_START -> tone(ToneGenerator.TONE_DTMF_5, 70)
            UiSound.PTT_STOP -> tone(ToneGenerator.TONE_DTMF_9, 60)
            UiSound.PEER_JOIN -> {
                tone(ToneGenerator.TONE_PROP_ACK, 110)
                tone(ToneGenerator.TONE_DTMF_3, 70, 130)
            }
            UiSound.PEER_LEAVE -> tone(ToneGenerator.TONE_PROP_BEEP2, 120)
            UiSound.ROOM_CREATED -> {
                tone(ToneGenerator.TONE_DTMF_0, 65)
                tone(ToneGenerator.TONE_DTMF_1, 75, 85)
                tone(ToneGenerator.TONE_DTMF_2, 95, 175)
            }
            UiSound.ROOM_ENTERED -> tone(ToneGenerator.TONE_PROP_ACK, 150)
            UiSound.PRIVATE -> {
                tone(ToneGenerator.TONE_DTMF_A, 70)
                tone(ToneGenerator.TONE_DTMF_A, 70, 100)
            }
            UiSound.ALL -> tone(ToneGenerator.TONE_DTMF_3, 85)
            UiSound.SUCCESS -> tone(ToneGenerator.TONE_PROP_ACK, 140)
            UiSound.ERROR -> tone(ToneGenerator.TONE_PROP_NACK, 170)
        }
    }
}
