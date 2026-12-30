package app.radinho.ptt.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.G711
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Motor de reprodução "quente": o AudioTrack é criado ao entrar no canal e só é liberado ao sair.
 * Toca o primeiro quadro assim que chega (streaming), com fila curta que descarta os mais antigos
 * acima de ~120 ms. O fluxo de cada quadro não toca no estado do Compose.
 *
 * Decodificação e escrita rodam em thread própria de prioridade URGENT_AUDIO ("radinho-playback").
 * Antes/depois de cada escrita o estado do AudioTrack é verificado: se ele parou por underrun
 * (comportamento de alguns OEMs), play() é chamado para retomar sem travar a fala.
 */
class AudioPlayer {
    private val lock = ReentrantLock()
    private val wake = lock.newCondition()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = PlaybackQueue()
    private var flushRequested = false
    @Volatile
    private var released = false
    private var muted = false
    private var track: AudioTrack? = null
    private var executor: ExecutorService? = null
    private val pcmBuffer = ShortArray(AudioPacket.ULAW_SAMPLES)
    // DSP puro de reprodução (EQ suave + leveler/limiter); processa o pcmBuffer in-place.
    private val playbackDsp = VoicePlaybackDsp(AudioPacket.SAMPLE_RATE)
    @Volatile
    private var ready = false

    /** Prepara o AudioTrack e a thread de reprodução (sem tocar). Retorna false se não suportado. */
    fun prepare(): Boolean {
        if (ready) return true
        var built: AudioTrack? = null
        return try {
            built = buildTrack() ?: return false
            val exec = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "radinho-playback").apply { isDaemon = true }
            }
            val isMuted = lock.withLock { muted }
            track = built
            ready = true
            runCatching { built.setVolume(if (isMuted) 0f else 1f) }
            executor = exec
            val audioTrack = built
            exec.execute {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                playbackLoop(audioTrack)
            }
            true
        } catch (_: Throwable) {
            runCatching { built?.release() }
            lock.withLock {
                track = null
                executor?.shutdownNow()
                executor = null
            }
            ready = false
            false
        }
    }

    private fun buildTrack(): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            AudioPacket.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        val bufferBytes = AudioBufferPolicy.playbackBufferBytes(minBuffer)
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
            return null
        }
        return built
    }

    /** Mudo/restaura a saída (usado quando o foco de áudio é perdido). */
    fun setMuted(value: Boolean) {
        val t = lock.withLock {
            muted = value
            wake.signalAll()
            track
        }
        runCatching { t?.setVolume(if (value) 0f else 1f) }
    }

    /**
     * Novo turno de fala (primeiro quadro ou troca de falante): limpa a fila e zera o buffer
     * do AudioTrack para não tocar áudio antigo. O flush acontece na thread de reprodução.
     */
    fun onNewTalk() {
        lock.withLock {
            if (released) return
            queue.clear()
            flushRequested = true
            // Zera filtros/leveler junto com o flush para não arrastar resíduo do turno anterior.
            playbackDsp.reset()
            wake.signalAll()
        }
    }

    /** Enfileira um pacote de áudio (325 bytes). Descarta os mais antigos se a fila lotar. */
    fun enqueue(packet: ByteArray) {
        lock.withLock {
            if (released) return
            queue.offer(packet)
            wake.signalAll()
        }
    }

    private fun playbackLoop(audioTrack: AudioTrack) {
        var appliedMuted: Boolean? = null
        while (true) {
            var frame: ByteArray? = null
            var doFlush = false
            var isMuted = false
            lock.withLock {
                while (!released && !flushRequested && queue.isEmpty) {
                    try {
                        wake.await(250, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return
                    }
                }
                if (released) return
                isMuted = muted
                if (flushRequested) {
                    flushRequested = false
                    doFlush = true
                }
                if (!doFlush) frame = queue.poll()
            }
            if (doFlush) {
                flushTrack(audioTrack, isMuted)
                appliedMuted = isMuted
                continue
            }
            val packet = frame ?: continue
            if (appliedMuted != isMuted) {
                runCatching { audioTrack.setVolume(if (isMuted) 0f else 1f) }
                appliedMuted = isMuted
            }
            G711.decode(packet, AudioPacket.HEADER_SIZE, pcmBuffer, 0, AudioPacket.ULAW_SAMPLES)
            // EQ/leveler in-place antes de escrever no AudioTrack (sem alocar por quadro).
            playbackDsp.process(pcmBuffer)
            val ok = writeFrameWithRecovery(audioTrack, pcmBuffer)
            if (!ok) {
                // Erro persistente no quadro: não mata o loop; pausa curta e tenta o próximo.
                try {
                    Thread.sleep(5)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    /** Limpa o buffer e (re)inicia a reprodução; reaplica o volume (mute) vigente. */
    private fun flushTrack(audioTrack: AudioTrack, isMuted: Boolean) {
        runCatching {
            if (audioTrack.playState == AudioTrack.PLAYSTATE_PLAYING) {
                audioTrack.pause()
                audioTrack.flush()
                audioTrack.play()
            } else {
                runCatching { audioTrack.flush() }
                runCatching { audioTrack.play() }
            }
        }
        runCatching { audioTrack.setVolume(if (isMuted) 0f else 1f) }
    }

    /** Retoma a reprodução se o AudioTrack tiver parado (underrun/OEM), com segurança. */
    private fun ensurePlaying(audioTrack: AudioTrack) {
        if (released) return
        runCatching {
            if (audioTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                audioTrack.play()
            }
        }
    }

    /**
     * Escreve um quadro PCM16 com recuperação de underrun: garante play() antes e depois da
     * escrita e, se write() falhar, tenta retomar uma vez antes de desistir do quadro.
     * Retorna true se o quadro foi escrito por completo.
     */
    private fun writeFrameWithRecovery(audioTrack: AudioTrack, pcm: ShortArray): Boolean {
        if (released) return false
        ensurePlaying(audioTrack)
        var offset = 0
        var retried = false
        while (offset < pcm.size) {
            if (released) return false
            val written = runCatching {
                audioTrack.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
            }.getOrDefault(-1)
            if (written > 0) {
                offset += written
                continue
            }
            if (!retried) {
                retried = true
                ensurePlaying(audioTrack)
                continue
            }
            break
        }
        if (released) return false
        ensurePlaying(audioTrack)
        return offset >= pcm.size
    }

    /** Libera o AudioTrack e encerra a thread de reprodução sem bloquear a thread chamadora. */
    fun release() {
        val t: AudioTrack?
        val exec: ExecutorService?
        lock.withLock {
            if (released) return
            released = true
            queue.clear()
            flushRequested = false
            wake.signalAll()
            t = track
            track = null
            exec = executor
            executor = null
        }
        ready = false
        cleanupScope.launch {
            // pause() destrava um write() bloqueante pendente antes do join.
            runCatching { t?.pause() }
            if (exec != null) {
                exec.shutdown()
                try {
                    if (!exec.awaitTermination(400, TimeUnit.MILLISECONDS)) {
                        exec.shutdownNow()
                        exec.awaitTermination(150, TimeUnit.MILLISECONDS)
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    exec.shutdownNow()
                }
            }
            runCatching { t?.flush() }
            runCatching { t?.release() }
        }
    }
}
