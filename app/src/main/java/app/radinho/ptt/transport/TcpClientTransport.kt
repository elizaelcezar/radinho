package app.radinho.ptt.transport

import app.radinho.ptt.protocol.Framing
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Cliente TCP do modo Wi-Fi local: enquadramento por comprimento, TCP_NODELAY e flush por quadro. */
class TcpClientTransport(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int = 8_000,
) : ClientTransport {
    init {
        require(connectTimeoutMs > 0) { "connectTimeoutMs inválido" }
    }
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: java.io.OutputStream? = null
    private val writeMutex = Mutex()
    private val scratch = ByteArray(Framing.HEADER_SIZE + Framing.MAX_FRAME_SIZE)
    @Volatile
    private var closed = false

    override suspend fun connect() {
        withContext(Dispatchers.IO) {
            if (closed) throw IOException("Conexão encerrada")
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), connectTimeoutMs)
                s.tcpNoDelay = true
                s.keepAlive = true
                runCatching { s.trafficClass = 0x10 } // IPTOS_LOWDELAY
                socket = s
                // close() pode ter acontecido durante o connect(): fecha o socket recém-criado.
                if (closed) {
                    runCatching { s.close() }
                    socket = null
                    throw IOException("Conexão encerrada")
                }
                input = s.getInputStream()
                output = s.getOutputStream()
            } catch (e: Exception) {
                runCatching { s.close() }
                throw if (e is SocketTimeoutException) IOException("Tempo esgotado ao conectar", e) else e
            }
        }
    }

    override suspend fun send(payload: ByteArray) {
        writeMutex.withLock {
            val out = output ?: throw IOException("Conexão encerrada")
            withContext(Dispatchers.IO) {
                Framing.writeFrame(out, payload, scratch)
            }
        }
    }

    override suspend fun receive(): ByteArray? {
        val stream = input ?: return null
        return withContext(Dispatchers.IO) {
            try {
                Framing.readFrame(stream)
            } catch (e: Exception) {
                if (closed) null else throw e
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket?.close() }
        socket = null
    }
}
