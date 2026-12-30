package app.radinho.ptt.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.G711
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Motor de reprodução "quente": o AudioTrack é criado ao entrar no canal e só é liberado ao sair.
 * Toca o primeiro quadro assim que chega (streaming), com fila curta que descarta os mais antigos
 * acima de ~120 ms. O fluxo de cada quadro não toca no estado do Compose.
 */
class AudioPlayer {
    private val lock = Any()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = PlaybackQueue()
    private var flushRequested = false
    private var released = false
    private var muted = false
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var track: AudioTrack? = null
    private val pcmBuffer = ShortArray(AudioPacket.ULAW_SAMPLES)
    private var job: Job? = null
    @Volatile
    private var ready = false

    /** Prepara o AudioTrack (sem tocar). Retorna false se o aparelho não suportar o formato. */
    fun prepare(scope: CoroutineScope): Boolean {
        if (ready) return true
        return try {
            val minBuffer = AudioTrack.getMinBufferSize(
                AudioPacket.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) return false
            val frameBytes = AudioPacket.ULAW_SAMPLES * 2
            val bufferBytes = maxOf(minBuffer, frameBytes * 2)
            val built = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(AudioPacket.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            if (built.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { built.release() }
                return false
            }
            track = built
            ready = true
            val isMuted = synchronized(lock) { muted }
            runCatching { built.setVolume(if (isMuted) 0f else 1f) }
            job = scope.launch(Dispatchers.IO) { playbackLoop(built) }
            true
        } catch (_: Throwable) {
            runCatching { track?.release() }
            track = null
            ready = false
            false
        }
    }

    /** Mudo/restaura a saída (usado quando o foco de áudio é perdido). */
    fun setMuted(value: Boolean) {
        val t = synchronized(lock) {
            muted = value
            track
        }
        runCatching { t?.setVolume(if (value) 0f else 1f) }
    }

    /**
     * Novo turno de fala (primeiro quadro ou troca de falante): limpa a fila e zera o buffer
     * do AudioTrack para não tocar áudio antigo. O flush acontece na coroutine de reprodução.
     */
    fun onNewTalk() {
        synchronized(lock) {
            if (released) return
            queue.clear()
            flushRequested = true
        }
        wake.trySend(Unit)
    }

    /** Enfileira um pacote de áudio (325 bytes). Descarta os mais antigos se a fila lotar. */
    fun enqueue(packet: ByteArray) {
        synchronized(lock) {
            if (released) return
            queue.offer(packet)
        }
        wake.trySend(Unit)
    }

    private suspend fun playbackLoop(audioTrack: AudioTrack) {
        for (signal in wake) {
            while (true) {
                var frame: ByteArray? = null
                var doFlush = false
                var isMuted = false
                synchronized(lock) {
                    if (released) return
                    isMuted = muted
                    if (flushRequested) {
                        flushRequested = false
                        doFlush = true
                    }
                    if (!doFlush) frame = queue.poll()
                }
                if (doFlush) {
                    // (Re)inicia a reprodução o mais cedo possível; play/flush são não bloqueantes.
                    runCatching {
                        if (audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            audioTrack.pause()
                            audioTrack.flush()
                            audioTrack.play()
                        } else {
                            audioTrack.flush()
                            audioTrack.play()
                        }
                        audioTrack.setVolume(if (isMuted) 0f else 1f)
                    }
                    continue
                }
                val packet = frame ?: break
                G711.decode(packet, AudioPacket.HEADER_SIZE, pcmBuffer, 0, AudioPacket.ULAW_SAMPLES)
                var offset = 0
                while (offset < pcmBuffer.size) {
                    val written = runCatching {
                        audioTrack.write(pcmBuffer, offset, pcmBuffer.size - offset, AudioTrack.WRITE_BLOCKING)
                    }.getOrDefault(-1)
                    if (written <= 0) break
                    offset += written
                }
            }
        }
    }

    /** Libera o AudioTrack sem bloquear a thread chamadora (pause/flush/release em IO). */
    fun release() {
        val t: AudioTrack?
        val j: Job?
        synchronized(lock) {
            if (released) return
            released = true
            queue.clear()
            t = track
            track = null
            j = job
            job = null
        }
        ready = false
        wake.close()
        j?.cancel()
        cleanupScope.launch {
            runCatching { t?.pause() }
            if (j != null) withTimeoutOrNull(200L) { j.join() }
            runCatching { t?.flush() }
            runCatching { t?.release() }
        }
    }
}
