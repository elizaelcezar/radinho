package app.radinho.ptt.transport

import app.radinho.ptt.ui.Mode
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Traduz falhas de rede em mensagens amigáveis em pt-BR, conforme o modo. */
object NetworkErrors {
    fun describeConnectError(error: Throwable, mode: Mode): String {
        val cause = error.cause
        val root = when {
            error is UnknownHostException || cause is UnknownHostException -> "dns"
            error is SSLException || cause is SSLException -> "tls"
            else -> null
        }
        return when (mode) {
            Mode.INTERNET -> when {
                root == "dns" -> "Sem conexão com a internet. Verifique os dados móveis ou o Wi-Fi."
                root == "tls" -> "Não foi possível abrir uma conexão segura com o servidor."
                error is SocketTimeoutException || cause is SocketTimeoutException ->
                    "Servidor indisponível no momento. Tente novamente."
                error is ConnectException || cause is ConnectException ->
                    "Servidor indisponível. Verifique sua internet e o endereço configurado."
                error is NoRouteToHostException -> "Sem conexão com a internet."
                error is IOException && error.message?.contains("HTTP") == true ->
                    "Servidor não encontrado. Verifique o endereço configurado."
                error is IOException && error.message?.contains("inválido") == true ->
                    "Endereço do servidor inválido. Verifique as configurações."
                else -> "Não foi possível conectar ao servidor. Verifique sua internet e tente novamente."
            }
            Mode.WIFI -> "Não foi possível conectar. Verifique se os dois celulares estão na mesma rede e se o canal está aberto."
            Mode.BLUETOOTH -> "Não foi possível conectar ao aparelho. Verifique se ele está por perto, pareado e com o canal aberto."
            Mode.AUTO -> "Não foi possível conectar. Tentando outra forma de conexão."
        }
    }

    fun describeDisconnect(mode: Mode): String = when (mode) {
        Mode.INTERNET -> "Conexão com o servidor perdida."
        Mode.WIFI -> "A conexão com o outro celular foi encerrada."
        Mode.BLUETOOTH -> "A conexão com o outro celular foi encerrada."
        Mode.AUTO -> "A conexão foi encerrada."
    }

    fun describeHandshakeTimeout(mode: Mode): String = when (mode) {
        Mode.INTERNET -> "O servidor não respondeu. Tente novamente."
        Mode.AUTO -> "O outro celular não respondeu."
        else -> "O outro celular não respondeu. Tente novamente."
    }
}
