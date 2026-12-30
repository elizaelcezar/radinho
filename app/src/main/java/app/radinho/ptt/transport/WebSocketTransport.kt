package app.radinho.ptt.transport

import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** SocketFactory com TCP_NODELAY e prioridade de baixa latência quando suportado. */
class LowLatencySocketFactory : SocketFactory() {
    private fun configure(socket: Socket): Socket {
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.keepAlive = true }
        // IPTOS_LOWDELAY (0x10) | IPTOS_THROUGHPUT (0x08)
        runCatching { socket.trafficClass = 0x10 or 0x08 }
        return socket
    }

    override fun createSocket(): Socket = configure(Socket())

    override fun createSocket(host: String?, port: Int): Socket {
        val socket = configure(Socket())
        socket.connect(java.net.InetSocketAddress(host, port))
        return socket
    }

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket {
        val socket = configure(Socket())
        socket.bind(java.net.InetSocketAddress(localHost, localPort))
        socket.connect(java.net.InetSocketAddress(host, port))
        return socket
    }

    override fun createSocket(host: InetAddress?, port: Int): Socket {
        val socket = configure(Socket())
        socket.connect(java.net.InetSocketAddress(host, port))
        return socket
    }

    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket {
        val socket = configure(Socket())
        socket.bind(java.net.InetSocketAddress(localAddress, localPort))
        socket.connect(java.net.InetSocketAddress(address, port))
        return socket
    }
}

/**
 * Cliente WebSocket (OkHttp) do modo Internet.
 * - ping de controle a cada 20 s (OkHttp), sem permessage-deflate
 * - texto = JSON; binário = pacote de áudio de 325 bytes
 * - áudio descartado se a fila de saída do OkHttp passar de 4096 bytes (não acumula atraso)
 * - mensagens de controle nunca são descartadas
 */
class WebSocketTransport(private val url: String) : ClientTransport {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .protocols(listOf(Protocol.HTTP_1_1))
        .socketFactory(LowLatencySocketFactory())
        .build()

    private val opened = CompletableDeferred<Unit>()
    private val texts = Channel<String>(capacity = WebSocketFrames.MAX_TEXT_QUEUE)
    private val audio = Channel<ByteArray>(capacity = 32)
    private var webSocket: WebSocket? = null
    @Volatile
    private var failure: Throwable? = null
    @Volatile
    private var userClosed = false

    override suspend fun connect() {
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: IllegalArgumentException) {
            throw IOException("Endereço do servidor inválido.", e)
        }
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                // Limita o tamanho em bytes UTF-8 e a fila de controle antes de enfileirar.
                val bytes = text.toByteArray(Charsets.UTF_8)
                if (!WebSocketFrames.isWithinTextLimit(bytes.size)) {
                    fail(IOException("Mensagem inválida do servidor"))
                    return
                }
                if (!texts.trySend(text).isSuccess) {
                    fail(IOException("Excesso de mensagens do servidor"))
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // Valida tamanho e tipo ANTES de copiar os bytes (descarta/erro de protocolo).
                val firstByte = if (bytes.size > 0) bytes[0].toInt() else -1
                if (!WebSocketFrames.isValidBinary(bytes.size, firstByte)) {
                    fail(IOException("Pacote inválido do servidor"))
                    return
                }
                val packet = bytes.toByteArray()
                if (!audio.trySend(packet).isSuccess) {
                    audio.tryReceive()
                    audio.trySend(packet)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(1000, null) }
                fail(IOException("Conexão encerrada pelo servidor"))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                fail(IOException("Conexão encerrada pelo servidor"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val error = if (response != null) {
                    IOException("Servidor respondeu HTTP ${response.code}", t)
                } else {
                    t
                }
                fail(error)
            }
        }
        val socket = client.newWebSocket(request, listener)
        webSocket = socket
        if (userClosed) {
            runCatching { socket.cancel() }
            throw IOException("Conexão encerrada")
        }
        val completed = withTimeoutOrNull(10_000L) {
            try {
                opened.await()
                true
            } catch (e: Exception) {
                throw e
            }
        }
        if (completed == null) {
            runCatching { socket.cancel() }
            throw SocketTimeoutException("Tempo esgotado ao conectar")
        }
        // close() pode ter ocorrido durante o connect: não deixa o WebSocket vazar.
        if (userClosed) {
            runCatching { socket.cancel() }
            throw IOException("Conexão encerrada")
        }
        failure?.let { throw it }
    }

    private fun fail(t: Throwable) {
        if (userClosed) {
            opened.completeExceptionally(IOException("Conexão encerrada"))
            texts.close()
            audio.close()
            return
        }
        if (failure == null) failure = t
        if (!opened.isCompleted) opened.completeExceptionally(t)
        texts.close()
        audio.close()
        runCatching { webSocket?.cancel() }
    }

    override suspend fun send(payload: ByteArray) {
        val socket = webSocket ?: throw IOException("Conexão encerrada")
        if (payload.isNotEmpty() && payload[0].toInt() == '{'.code) {
            if (!socket.send(payload.toString(Charsets.UTF_8))) {
                throw IOException("Conexão encerrada")
            }
        } else {
            // Backpressure: se o buffer de saída do OkHttp acumulou > 4 KB, descarta o quadro
            // de áudio em vez de enfileirar atraso. Controle (texto) nunca é descartado.
            if (socket.queueSize() > MAX_QUEUE_BYTES) return
            socket.send(payload.toByteString())
        }
    }

    override suspend fun receive(): ByteArray? {
        while (true) {
            texts.tryReceive().getOrNull()?.let { return it.toByteArray(Charsets.UTF_8) }
            val result = select<ByteArray?> {
                texts.onReceiveCatching { it.getOrNull()?.toByteArray(Charsets.UTF_8) }
                audio.onReceiveCatching { it.getOrNull() }
            }
            if (result != null) return result
            // Um canal fechou: drena o outro antes de encerrar.
            audio.tryReceive().getOrNull()?.let { return it }
            texts.tryReceive().getOrNull()?.let { return it.toByteArray(Charsets.UTF_8) }
            if (texts.isClosedForReceive || audio.isClosedForReceive) return null
        }
    }

    override fun close() {
        if (userClosed) return
        userClosed = true
        val socket = webSocket
        webSocket = null
        if (!opened.isCompleted) opened.completeExceptionally(IOException("Conexão encerrada"))
        runCatching { socket?.close(1000, "tchau") }
        runCatching { socket?.cancel() }
        texts.close()
        audio.close()
        runCatching { client.dispatcher.executorService.shutdown() }
        runCatching { client.connectionPool.evictAll() }
    }

    companion object {
        const val MAX_QUEUE_BYTES = 8192L
    }
}
