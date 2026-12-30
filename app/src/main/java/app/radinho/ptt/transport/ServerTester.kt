package app.radinho.ptt.transport

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Teste de conexão do servidor de internet: abre um WebSocket (sem enviar hello) e
 * considera sucesso o onOpen. Retorna null em caso de sucesso ou uma mensagem amigável.
 */
object ServerTester {
    const val TIMEOUT_MS = 6_000L

    suspend fun test(url: String, timeoutMs: Long = TIMEOUT_MS): String? {
        val client = OkHttpClient.Builder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .protocols(listOf(Protocol.HTTP_1_1))
            .socketFactory(LowLatencySocketFactory())
            .build()
        var socket: WebSocket? = null
        try {
            val request = try {
                Request.Builder().url(url).build()
            } catch (_: Exception) {
                return "Endereço do servidor inválido."
            }
            val result: Result<Unit>? = withTimeoutOrNull(timeoutMs) {
                try {
                    suspendCancellableCoroutine<Unit> { cont ->
                        val ws = client.newWebSocket(request, object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                if (cont.isActive) {
                                    val error = if (response != null) {
                                        IOException("HTTP ${response.code}", t)
                                    } else {
                                        t
                                    }
                                    cont.resumeWithException(error)
                                }
                            }
                        })
                        socket = ws
                        cont.invokeOnCancellation { runCatching { ws.cancel() } }
                    }
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            return when {
                result == null ->
                    "Servidor não respondeu em ${(timeoutMs / 1000).coerceAtLeast(1)} s. Verifique o endereço e sua internet."
                result.isSuccess -> null
                else -> friendlyError(result.exceptionOrNull() ?: IOException("falha"))
            }
        } finally {
            runCatching { socket?.close(1000, "teste") }
            runCatching { socket?.cancel() }
            runCatching { client.dispatcher.executorService.shutdown() }
            runCatching { client.connectionPool.evictAll() }
        }
    }

    fun friendlyError(error: Throwable): String {
        val cause = error.cause
        val message = error.message.orEmpty()
        return when {
            error is UnknownHostException || cause is UnknownHostException ->
                "Servidor não encontrado. Verifique o endereço."
            error is SSLException || cause is SSLException ->
                "Não foi possível abrir conexão segura (TLS) com o servidor."
            error is SocketTimeoutException || cause is SocketTimeoutException ->
                "Servidor não respondeu a tempo. Verifique o endereço e sua internet."
            error is ConnectException || cause is ConnectException ->
                "Servidor indisponível. Verifique o endereço e sua internet."
            message.startsWith("HTTP ") ->
                "Servidor respondeu ${message.removePrefix("HTTP ")}. Verifique se o endereço WebSocket está correto."
            else -> "Não foi possível conectar ao servidor. Verifique o endereço e sua internet."
        }
    }
}
