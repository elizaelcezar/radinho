package app.radinho.ptt.service

import app.radinho.ptt.protocol.Discovery
import app.radinho.ptt.protocol.Validation
import app.radinho.ptt.ui.Mode
import kotlin.random.Random

/** Transportes possíveis no modo Automático, em ordem de prioridade (Wi‑Fi > Bluetooth > Internet). */
enum class AutoTransport(val mode: Mode, val label: String) {
    WIFI(Mode.WIFI, "Wi-Fi local"),
    BLUETOOTH(Mode.BLUETOOTH, "Bluetooth"),
    INTERNET(Mode.INTERNET, "Internet"),
}

/** Regras puras do modo Automático (protocolo v1, seção 7) — testáveis em JVM. */
object AutoPolicy {
    val priority: List<AutoTransport> = listOf(
        AutoTransport.WIFI,
        AutoTransport.BLUETOOTH,
        AutoTransport.INTERNET,
    )

    private val NODE_REGEX = Regex("^[0-9a-f]{8}$")
    private val INTERNET_DELAYS_MS = longArrayOf(3000L, 5000L, 10_000L)

    fun bestTransport(available: Set<AutoTransport>): AutoTransport? =
        priority.firstOrNull { it in available }

    /** Só troca para um transporte de prioridade maior (ou quando não há transporte ativo). */
    fun canSwitch(current: AutoTransport?, target: AutoTransport): Boolean =
        current != target && (current == null || priority.indexOf(target) < priority.indexOf(current))

    fun switchNotice(target: AutoTransport): String = "Trocando para ${target.label}…"

    fun parseNode(raw: String?): String? =
        raw?.trim()?.lowercase()?.takeIf { NODE_REGEX.matches(it) }

    fun generateNode(random: Random = Random.Default): String = buildString {
        repeat(8) { append("0123456789abcdef"[random.nextInt(16)]) }
    }

    /**
     * Wi‑Fi local automático: só o aparelho de node MAIOR conecta ao host de MENOR node
     * entre os hosts automáticos descobertos NA MESMA SALA (mesmo código, ou ambos sem
     * código). Retorna null se não há host elegível.
     */
    fun shouldActAsWifiClient(
        myNode: String,
        hosts: List<Discovery.HostInfo>,
        room: String? = null,
    ): Discovery.HostInfo? {
        val mine = parseNode(myNode) ?: return null
        val expectedRoom = room?.takeIf { Validation.isValidRoom(it) }
        return hosts.asSequence()
            .filter { it.auto && it.room == expectedRoom }
            .mapNotNull { host -> host.node?.let { raw -> parseNode(raw)?.let { node -> host to node } } }
            .filter { (_, node) -> node < mine }
            .minByOrNull { (_, node) -> node }
            ?.first
    }

    /** Bluetooth automático: nome do adaptador maior conecta aos pareados de nome menor. */
    fun shouldActAsBluetoothClient(myAdapterName: String, pairedName: String?): Boolean =
        !pairedName.isNullOrBlank() &&
            myAdapterName.isNotBlank() &&
            pairedName.lowercase() < myAdapterName.lowercase()

    fun bluetoothCandidates(myAdapterName: String, pairedNames: List<String>): List<String> =
        pairedNames.filter { shouldActAsBluetoothClient(myAdapterName, it) }
            .sortedBy { it.lowercase() }

    /** Backoff do fallback Internet no Automático: 3 s → 5 s → 10 s (depois 10 s). */
    fun internetBackoffMs(attempt: Int): Long =
        INTERNET_DELAYS_MS[attempt.coerceIn(0, INTERNET_DELAYS_MS.lastIndex)]

    /** Backoff de recuperação de hosts locais que falharam: 2 s → 5 s → 10 s. */
    fun hostRetryBackoffMs(attempt: Int): Long =
        HOST_RETRY_DELAYS_MS[attempt.coerceIn(0, HOST_RETRY_DELAYS_MS.lastIndex)]

    private val HOST_RETRY_DELAYS_MS = longArrayOf(2000L, 5000L, 10_000L)

    data class Selection(
        val transport: AutoTransport?,
        val useHost: Boolean,
        val closeClientSessions: Boolean,
        val pauseHostBluetooth: Boolean,
    ) {
        val closeInternet: Boolean get() = transport != null && transport != AutoTransport.INTERNET
    }

    /**
     * Escolhe UMA sessão ativa entre host local, cliente local e Internet.
     * - Com Internet utilizável, Internet SEMPRE vence: todos os participantes da sala
     *   ficam no mesmo servidor e ninguém fica isolado em um grupo Wi‑Fi/Bluetooth local.
     * - Sem Internet: host e cliente locais são comparados por prioridade; em empate
     *   vence o host (fecha clientes); cliente estritamente melhor mantém o cliente e
     *   manda pausar o host Bluetooth.
     */
    fun select(host: AutoTransport?, client: AutoTransport?, internetUsable: Boolean): Selection {
        if (internetUsable) {
            return Selection(
                transport = AutoTransport.INTERNET,
                useHost = false,
                closeClientSessions = false,
                pauseHostBluetooth = false,
            )
        }
        if (host != null && (client == null || priority.indexOf(host) <= priority.indexOf(client))) {
            return Selection(
                transport = host,
                useHost = true,
                closeClientSessions = client != null,
                pauseHostBluetooth = false,
            )
        }
        if (client != null) {
            return Selection(
                transport = client,
                useHost = false,
                closeClientSessions = false,
                pauseHostBluetooth = host == AutoTransport.BLUETOOTH,
            )
        }
        return Selection(
            transport = if (internetUsable) AutoTransport.INTERNET else null,
            useHost = false,
            closeClientSessions = false,
            pauseHostBluetooth = false,
        )
    }

    const val SEARCHING_TEXT = "Procurando alguém por perto…"
    const val SEARCHING_SUBTITLE = "Wi-Fi ou Bluetooth"
}

/**
 * Guarda de tentativa Bluetooth (timeout × promoção tardia): depois de abortada, um
 * onState atrasado não pode mais promover a sessão. Puro para testar em JVM.
 */
class AutoAttemptGuard {
    private var aborted = false
    private var established = false

    val isAborted: Boolean get() = synchronized(this) { aborted }

    fun canPromote(): Boolean = synchronized(this) { !aborted }

    /** Retorna true só na primeira promoção aceita; false se já estava estabelecida ou abortada. */
    fun markEstablished(): Boolean = synchronized(this) {
        if (aborted || established) return false
        established = true
        true
    }

    /** Aborta a tentativa; retorna true se ela já tinha sido estabelecida (precisa recalcular). */
    fun abort(): Boolean = synchronized(this) {
        aborted = true
        established
    }
}

/**
 * Ordena snapshots de roster por versão monotônica: aceita apenas versões estritamente
 * maiores que a última aceita (callbacks concorrentes podem chegar fora de ordem).
 */
class RosterOrder {
    private var latestVersion = Long.MIN_VALUE

    @Synchronized
    fun accept(version: Long): Boolean {
        if (version <= latestVersion) return false
        latestVersion = version
        return true
    }

    @Synchronized
    fun lastVersion(): Long = latestVersion
}
