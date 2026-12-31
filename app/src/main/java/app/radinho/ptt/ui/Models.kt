package app.radinho.ptt.ui

import app.radinho.ptt.data.Contact
import app.radinho.ptt.data.SavedRoom
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.protocol.UpdateRelease

enum class Mode(val title: String, val legend: String) {
    AUTO("Automático", "Melhor sinal"),
    WIFI("Wi-Fi local", "Sinal bom · ~50 m"),
    BLUETOOTH("Bluetooth", "Sinal bom · ~10 m"),
    INTERNET("Internet", "Qualquer distância"),
}

enum class ChannelPhase { CONNECTING, WAITING, ACTIVE }

/** Estado da sessão de canal atualizado só em mudanças (nunca por quadro de áudio). */
data class SessionState(
    val phase: ChannelPhase = ChannelPhase.CONNECTING,
    /** true quando o canal Internet caiu e está tentando reconectar automaticamente. */
    val reconnecting: Boolean = false,
    val myId: Int = 0,
    val myName: String = "",
    val peers: List<PeerInfo> = emptyList(),
    val remoteSpeakerId: Int? = null,
    val receiving: Boolean = false,
    /** true quando o áudio recebido é privado (direto para este aparelho). */
    val receivingDirect: Boolean = false,
    val transmitting: Boolean = false,
    /** Participante escolhido para receber o áudio privado; null = falar com a sala toda. */
    val directTargetId: Int? = null,
    /** Id do proprietário atual da sala (primeiro a entrar; transfere ao sair). */
    val ownerId: Int? = null,
    /** Último participante que falou (nome) e quando começou a falar (epoch ms). */
    val lastSpeakerName: String? = null,
    val lastSpokeAt: Long? = null,
    val notice: String? = null,
) {
    val others: List<PeerInfo> get() = peers.filter { it.id != myId }
    val canTalk: Boolean get() = phase == ChannelPhase.ACTIVE && !receiving && !transmitting
    val directTarget: PeerInfo?
        get() = directTargetId?.let { id -> others.firstOrNull { it.id == id } }
}

data class ChannelUiState(
    /** Identificador estável da sala ativa (para abas e comandos no serviço). */
    val key: String = "",
    val mode: Mode,
    val isHost: Boolean = false,
    val room: String? = null,
    /** Endereço do host Wi-Fi, ex. "192.168.0.10:8989" (para copiar). */
    val hostAddress: String? = null,
    /** Nome do aparelho host no Bluetooth, ou nome do parceiro no cliente. */
    val hostName: String? = null,
    /** Identificação curta do outro lado (modo cliente). */
    val partnerName: String? = null,
    val session: SessionState = SessionState(),
    /** true quando o canal é gerenciado pelo modo Automático. */
    val autoManaged: Boolean = false,
    /** Transporte atualmente ativo no Automático (WIFI, BLUETOOTH ou INTERNET); null = procurando. */
    val transport: Mode? = null,
    /** Aviso transitório do Automático, ex. "Trocando para Wi-Fi local…". */
    val autoStatus: String? = null,
    /** true quando o usuário silenciou esta sala temporariamente na Home. */
    val muted: Boolean = false,
) {
    val peers: List<PeerInfo> get() = session.peers
    val others: List<PeerInfo> get() = session.others
    val remoteSpeakerName: String?
        get() = session.remoteSpeakerId?.let { id -> peers.firstOrNull { it.id == id }?.name }
    /** true quando este aparelho é o proprietário da sala. */
    val isOwner: Boolean
        get() = session.ownerId != null && session.ownerId == session.myId

    /** Nome do participante escolhido para áudio privado (null = sala toda). */
    val directTargetName: String?
        get() = session.directTarget?.name

    /** Rótulo curto da aba da sala. */
    val tabLabel: String
        get() = when (mode) {
            Mode.INTERNET -> room?.takeIf { it.length == 6 } ?: "Internet"
            Mode.AUTO -> {
                val r = room?.let { " $it" }.orEmpty()
                when (transport) {
                    Mode.WIFI -> "Wi-Fi$r"
                    Mode.BLUETOOTH -> "BT$r"
                    Mode.INTERNET -> "Internet$r"
                    else -> "Auto$r"
                }
            }
            Mode.WIFI -> "Wi-Fi"
            Mode.BLUETOOTH -> "Bluetooth"
        }

    /** Resumo curto para banner/notificação, ex. "Internet · Canal 123456". */
    val shortLabel: String
        get() = when (mode) {
            Mode.AUTO -> when (transport) {
                Mode.WIFI -> "Automático · Wi-Fi local"
                Mode.BLUETOOTH -> "Automático · Bluetooth"
                Mode.INTERNET -> "Automático · Internet"
                else -> "Automático"
            }
            Mode.INTERNET -> "Internet · Canal ${room.orEmpty()}"
            Mode.WIFI -> "Wi-Fi local"
            Mode.BLUETOOTH -> "Bluetooth"
        }
}

