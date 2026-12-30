package app.radinho.ptt.transport

import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.Messages
import app.radinho.ptt.protocol.ServerMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Espera pelo `welcome` com watchdog que FECHA o transporte ao estourar o prazo.
 * Em streams bloqueantes (TCP/RFCOMM), `withTimeout` sozinho não interrompe `read()`;
 * fechar o socket/transporte desbloqueia a leitura e garante a saída em ~timeoutMs.
 */
object JoinHandshake {
    sealed interface Result {
        data class Welcome(val id: Int) : Result
        data class Fatal(val message: String) : Result
        data class Failed(val message: String, val timedOut: Boolean) : Result
    }

    suspend fun awaitWelcome(
        transport: ClientTransport,
        timeoutMs: Long = Messages.HELLO_TIMEOUT_MS,
        timeoutMessage: String,
        disconnectMessage: String,
        onWelcome: (Int) -> Unit = {},
    ): Result = coroutineScope {
        var timedOut = false
        val watchdog = launch {
            delay(timeoutMs)
            timedOut = true
            runCatching { transport.close() }
        }
        var result: Result? = null
        try {
            while (true) {
                val frame = try {
                    transport.receive()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (frame == null) {
                    result = if (timedOut) {
                        Result.Failed(timeoutMessage, timedOut = true)
                    } else {
                        Result.Failed(disconnectMessage, timedOut = false)
                    }
                    break
                }
                if (AudioPacket.isAudio(frame) || !LocalHub.isJsonFrame(frame)) continue
                when (val msg = Messages.parseServerMessage(frame.toString(Charsets.UTF_8))) {
                    is ServerMessage.Welcome -> {
                        onWelcome(msg.id)
                        result = Result.Welcome(msg.id)
                        break
                    }
                    is ServerMessage.ErrorMsg -> {
                        result = Result.Fatal(Messages.errorMessageFor(msg.code, msg.message))
                        break
                    }
                    else -> Unit // mensagens fora de ordem antes do welcome são ignoradas
                }
            }
        } finally {
            watchdog.cancel()
        }
        result ?: Result.Failed(disconnectMessage, timedOut = false)
    }
}
