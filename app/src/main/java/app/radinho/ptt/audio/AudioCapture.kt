package app.radinho.ptt.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import androidx.core.content.ContextCompat
import app.radinho.ptt.protocol.AudioPacket
import java.io.IOException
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
 * Motor de captura "quente": o AudioRecord é preparado ao entrar no canal e fica parado até o PTT.
 * O PTT só sinaliza início/parada (sem recriar o motor e sem bloquear a main).
 * Leitura roda em thread própria de prioridade URGENT_AUDIO ("radinho-capture"), lê exatamente
 * 320 amostras por quadro e entrega o mesmo ShortArray reutilizado ao callback (sem alocação).
 * `stop()` apenas sinaliza: o worker sai do read atual (≤20 ms), chama rec.stop() e dorme.
 * Erros de leitura/callback param a captura e avisam via onError; a liberação acontece em IO.
 */
class AudioCapture(private val context: Context) {
    private val activeLock = ReentrantLock()
    private val wake = activeLock.newCondition()
    private val recLock = Any()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var record: AudioRecord? = null
    private var executor: ExecutorService? = null
    // DSP puro de voz (EQ + nivelador); processa o mesmo frame reutilizado, sem alocar por quadro.
    private val captureDsp = VoiceCaptureDsp(AudioPacket.SAMPLE_RATE)
    @Volatile
    private var active = false
    @Volatile
    private var prepared = false
    @Volatile
    private var onFrame: ((ShortArray) -> Unit)? = null
    @Volatile
    private var onError: ((Throwable) -> Unit)? = null

    val isPrepared: Boolean get() = prepared

    fun prepare(): Boolean {
        if (prepared) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        // VOICE_COMMUNICATION é a fonte indicada para VoIP (AGC/NS de hardware moderados);
        // VOICE_RECOGNITION e MIC ficam como fallback por aparelho. O DSP próprio continua
        // cuidando do timbre e do piso de ruído.
        val rec = createRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            ?: createRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            ?: createRecord(MediaRecorder.AudioSource.MIC)
            ?: return false
        synchronized(recLock) {
            record = rec
            prepared = true
        }
        val exec = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "radinho-capture").apply { isDaemon = true }
        }
        executor = exec
        exec.execute {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            captureLoop(rec)
        }
        return true
    }

    @SuppressLint("MissingPermission") // permissão verificada em prepare()
    private fun createRecord(source: Int): AudioRecord? {
        return try {
            val minBuffer = AudioRecord.getMinBufferSize(
                AudioPacket.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) return null
            val bufferBytes = AudioBufferPolicy.captureBufferBytes(minBuffer)
            val built = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(AudioPacket.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .build()
            if (built.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { built.release() }
                null
            } else {
                built
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Define os callbacks usados a cada quadro. [frame] é reutilizado; não guarde a referência. */
    fun setCallbacks(onFrame: ((ShortArray) -> Unit)?, onError: ((Throwable) -> Unit)?) {
        this.onFrame = onFrame
        this.onError = onError
    }

    /** Sinaliza início da captura (o worker chama startRecording). Não bloqueia. */
    fun start(): Boolean {
        if (!prepared || record == null) return false
        activeLock.withLock {
            if (!prepared) return false
            if (!active) {
                // Cada turno de fala começa com filtros/leveler zerados (sem resíduo anterior).
                captureDsp.reset()
                active = true
            }
            wake.signalAll()
        }
        return true
    }

    /**
     * Apenas sinaliza parada. O worker sai do read atual (≤20 ms), chama rec.stop() no finally
     * e volta a dormir — sem chamar AudioRecord.stop() na thread principal (evita jank e -3).
     */
    fun stop() {
        active = false
    }

    /** Libera tudo sem bloquear a thread chamadora (stop/join/release rodam em IO). */
    fun release() {
        activeLock.withLock {
            prepared = false
            active = false
            wake.signalAll()
        }
        onFrame = null
        onError = null
        val rec: AudioRecord?
        synchronized(recLock) {
            rec = record
            record = null
        }
        val exec = executor
        executor = null
        cleanupScope.launch {
            // Destrava um read pendente antes de aguardar a thread de captura terminar.
            synchronized(recLock) { runCatching { rec?.stop() } }
            if (exec != null) {
                exec.shutdown()
                try {
                    if (!exec.awaitTermination(500, TimeUnit.MILLISECONDS)) {
                        exec.shutdownNow()
                        exec.awaitTermination(200, TimeUnit.MILLISECONDS)
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    exec.shutdownNow()
                }
            }
            synchronized(recLock) { runCatching { rec?.release() } }
        }
    }

    private fun reportError(error: Throwable) {
        active = false
        val callback = onError
        try {
            callback?.invoke(error)
        } catch (_: Throwable) {
            // callback de erro nunca deve derrubar a thread de captura
        }
    }

    private fun captureLoop(rec: AudioRecord) {
        val frame = ShortArray(AudioPacket.ULAW_SAMPLES)
        while (prepared) {
            // Dorme até o PTT iniciar; não há gravação nem consumo enquanto parado.
            activeLock.withLock {
                while (!active && prepared) {
                    try {
                        wake.await(250, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return
                    }
                }
            }
            if (!prepared) break
            if (!active) continue
            try {
                synchronized(recLock) {
                    if (prepared && active) rec.startRecording()
                }
            } catch (e: Throwable) {
                active = false
                if (prepared) reportError(e)
                continue
            }
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                active = false
                if (prepared) reportError(IOException("Não foi possível iniciar a gravação"))
                continue
            }
            var readError: Throwable? = null
            try {
                while (active && prepared) {
                    var offset = 0
                    while (offset < frame.size && active && prepared) {
                        val n = try {
                            rec.read(frame, offset, frame.size - offset)
                        } catch (e: Throwable) {
                            // stop()/release() podem fazer o read retornar erro; só reporta se ainda ativo.
                            if (active && prepared) readError = e
                            active = false
                            break
                        }
                        if (n < 0) {
                            if (active && prepared) readError = IOException("Falha ao capturar áudio ($n)")
                            active = false
                            break
                        }
                        if (n == 0) {
                            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                                if (active && prepared) readError = IOException("Gravação interrompida")
                                active = false
                            } else {
                                try {
                                    Thread.sleep(2)
                                } catch (_: InterruptedException) {
                                    Thread.currentThread().interrupt()
                                    active = false
                                    break
                                }
                            }
                            continue
                        }
                        offset += n
                    }
                    if (offset == frame.size && active && prepared) {
                        try {
                            // Só processa quando o turno ainda está ativo; DSP in-place, sem alocar.
                            captureDsp.process(frame)
                            onFrame?.invoke(frame)
                        } catch (e: Throwable) {
                            readError = e
                            active = false
                        }
                    }
                }
            } catch (e: Throwable) {
                readError = e
                active = false
            } finally {
                // stop() do AudioRecord sempre na thread de captura (nunca na main no PTT).
                synchronized(recLock) { runCatching { rec.stop() } }
            }
            if (readError != null && prepared) reportError(readError)
        }
    }
}
