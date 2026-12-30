package app.radinho.ptt.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import app.radinho.ptt.protocol.AudioPacket
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Motor de captura "quente": o AudioRecord é preparado ao entrar no canal e fica parado até o PTT.
 * O PTT só inicia/para a gravação (sem recriar o motor). Lê exatamente 320 amostras por quadro,
 * com buffer pequeno, e entrega o mesmo ShortArray reutilizado ao callback (sem alocação por quadro).
 * Erros de leitura/callback param a captura e avisam via onError; a liberação acontece em IO.
 */
class AudioCapture(private val context: Context) {
    private val activeFlow = MutableStateFlow(false)
    private val recLock = Any()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null
    private var worker: Job? = null
    @Volatile
    private var prepared = false
    @Volatile
    private var onFrame: ((ShortArray) -> Unit)? = null
    @Volatile
    private var onError: ((Throwable) -> Unit)? = null

    val isPrepared: Boolean get() = prepared

    fun prepare(scope: CoroutineScope): Boolean {
        if (prepared) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        val rec = createRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            ?: createRecord(MediaRecorder.AudioSource.MIC)
            ?: return false
        synchronized(recLock) {
            record = rec
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = runCatching { AcousticEchoCanceler.create(rec.audioSessionId) }.getOrNull()
                        ?.also { effect -> runCatching { effect.enabled = true } }
                }
                if (NoiseSuppressor.isAvailable()) {
                    noise = runCatching { NoiseSuppressor.create(rec.audioSessionId) }.getOrNull()
                        ?.also { effect -> runCatching { effect.enabled = true } }
                }
            } catch (_: Throwable) {
                // Efeitos são opcionais; seguimos sem eles.
            }
            prepared = true
        }
        worker = scope.launch(Dispatchers.IO) { captureLoop(rec) }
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
            val frameBytes = AudioPacket.ULAW_SAMPLES * 2
            // Buffer pequeno: 2 quadros (ou o mínimo exigido pelo aparelho).
            val bufferBytes = maxOf(minBuffer, frameBytes * 2)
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

    /** Inicia a captura (startRecording no worker). Retorna false se o motor não foi preparado. */
    fun start(): Boolean {
        if (!prepared || record == null) return false
        activeFlow.value = true
        return true
    }

    /** Para a captura sem liberar o AudioRecord. */
    fun stop() {
        if (!activeFlow.value) return
        activeFlow.value = false
        // Desbloqueia um read pendente para o worker sair do laço e chamar stop().
        synchronized(recLock) { runCatching { record?.stop() } }
    }

    /** Libera tudo sem bloquear a thread chamadora (join/release rodam em IO). */
    fun release() {
        activeFlow.value = false
        prepared = false
        onFrame = null
        onError = null
        val rec: AudioRecord?
        val effects: List<AudioEffect>
        val w: Job?
        synchronized(recLock) {
            rec = record
            record = null
            w = worker
            worker = null
            effects = listOfNotNull(aec, noise)
            aec = null
            noise = null
            // Destrava um read pendente antes de liberar o recurso.
            runCatching { rec?.stop() }
        }
        w?.cancel()
        cleanupScope.launch {
            if (w != null) withTimeoutOrNull(1000L) { w.join() }
            effects.forEach { runCatching { it.release() } }
            synchronized(recLock) { runCatching { rec?.release() } }
        }
    }

    private fun reportError(error: Throwable) {
        activeFlow.value = false
        val callback = onError
        try {
            callback?.invoke(error)
        } catch (_: Throwable) {
            // callback de erro nunca deve derrubar o worker
        }
    }

    private suspend fun captureLoop(rec: AudioRecord) {
        val frame = ShortArray(AudioPacket.ULAW_SAMPLES)
        while (currentCoroutineContext().isActive && prepared) {
            // Dorme até o PTT iniciar; não há gravação nem consumo enquanto parado.
            activeFlow.first { it || !prepared }
            if (!prepared) break
            if (!activeFlow.value) continue
            try {
                synchronized(recLock) {
                    if (activeFlow.value && prepared) rec.startRecording()
                }
            } catch (e: Throwable) {
                activeFlow.value = false
                reportError(e)
                continue
            }
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                activeFlow.value = false
                reportError(IOException("Não foi possível iniciar a gravação"))
                continue
            }
            var readError: Throwable? = null
            try {
                while (activeFlow.value && prepared && currentCoroutineContext().isActive) {
                    var offset = 0
                    while (offset < frame.size && activeFlow.value && prepared) {
                        val n = try {
                            rec.read(frame, offset, frame.size - offset)
                        } catch (e: Throwable) {
                            readError = e
                            activeFlow.value = false
                            break
                        }
                        if (n < 0) {
                            readError = IOException("Falha ao capturar áudio ($n)")
                            activeFlow.value = false
                            break
                        }
                        if (n == 0) {
                            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                                activeFlow.value = false
                            } else {
                                delay(2)
                            }
                            continue
                        }
                        offset += n
                    }
                    if (offset == frame.size && activeFlow.value && prepared) {
                        try {
                            onFrame?.invoke(frame)
                        } catch (e: Throwable) {
                            readError = e
                            activeFlow.value = false
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                readError = e
                activeFlow.value = false
            } finally {
                synchronized(recLock) { runCatching { rec.stop() } }
            }
            if (readError != null) reportError(readError)
        }
    }
}