data class DiscoveryUi(
    val searching: Boolean = false,
    val hosts: List<app.radinho.ptt.protocol.Discovery.HostInfo> = emptyList(),
    val error: String? = null,
)

data class PairedDevice(val address: String, val name: String)

/** Estado da verificação/baixar de nova versão do APK. */
data class UpdateUi(
    val checking: Boolean = false,
    val latest: UpdateRelease? = null,
    val upToDate: Boolean? = null,
    val downloading: Boolean = false,
    val progress: Int = 0,
    val error: String? = null,
)

/** Estado do botão "Testar conexão" do servidor de internet. */
data class ServerTestUi(
    val testing: Boolean = false,
    val ok: Boolean? = null,
    val message: String? = null,
)

enum class Screen { HOME, CHANNEL, SETTINGS, CONTACTS }

data class UiState(
    val screen: Screen = Screen.HOME,
    val mode: Mode = Mode.AUTO,
    val name: String = "",
    val serverUrl: String = "",
    val tapToTalk: Boolean = false,
    val uiSounds: Boolean = true,
    /** Já falou ao menos uma vez: esconde textos instrutivos do PTT. */
    val pttHintSeen: Boolean = false,
    val roomInput: String = "",
    /** Salas criadas/entradas pelo usuário (código + modo de criação), persistentes no aparelho. */
    val savedRooms: List<SavedRoom> = emptyList(),
    val channel: ChannelUiState? = null,
    /** Todas as salas ativas simultaneamente (em foco e em segundo plano). */
    val channels: List<ChannelUiState> = emptyList(),
    /** Conexão de internet disponível no aparelho (define o modo padrão). */
    val online: Boolean = true,
    /** Canal ativo minimizado: tela inicial mostra o banner "Canal ativo em segundo plano". */
    val minimized: Boolean = false,
    val discovery: DiscoveryUi = DiscoveryUi(),
    val pairedDevices: List<PairedDevice> = emptyList(),
    val pairedDevicesLoaded: Boolean = false,
    val pairedDevicesError: String? = null,
    val serverError: String? = null,
    val serverTest: ServerTestUi = ServerTestUi(),
    val update: UpdateUi = UpdateUi(),
    /** Pessoas já vistas em canais, persistidas localmente. */
    val contacts: List<Contact> = emptyList(),
)


/** Horário curto (HH:mm) de São Paulo/BR do último turno de fala. */
fun formatSpokeTime(epochMs: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.forLanguageTag("pt-BR")).apply {
        timeZone = java.util.TimeZone.getTimeZone("America/Sao_Paulo")
    }.format(java.util.Date(epochMs))

/** Texto pronto do último a falar, ex. "Elizael às 14:32". */
val ChannelUiState.lastSpokeText: String?
    get() {
        val name = session.lastSpeakerName ?: return null
        val at = session.lastSpokeAt ?: return null
        return "$name às ${formatSpokeTime(at)}"
    }
