package app.radinho.ptt.transport

import app.radinho.ptt.protocol.Framing
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Transporte de mensagens já enquadradas (payload de até 4096 bytes) usado pelo cliente.
 * Cada item é um pacote de áudio de 325 bytes ou um JSON UTF-8.
 */
interface ClientTransport {
    suspend fun connect()
    suspend fun send(payload: ByteArray)
    /** Suspende até o próximo payload ou retorna null quando a conexão termina. */
    suspend fun receive(): ByteArray?
    /** Libera recursos; pode ser chamado de qualquer thread e mais de uma vez. */
    fun close()
}

/** Lado servidor do hub local: lê/escreve payloads enquadrados e fecha a conexão. */
interface HubLink {
    suspend fun read(): ByteArray?
    suspend fun write(payload: ByteArray)
    fun close()
}

/**
 * Par em memória usado pelo host local (o próprio celular participa do hub como cliente).
 * Também serve como abstração fake nos testes do hub.
 */
class LoopbackPair private constructor(
    private val toHub: Channel<ByteArray>,
    private val toClient: Channel<ByteArray>,
) {
    val hubLink: HubLink = object : HubLink {
        override suspend fun read(): ByteArray? = toHub.receiveCatching().getOrNull()

        override suspend fun write(payload: ByteArray) {
            try {
                toClient.send(payload)
            } catch (e: Exception) {
                throw IOException("Loopback fechado", e)
            }
        }

        override fun close() {
            toHub.close()
            toClient.close()
        }
    }

    val clientTransport: ClientTransport = object : ClientTransport {
        override suspend fun connect() = Unit

        override suspend fun send(payload: ByteArray) {
            try {
                // Cópia: o cliente recicla o buffer de captura logo após o envio.
                toHub.send(payload.copyOf())
            } catch (e: Exception) {
                throw IOException("Loopback fechado", e)
            }
        }

        override suspend fun receive(): ByteArray? = toClient.receiveCatching().getOrNull()

        override fun close() {
            toHub.close()
            toClient.close()
        }
    }

    companion object {
        fun create(bufferCapacity: Int = 64): LoopbackPair =
            LoopbackPair(Channel(bufferCapacity), Channel(bufferCapacity))
    }
}

/**
 * HubLink sobre streams (TCP/RFCOMM) com enquadramento de comprimento.
 * Leituras/escritas bloqueantes rodam em Dispatchers.IO; escritas são serializadas.
 */
class StreamHubLink(
    private val input: java.io.InputStream,
    private val output: java.io.OutputStream,
    private val closeAction: () -> Unit,
) : HubLink {
    private val writeMutex = Mutex()
    private val scratch = ByteArray(Framing.HEADER_SIZE + Framing.MAX_FRAME_SIZE)
    @Volatile
    private var closed = false

    override suspend fun read(): ByteArray? = withContext(Dispatchers.IO) {
        Framing.readFrame(input)
    }

    override suspend fun write(payload: ByteArray) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                Framing.writeFrame(output, payload, scratch)
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { closeAction() }
    }
}
