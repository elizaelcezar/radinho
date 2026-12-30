package app.radinho.ptt

import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.service.AudioFocusPolicy
import app.radinho.ptt.service.ChannelUiPolicy
import app.radinho.ptt.service.NotificationTexts
import app.radinho.ptt.service.ReconnectPolicy
import app.radinho.ptt.ui.ChannelPhase
import app.radinho.ptt.ui.ChannelUiState
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.Screen
import app.radinho.ptt.ui.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServicePolicyTest {
    private fun channel(
        mode: Mode = Mode.INTERNET,
        room: String? = "123456",
        session: SessionState = SessionState(phase = ChannelPhase.ACTIVE),
    ) = ChannelUiState(
        mode = mode,
        room = room,
        session = session.copy(
            myId = 1,
            myName = "Ana",
            peers = if (session.peers.isEmpty() && session.phase == ChannelPhase.ACTIVE) {
                listOf(PeerInfo(1, "Ana"), PeerInfo(2, "Bia"))
            } else session.peers,
        ),
    )

    @Test
    fun reconnectBackoffStartsFastAndCapsAtTenSeconds() {
        assertEquals(800L, ReconnectPolicy.delayForAttempt(0))
        assertEquals(1500L, ReconnectPolicy.delayForAttempt(1))
        assertEquals(3000L, ReconnectPolicy.delayForAttempt(2))
        assertEquals(5000L, ReconnectPolicy.delayForAttempt(3))
        assertEquals(5000L, ReconnectPolicy.delayForAttempt(4))
        assertEquals(8000L, ReconnectPolicy.delayForAttempt(5))
        assertEquals(10_000L, ReconnectPolicy.delayForAttempt(6))
        assertEquals(10_000L, ReconnectPolicy.delayForAttempt(7))
        assertEquals(10_000L, ReconnectPolicy.delayForAttempt(100))
        for (attempt in 0..20) {
            assertTrue(ReconnectPolicy.delayForAttempt(attempt) in 1..ReconnectPolicy.MAX_DELAY_MS)
        }
        assertTrue(ReconnectPolicy.isReconnectable(Mode.INTERNET))
        assertFalse(ReconnectPolicy.isReconnectable(Mode.WIFI))
        assertFalse(ReconnectPolicy.isReconnectable(Mode.BLUETOOTH))
    }

    @Test
    fun notificationTitlesByMode() {
        assertEquals("Radinho · Canal 123456", NotificationTexts.title(channel(Mode.INTERNET, "123456")))
        assertEquals("Radinho · Wi-Fi local", NotificationTexts.title(channel(Mode.WIFI, null)))
        assertEquals("Radinho · Bluetooth", NotificationTexts.title(channel(Mode.BLUETOOTH, null)))
        assertEquals("Radinho", NotificationTexts.title(null))
    }

    @Test
    fun notificationTextsFollowChannelState() {
        assertEquals("Conectando…", NotificationTexts.text(null))
        assertEquals(
            "Conectando…",
            NotificationTexts.text(channel(session = SessionState(phase = ChannelPhase.CONNECTING))),
        )
        assertEquals(
            "Tentando reconectar…",
            NotificationTexts.text(channel(session = SessionState(phase = ChannelPhase.CONNECTING, reconnecting = true))),
        )
        assertEquals(
            "Tentando reconectar…",
            NotificationTexts.text(channel(session = SessionState(phase = ChannelPhase.ACTIVE, reconnecting = true))),
        )
        assertEquals(
            "Aguardando alguém entrar…",
            NotificationTexts.text(
                channel(session = SessionState(phase = ChannelPhase.WAITING, peers = listOf(PeerInfo(1, "Ana"))))
            ),
        )

        val listening = channel(session = SessionState(phase = ChannelPhase.ACTIVE))
        assertEquals("Ouvindo · 2 participantes", NotificationTexts.text(listening))

        val alone = channel(
            session = SessionState(
                phase = ChannelPhase.ACTIVE,
                peers = listOf(PeerInfo(1, "Ana")),
            )
        )
        assertEquals("Ouvindo · 1 participante", NotificationTexts.text(alone))

        val speaking = channel(
            session = SessionState(
                phase = ChannelPhase.ACTIVE,
                receiving = true,
                remoteSpeakerId = 2,
                peers = listOf(PeerInfo(1, "Ana"), PeerInfo(2, "Bia")),
            )
        )
        assertEquals("Bia está falando…", NotificationTexts.text(speaking))

        val unknownSpeaker = channel(
            session = SessionState(
                phase = ChannelPhase.ACTIVE,
                receiving = true,
                remoteSpeakerId = 99,
                peers = listOf(PeerInfo(1, "Ana")),
            )
        )
        assertEquals("Recebendo áudio…", NotificationTexts.text(unknownSpeaker))

        val transmitting = channel(session = SessionState(phase = ChannelPhase.ACTIVE, transmitting = true))
        assertEquals("Transmitindo…", NotificationTexts.text(transmitting))
    }

    @Test
    fun minimizingKeepsChannelAndShowsBannerOnHome() {
        // Minimizar mantém a sessão (canal continua ativo) e volta para a tela inicial com banner.
        val minimized = ChannelUiPolicy.afterMinimize()
        assertEquals(Screen.HOME, minimized.screen)
        assertTrue(minimized.minimized)

        // Enquanto ativo e minimizado, novas mudanças de estado não puxam a tela do canal de volta.
        val whileMinimized = ChannelUiPolicy.afterRadioState(Screen.HOME, true, channelActive = true)
        assertEquals(Screen.HOME, whileMinimized.screen)
        assertTrue(whileMinimized.minimized)

        // App reaberto com canal ativo (minimized=false) mostra o canal automaticamente.
        val reopened = ChannelUiPolicy.afterRadioState(Screen.HOME, false, channelActive = true)
        assertEquals(Screen.CHANNEL, reopened.screen)
        assertFalse(reopened.minimized)

        // Configurações abertas não são interrompidas por atualizações do canal em segundo plano.
        val settings = ChannelUiPolicy.afterRadioState(Screen.SETTINGS, true, channelActive = true)
        assertEquals(Screen.SETTINGS, settings.screen)
        assertTrue(settings.minimized)

        // Voltar ao canal pelo banner.
        val back = ChannelUiPolicy.afterReturnToChannel()
        assertEquals(Screen.CHANNEL, back.screen)
        assertFalse(back.minimized)
    }

    @Test
    fun bannerShowsRealStateInsteadOfZeroParticipants() {
        assertEquals("Canal ativo", ChannelUiPolicy.BANNER_TITLE)
        val connecting = channel(session = SessionState(phase = ChannelPhase.CONNECTING))
        assertEquals("Internet · Canal 123456 · Conectando…", ChannelUiPolicy.bannerDetail(connecting))

        val reconnecting = channel(session = SessionState(phase = ChannelPhase.CONNECTING, reconnecting = true))
        assertEquals("Internet · Canal 123456 · Tentando reconectar…", ChannelUiPolicy.bannerDetail(reconnecting))

        val waiting = channel(
            session = SessionState(phase = ChannelPhase.WAITING, peers = listOf(PeerInfo(1, "Ana")))
        )
        assertEquals("Internet · Canal 123456 · aguardando alguém entrar…", ChannelUiPolicy.bannerDetail(waiting))

        val active = channel()
        assertEquals("Internet · Canal 123456 · 2 participantes", ChannelUiPolicy.bannerDetail(active))

        val wifi = channel(mode = Mode.WIFI, room = null)
        assertEquals("Wi-Fi local · 2 participantes", ChannelUiPolicy.bannerDetail(wifi))
    }

    @Test
    fun tabLabelsIdentifyRoomsAndModes() {
        assertEquals("123456", channel(Mode.INTERNET, "123456").tabLabel)
        assertEquals("Internet", channel(Mode.INTERNET, null).tabLabel)
        assertEquals("Wi-Fi 654321", channel(Mode.AUTO, "654321").copy(transport = Mode.WIFI).tabLabel)
        assertEquals("BT 654321", channel(Mode.AUTO, "654321").copy(transport = Mode.BLUETOOTH).tabLabel)
        assertEquals("Auto", channel(Mode.AUTO, null).tabLabel)
        assertEquals("Wi-Fi", channel(Mode.WIFI, null).tabLabel)
        assertEquals("Bluetooth", channel(Mode.BLUETOOTH, null).tabLabel)
    }

    @Test
    fun audioFocusPolicySilencesOnLossAndRestoresOnGain() {
        assertEquals(AudioFocusPolicy.Action.SILENCE, AudioFocusPolicy.actionFor(AudioFocusPolicy.FOCUS_LOSS))
        assertEquals(AudioFocusPolicy.Action.SILENCE, AudioFocusPolicy.actionFor(AudioFocusPolicy.FOCUS_LOSS_TRANSIENT))
        assertEquals(AudioFocusPolicy.Action.RESUME, AudioFocusPolicy.actionFor(AudioFocusPolicy.FOCUS_GAIN))
        assertEquals(AudioFocusPolicy.Action.NONE, AudioFocusPolicy.actionFor(-3)) // can duck
        assertEquals(AudioFocusPolicy.Action.NONE, AudioFocusPolicy.actionFor(0))
        // Valores coincidem com AudioManager: GAIN=1, LOSS=-1, LOSS_TRANSIENT=-2.
        assertEquals(1, AudioFocusPolicy.FOCUS_GAIN)
        assertEquals(-1, AudioFocusPolicy.FOCUS_LOSS)
        assertEquals(-2, AudioFocusPolicy.FOCUS_LOSS_TRANSIENT)
    }

    @Test
    fun channelEndReturnsHomeAndClearsBanner() {
        val fromChannel = ChannelUiPolicy.afterRadioState(Screen.CHANNEL, false, channelActive = false)
        assertEquals(Screen.HOME, fromChannel.screen)
        assertFalse(fromChannel.minimized)

        val fromHomeBanner = ChannelUiPolicy.afterRadioState(Screen.HOME, true, channelActive = false)
        assertEquals(Screen.HOME, fromHomeBanner.screen)
        assertFalse(fromHomeBanner.minimized)

        val fromSettings = ChannelUiPolicy.afterRadioState(Screen.SETTINGS, false, channelActive = false)
        assertEquals(Screen.SETTINGS, fromSettings.screen)
        assertFalse(fromSettings.minimized)
    }
}
