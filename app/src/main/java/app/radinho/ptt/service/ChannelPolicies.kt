package app.radinho.ptt.service

import app.radinho.ptt.ui.ChannelPhase
import app.radinho.ptt.ui.ChannelUiState
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.Screen

/** Estado publicado pelo serviço em primeiro plano para a Activity/ViewModel. */
data class RadioState(
    /** Sala em foco (a que aparece na tela do canal e recebe o PTT). */
    val channel: ChannelUiState? = null,
    /** Todas as salas ativas simultaneamente. */
    val channels: List<ChannelUiState> = emptyList(),
    val focusedKey: String? = null,
    val endNotice: String? = null,
    val endNoticeId: Long = 0L,
)

/**
 * Política de reconexão automática do modo Internet: backoff curto e limitado a ~10 s.
 * Lógica pura para testar sem Android.
 */
object ReconnectPolicy {
    private val DELAYS_MS = longArrayOf(800L, 1500L, 3000L, 5000L, 5000L, 8000L, 10_000L)

    fun delayForAttempt(attempt: Int): Long = DELAYS_MS[attempt.coerceIn(0, DELAYS_MS.lastIndex)]

    fun isReconnectable(mode: Mode): Boolean = mode == Mode.INTERNET

    const val MAX_DELAY_MS = 10_000L
}

/** Título/texto da notificação persistente do canal (sem Android, testável em JVM). */
object NotificationTexts {
    fun title(channel: ChannelUiState?): String = when (channel?.mode) {
        Mode.AUTO -> "Radinho · Automático"
        Mode.INTERNET -> "Radinho · Canal ${channel.room.orEmpty()}"
        Mode.WIFI -> "Radinho · Wi-Fi local"
        Mode.BLUETOOTH -> "Radinho · Bluetooth"
        null -> "Radinho"
    }

    fun text(channel: ChannelUiState?): String {
        if (channel == null) return "Conectando…"
        if (channel.mode == Mode.AUTO) {
            channel.autoStatus?.let { return it }
            if (channel.transport == null) return AutoPolicy.SEARCHING_TEXT
        }
        val session = channel.session
        return when {
            session.reconnecting -> "Tentando reconectar…"
            session.phase == ChannelPhase.CONNECTING -> "Conectando…"
            session.phase == ChannelPhase.WAITING -> "Aguardando alguém entrar…"
            session.receiving -> channel.remoteSpeakerName?.let { "$it está falando…" } ?: "Recebendo áudio…"
            session.transmitting -> "Transmitindo…"
            else -> {
                val count = session.peers.size
                "Ouvindo · $count participante${if (count == 1) "" else "s"}"
            }
        }
    }
}

/**
 * Decisões de tela compartilhadas entre Activity/ViewModel e serviço:
 * minimizar mantém o canal ativo (não encerra); encerrar só pelo botão/ação explícita.
 */
object ChannelUiPolicy {
    const val BANNER_TITLE = "Canal ativo"

    data class ScreenDecision(val screen: Screen, val minimized: Boolean)

    /** Detalhe do banner da Home: mostra o estado real (inclusive conectando/reconectando). */
    fun bannerDetail(channel: ChannelUiState): String {
        val session = channel.session
        val count = channel.peers.size
        if (channel.mode == Mode.AUTO) {
            channel.autoStatus?.let { return "${channel.shortLabel} · $it" }
            if (channel.transport == null) return "Automático · ${AutoPolicy.SEARCHING_TEXT}"
        }
        return when {
            session.reconnecting -> "${channel.shortLabel} · Tentando reconectar…"
            session.phase == ChannelPhase.CONNECTING -> "${channel.shortLabel} · Conectando…"
            session.phase == ChannelPhase.WAITING -> "${channel.shortLabel} · aguardando alguém entrar…"
            else -> "${channel.shortLabel} · $count participante${if (count == 1) "" else "s"}"
        }
    }

    fun afterRadioState(currentScreen: Screen, minimized: Boolean, channelActive: Boolean): ScreenDecision =
        if (channelActive) {
            when {
                currentScreen == Screen.SETTINGS || currentScreen == Screen.CONTACTS ->
                    ScreenDecision(currentScreen, minimized)
                minimized -> ScreenDecision(Screen.HOME, true)
                else -> ScreenDecision(Screen.CHANNEL, false)
            }
        } else {
            ScreenDecision(
                screen = if (currentScreen == Screen.CHANNEL) Screen.HOME else currentScreen,
                minimized = false,
            )
        }

    fun afterMinimize(): ScreenDecision = ScreenDecision(Screen.HOME, true)

    fun afterReturnToChannel(): ScreenDecision = ScreenDecision(Screen.CHANNEL, false)
}

/** Política de foco de áudio (valores de AudioManager, sem dependência de Android para testes). */
object AudioFocusPolicy {
    const val FOCUS_GAIN = 1
    const val FOCUS_LOSS = -1
    const val FOCUS_LOSS_TRANSIENT = -2

    enum class Action { NONE, SILENCE, RESUME }

    fun actionFor(focusChange: Int): Action = when (focusChange) {
        FOCUS_GAIN -> Action.RESUME
        FOCUS_LOSS, FOCUS_LOSS_TRANSIENT -> Action.SILENCE
        else -> Action.NONE
    }
}
