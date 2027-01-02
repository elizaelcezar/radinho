package app.radinho.ptt.service

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.radinho.ptt.protocol.Discovery
import app.radinho.ptt.protocol.Validation
import app.radinho.ptt.transport.BluetoothClientTransport
import app.radinho.ptt.transport.BluetoothHostManager
import app.radinho.ptt.transport.ChannelSession
import app.radinho.ptt.transport.LocalHub
import app.radinho.ptt.transport.LoopbackPair
import app.radinho.ptt.transport.RosterPeer
import app.radinho.ptt.transport.SessionConfig
import app.radinho.ptt.transport.TcpClientTransport
import app.radinho.ptt.transport.WebSocketTransport
import app.radinho.ptt.transport.WifiDiscovery
import app.radinho.ptt.transport.WifiHostManager
import app.radinho.ptt.ui.ChannelPhase
import app.radinho.ptt.ui.ChannelUiState
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.SessionState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Controlador do modo Automático (protocolo v1, seção 7). Vive no RadioService (foreground):
 * mantém hosts Wi‑Fi/Bluetooth locais, descoberta periódica, probes Bluetooth e sessão
 * Internet. Quando a Internet está utilizável ela é a sessão ativa (todos na mesma sala
 * do servidor); os transportes locais só entram quando não há Internet (ou sem código).
 *
 * A contagem de clientes do host local vem do roster AUTENTICADO do LocalHub (pós-hello),
 * nunca de conexões TCP/RFCOMM apenas aceitas. Falhas de hosts são recuperadas com backoff.
 */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT é verificado por hasBluetoothPermission()/runCatching
class AutoController(
    context: Context,
    myName: String,
    private val node: String,
    private val code: String?,
    private val serverUrl: String?,
    private val ownerKey: String? = null,
    private val onChannelUpdate: (ChannelUiState) -> Unit,
) {
    private var myName: String = myName
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hub = LocalHub(
        room = code,
        onRosterChanged = { version, roster -> onRosterFromHub(version, roster) },
    )

    // Hosts locais (compartilham o mesmo hub; LoopbackPair só entra quando há cliente autenticado).
    private var wifiHost: WifiHostManager? = null
    private var btHost: BluetoothHostManager? = null
    private var wifiHostFailures = 0
    private var wifiHostRetryAt = 0L
    private var btHostFailures = 0
    private var btHostRetryAt = 0L
    private var hostSession: ChannelSession? = null
    private var hostState: SessionState? = null
    private var hostScope: CoroutineScope? = null

    // Roster autenticado (versão monotônica; callbacks fora de ordem são ignorados).
    private val rosterLock = Any()
    private val rosterOrder = RosterOrder()
    private var latestRoster: List<RosterPeer> = emptyList()
    private val rosterSyncScheduled = AtomicBoolean(false)
    private var wifiClients = 0
    private var btClients = 0

    // Cliente Wi‑Fi local (quando nosso node é maior que o do host descoberto).
    private var wifiClientSession: ChannelSession? = null
    private var wifiClientTarget: Discovery.HostInfo? = null
    private var wifiClientState: SessionState? = null
    private var wifiClientScope: CoroutineScope? = null

    // Cliente Bluetooth local (quando nosso nome de adaptador é maior que o do pareado).
    private var btClientSession: ChannelSession? = null
    private var btClientState: SessionState? = null
    private var btClientScope: CoroutineScope? = null

    // Fallback Internet (somente com código de 6 dígitos + servidor).
    private var internetSession: ChannelSession? = null
    private var internetState: SessionState? = null
    private var internetScope: CoroutineScope? = null
    private var internetAttempt = 0
    private var internetRetryAt = 0L
    private var internetRetryJob: Job? = null

    private var activeTransport: AutoTransport? = null
    private var activeSession: ChannelSession? = null
    private var lastEstablishedTransport: AutoTransport? = null
    private var switchNotice: String? = null
    private var switchNoticeJob: Job? = null
    private var lastPublished: ChannelUiState? = null
    private var started = false
    @Volatile
    private var stopped = false

    /** Estado de mute desejado (perda de foco de áudio): aplicado também em sessões novas. */
    @Volatile
    private var playbackMuted = false

    fun initialChannel(): ChannelUiState = buildChannel()

    fun start() {
        if (started) return
        started = true
        publish(force = true)
        ensureWifiHost()
        ensureBluetoothHost()
        startWifiProbeLoop()
        startBluetoothProbeLoop()
        if (hasInternetFallback()) {
            scope.launch {
                // Local-first: dá uma janela curta para Wi‑Fi/Bluetooth antes do fallback Internet.
                delay(LOCAL_FIRST_WINDOW_MS)
                if (!stopped) ensureInternet()
            }
        }
    }

    fun leave() {
        runCatching { internetSession?.leave() }
        stop()
    }

    /**
     * Exclusão pelo proprietário: envia o comando ao servidor pela sessão Internet ativa
     * ou, se o Automático estiver em Wi‑Fi/Bluetooth local (sem sessão Internet), abre
     * uma conexão breve só para excluir a sala persistida. O canal local é encerrado
     * em seguida pelo RadioService.
     */
    fun deleteRoom() {
        val current = internetSession
        if (current != null) {
            current.deleteRoom()
            return
        }
        if (!hasInternetFallback()) return
        val url = serverUrl ?: return
        val room = code ?: return
        val cs = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var ref: ChannelSession? = null
        var sent = false
        val session = ChannelSession(
            scope = cs,
            transportFactory = { WebSocketTransport(url) },
            config = SessionConfig(Mode.INTERNET, myName, room, ownerKey, Validation.newClientId(), isHost = false, autoReconnect = false),
            context = appContext,
            onState = { st ->
                if (!sent && st.phase != ChannelPhase.CONNECTING) {
                    sent = true
                    ref?.deleteRoom()
                    cs.launch {
                        delay(350L)
                        runCatching { ref?.close() }
                        cs.cancel()
                    }
                }
            },
            onEnded = { _ ->
                runCatching { ref?.close() }
                cs.cancel()
            },
        )
        ref = session
        session.start()
        cs.launch {
            delay(4000L)
            if (!sent) runCatching { ref?.close() }
            cs.cancel()
        }
    }

    fun ping() {
        runCatching { internetSession?.ping() }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        closeWifiClient()
        closeBtClientSilently()
        closeInternet()
        stopHostSession()
        val wifi = wifiHost
        wifiHost = null
        runCatching { wifi?.stop() }
        val bt = btHost
        btHost = null
        runCatching { bt?.stop() }
        switchNoticeJob?.cancel()
        switchNoticeJob = null
        scope.cancel()
    }

    // ---------- Comandos de voz (PTT) / foco ----------

    fun startTalking() {
        activeSession?.startTalking()
    }

    fun stopTalking() {
        // Para a captura em qualquer sessão viva (troca/segundo plano).
        listOfNotNull(wifiClientSession, btClientSession, hostSession, internetSession)
            .forEach { runCatching { it.stopTalking() } }
    }

    fun toggleTalking() {
        activeSession?.toggleTalking()
    }

    fun setPlaybackMuted(muted: Boolean) {
        playbackMuted = muted
        listOfNotNull(wifiClientSession, btClientSession, hostSession, internetSession)
            .forEach { runCatching { it.setPlaybackMuted(muted) } }
    }

    fun updateName(name: String) {
        if (name == myName) return
        myName = name
        listOfNotNull(hostSession, wifiClientSession, btClientSession, internetSession)
            .forEach { runCatching { it.setName(name) } }
        hostState = hostState?.copy(myName = name)
        wifiClientState = wifiClientState?.copy(myName = name)
        btClientState = btClientState?.copy(myName = name)
        internetState = internetState?.copy(myName = name)
        publish(force = true)
    }

    fun setDirectTarget(peerId: Int?) {
        runCatching { activeSession?.setDirectTarget(peerId) }
    }

    // ---------- Hosts locais com recuperação por backoff ----------

    private fun ensureWifiHost() {
        if (stopped || wifiHost != null || internetUsable()) return
        if (SystemClock.elapsedRealtime() < wifiHostRetryAt) return
        var managerRef: WifiHostManager? = null
        val manager = WifiHostManager(
            scope = scope,
            hub = hub,
            displayName = myName,
            context = appContext,
            onFatalError = {
                scope.launch(Dispatchers.Main.immediate) {
                    managerRef?.let { onWifiHostFailed(it) }
                }
            },
            autoNode = node,
            autoRoom = code,
        )
        managerRef = manager
        wifiHost = manager
        scope.launch {
            try {
                manager.start()
                wifiHostFailures = 0
                wifiHostRetryAt = 0L
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onWifiHostFailed(manager)
            }
        }
    }

    private fun onWifiHostFailed(manager: WifiHostManager) {
        if (stopped || wifiHost !== manager) return
        wifiHost = null
        runCatching { manager.stop() }
        wifiHostFailures++
        wifiHostRetryAt = SystemClock.elapsedRealtime() +
            AutoPolicy.hostRetryBackoffMs(wifiHostFailures - 1)
    }

    private fun ensureBluetoothHost() {
        if (stopped || btHost != null || internetUsable()) return
        if (SystemClock.elapsedRealtime() < btHostRetryAt) return
        val adapter = bluetoothAdapter() ?: return
        if (!hasBluetoothPermission() || !runCatching { adapter.isEnabled }.getOrDefault(false)) return
        var managerRef: BluetoothHostManager? = null
        val bt = BluetoothHostManager(
            scope = scope,
            hub = hub,
            adapter = adapter,
            onFatalError = {
                scope.launch(Dispatchers.Main.immediate) {
                    managerRef?.let { onBtHostFailed(it) }
                }
            },
        )
        managerRef = bt
        if (activeTransport == AutoTransport.WIFI) bt.setPaused(true)
        btHost = bt
        scope.launch {
            try {
                bt.start()
                btHostFailures = 0
                btHostRetryAt = 0L
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onBtHostFailed(bt)
            }
        }
    }

    private fun onBtHostFailed(manager: BluetoothHostManager) {
        if (stopped || btHost !== manager) return
        btHost = null
        runCatching { manager.stop() }
        btHostFailures++
        btHostRetryAt = SystemClock.elapsedRealtime() +
            AutoPolicy.hostRetryBackoffMs(btHostFailures - 1)
    }

    // ---------- Roster autenticado (pós-hello) ----------

    private fun onRosterFromHub(version: Long, roster: List<RosterPeer>) {
        // Aceita somente versões estritamente maiores; snapshot antigo nunca sobrescreve o novo.
        val accepted = synchronized(rosterLock) {
            if (!rosterOrder.accept(version)) {
                false
            } else {
                latestRoster = roster
                true
            }
        }
        if (!accepted) return
        if (!rosterSyncScheduled.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Main.immediate) {
            rosterSyncScheduled.set(false)
            val current = synchronized(rosterLock) { latestRoster }
            if (!stopped) applyRoster(current)
        }
    }

    private fun applyRoster(roster: List<RosterPeer>) {
        val w = roster.count { it.tag == "wifi" }
        val b = roster.count { it.tag == "bt" }
        if (w == wifiClients && b == btClients) return
        wifiClients = w
        btClients = b
        onLocalHostCountsChanged()
    }

    private fun onLocalHostCountsChanged() {
        if (stopped) return
        if (internetUsable()) {
            wifiClients = 0
            btClients = 0
            stopHostSession()
            return
        }
        val total = wifiClients + btClients
        if (total > 0 && hostSession == null) {
            // Sempre sobe o host local quando há cliente autenticado, mesmo que exista sessão cliente.
            startHostSession()
        } else if (total == 0 && hostSession != null) {
            stopHostSession()
        }
        updateActive()
    }

    private fun startHostSession() {
        if (hostSession != null || stopped) return
        val pair = LoopbackPair.create()
        val hs = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        hostScope = hs
        hs.launch(Dispatchers.IO) { runCatching { hub.handle(pair.hubLink, tag = "host") } }
        hostState = SessionState(phase = ChannelPhase.CONNECTING, myName = myName)
        var sessionRef: ChannelSession? = null
        val session = ChannelSession(
            scope = hs,
            transportFactory = { pair.clientTransport },
            config = SessionConfig(Mode.WIFI, myName, code, ownerKey, Validation.newClientId(), isHost = true, autoReconnect = false),
            context = appContext,
            onState = { st ->
                if (hostSession === sessionRef) {
                    hostState = st
                    updateActive()
                }
            },
            onEnded = { _ ->
                if (hostSession === sessionRef) {
                    val ended = sessionRef
                    hostSession = null
                    hostState = null
                    hostScope?.cancel()
                    hostScope = null
                    runCatching { ended?.close() }
                    updateActive()
                    // Se ainda houver clientes autenticados, reavalia/recria o host (total==0 não recria).
                    onLocalHostCountsChanged()
                }
            },
        )
        session.setPlaybackMuted(playbackMuted)
        sessionRef = session
        hostSession = session
        session.start()
    }

    private fun stopHostSession() {
        val s = hostSession
        hostSession = null
        hostState = null
        runCatching { s?.close() }
        hostScope?.cancel()
        hostScope = null
    }

    // ---------- Wi‑Fi local automático ----------

    private fun startWifiProbeLoop() {
        scope.launch {
            while (isActive && !stopped) {
                try {
                    if (!internetUsable()) {
                        ensureWifiHost()
                        ensureBluetoothHost()
                        if (!wifiLocalActiveOrConnecting()) {
                            val hosts = withContext(Dispatchers.IO) { WifiDiscovery.discover(appContext, DISCOVERY_TIMEOUT_MS) }
                            if (!stopped && !internetUsable() && !wifiLocalActiveOrConnecting()) {
                                val target = AutoPolicy.shouldActAsWifiClient(node, hosts, code)
                                if (target != null) startWifiClient(target)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // próxima rodada tenta de novo
                }
                delay(DISCOVERY_INTERVAL_MS)
            }
        }
    }

    private fun wifiLocalActiveOrConnecting(): Boolean = wifiClientSession != null || wifiClients > 0

    private fun startWifiClient(target: Discovery.HostInfo) {
        if (wifiClientSession != null && wifiClientTarget?.key == target.key) return
        closeWifiClient()
        val cs = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        wifiClientScope = cs
        wifiClientTarget = target
        wifiClientState = SessionState(phase = ChannelPhase.CONNECTING, myName = myName)
        var sessionRef: ChannelSession? = null
        val session = ChannelSession(
            scope = cs,
            transportFactory = { TcpClientTransport(target.host, target.port) },
            config = SessionConfig(Mode.WIFI, myName, code, ownerKey, Validation.newClientId(), isHost = false, autoReconnect = false),
            context = appContext,
            onState = { st ->
                if (wifiClientSession === sessionRef) {
                    wifiClientState = st
                    updateActive()
                }
            },
            onEnded = { _ ->
                if (wifiClientSession === sessionRef) {
                    val ended = sessionRef
                    wifiClientSession = null
                    wifiClientState = null
                    wifiClientTarget = null
                    wifiClientScope?.cancel()
                    wifiClientScope = null
                    runCatching { ended?.close() }
                    updateActive()
                    onLocalHostCountsChanged()
                }
            },
        )
        session.setPlaybackMuted(playbackMuted)
        sessionRef = session
        wifiClientSession = session
        session.start()
    }

    private fun closeWifiClient() {
        val s = wifiClientSession
        wifiClientSession = null
        wifiClientState = null
        wifiClientTarget = null
        runCatching { s?.close() }
        wifiClientScope?.cancel()
        wifiClientScope = null
    }

    // ---------- Bluetooth automático ----------

    private fun bluetoothAdapter(): BluetoothAdapter? = try {
        appContext.getSystemService(BluetoothManager::class.java)?.adapter
    } catch (_: Exception) {
        null
    }

    private fun hasBluetoothPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun shouldProbeBluetooth(): Boolean {
        if (stopped || internetUsable()) return false
        if (wifiClientSession != null || wifiClients > 0) return false
        if (hostSession != null || btClientSession != null) return false
        if (activeTransport == AutoTransport.WIFI || activeTransport == AutoTransport.BLUETOOTH) return false
        return true
    }

    private fun startBluetoothProbeLoop() {
        scope.launch {
            while (isActive && !stopped) {
                try {
                    ensureBluetoothHost()
                    ensureWifiHost()
                    if (shouldProbeBluetooth()) {
                        val adapter = bluetoothAdapter()
                        if (adapter != null && hasBluetoothPermission() &&
                            runCatching { adapter.isEnabled }.getOrDefault(false)
                        ) {
                            val myAdapterName = runCatching { adapter.name }.getOrNull()
                            if (!myAdapterName.isNullOrBlank()) {
                                val paired = runCatching { adapter.bondedDevices.orEmpty().toList() }
                                    .getOrDefault(emptyList())
                                    .mapNotNull { device ->
                                        val deviceName = runCatching { device.name }.getOrNull()
                                        if (deviceName.isNullOrBlank()) null else device to deviceName
                                    }
                                    .filter { (_, deviceName) ->
                                        AutoPolicy.shouldActAsBluetoothClient(myAdapterName, deviceName)
                                    }
                                    .sortedBy { (_, deviceName) -> deviceName.lowercase() }
                                for ((device, deviceName) in paired) {
                                    if (!isActive || stopped || !shouldProbeBluetooth()) break
                                    if (attemptBluetooth(device, deviceName, adapter)) break
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // próxima rodada tenta de novo
                }
                delay(BT_PROBE_INTERVAL_MS)
            }
        }
    }

    private suspend fun attemptBluetooth(
        device: BluetoothDevice,
        deviceName: String,
        adapter: BluetoothAdapter,
    ): Boolean {
        if (btClientSession != null || stopped) return false
        val cs = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        btClientScope = cs
        btClientState = SessionState(phase = ChannelPhase.CONNECTING, myName = myName)
        val done = CompletableDeferred<Boolean>()
        val guard = AutoAttemptGuard()
        var sessionRef: ChannelSession? = null
        val session = ChannelSession(
            scope = cs,
            transportFactory = { BluetoothClientTransport(device, adapter, BT_CONNECT_TIMEOUT_MS) },
            config = SessionConfig(Mode.BLUETOOTH, myName, code, ownerKey, Validation.newClientId(), isHost = false, autoReconnect = false),
            context = appContext,
            onState = { st ->
                // onState tardio de tentativa já abortada não pode promover a sessão.
                if (btClientSession === sessionRef && guard.canPromote()) {
                    btClientState = st
                    if (st.phase != ChannelPhase.CONNECTING) {
                        if (guard.markEstablished()) {
                            if (!done.isCompleted) done.complete(true)
                            updateActive()
                        }
                    }
                }
            },
            onEnded = { _ ->
                if (btClientSession === sessionRef) {
                    val ended = sessionRef
                    btClientSession = null
                    btClientState = null
                    btClientScope?.cancel()
                    btClientScope = null
                    runCatching { ended?.close() }
                    if (!done.isCompleted) done.complete(false)
                    updateActive()
                    onLocalHostCountsChanged()
                }
            },
        )
        session.setPlaybackMuted(playbackMuted)
        sessionRef = session
        btClientSession = session
        session.start()
        val success = try {
            withTimeoutOrNull(BT_ATTEMPT_TIMEOUT_MS) { done.await() } ?: false
        } catch (e: CancellationException) {
            // Cancelamento externo (ex.: encerrar canal): fecha a sessão e propaga.
            abortBtAttempt(session, guard)
            throw e
        }
        if (success && !guard.isAborted && btClientSession === session) return true
        // Timeout ou sessão já substituída: garante fechamento e recálculo do transporte.
        abortBtAttempt(session, guard)
        return false
    }

    private fun abortBtAttempt(session: ChannelSession, guard: AutoAttemptGuard) {
        val wasEstablished = guard.abort()
        if (btClientSession === session) {
            btClientSession = null
            btClientState = null
            btClientScope?.cancel()
            btClientScope = null
            runCatching { session.close() }
            if (!stopped) {
                updateActive()
                publish()
                onLocalHostCountsChanged()
            }
        } else {
            // Sessão pode ter sido promovida e removida por outro caminho: fecha e recalcula.
            runCatching { session.close() }
            if (!stopped && wasEstablished) {
                updateActive()
                publish()
            }
        }
    }

    private fun closeBtClientSilently() {
        val s = btClientSession
        btClientSession = null
        btClientState = null
        runCatching { s?.close() }
        btClientScope?.cancel()
        btClientScope = null
    }

    // ---------- Fallback Internet ----------

    private fun hasInternetFallback(): Boolean = Validation.isValidRoom(code) && !serverUrl.isNullOrBlank()

    private fun internetUsable(): Boolean {
        val st = internetState ?: return false
        return internetSession != null && st.phase != ChannelPhase.CONNECTING
    }

    private fun ensureInternet(resetBackoff: Boolean = false) {
        if (stopped || !hasInternetFallback()) return
        if (activeTransport == AutoTransport.WIFI || activeTransport == AutoTransport.BLUETOOTH) return
        if (internetSession != null) return
        val now = SystemClock.elapsedRealtime()
        val wait = if (resetBackoff) 0L else internetRetryAt - now
        if (wait > 0) {
            scheduleInternetRetry(wait)
            return
        }
        startInternetSession()
    }

    private fun startInternetSession() {
        val url = serverUrl ?: return
        val room = code ?: return
        if (stopped || internetSession != null) return
        val cs = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        internetScope = cs
        internetState = SessionState(phase = ChannelPhase.CONNECTING, myName = myName)
        var sessionRef: ChannelSession? = null
        val session = ChannelSession(
            scope = cs,
            transportFactory = { WebSocketTransport(url) },
            config = SessionConfig(Mode.INTERNET, myName, room, ownerKey, Validation.newClientId(), isHost = false, autoReconnect = false),
            context = appContext,
            onState = { st ->
                if (internetSession === sessionRef) {
                    internetState = st
                    if (st.phase != ChannelPhase.CONNECTING) {
                        internetAttempt = 0
                        internetRetryAt = 0L
                    }
                    updateActive()
                }
            },
            onEnded = { _ ->
                if (internetSession === sessionRef) {
                    val ended = sessionRef
                    internetSession = null
                    internetState = null
                    internetScope?.cancel()
                    internetScope = null
                    runCatching { ended?.close() }
                    // Falha no Internet não encerra o Automático: continua local e tenta de novo.
                    val delayMs = AutoPolicy.internetBackoffMs(internetAttempt)
                    internetAttempt++
                    internetRetryAt = SystemClock.elapsedRealtime() + delayMs
                    scheduleInternetRetry(delayMs)
                    updateActive()
                }
            },
        )
        session.setPlaybackMuted(playbackMuted)
        sessionRef = session
        internetSession = session
        session.start()
    }

    private fun scheduleInternetRetry(delayMs: Long) {
        internetRetryJob?.cancel()
        internetRetryJob = scope.launch {
            delay(delayMs)
            internetRetryAt = 0L
            ensureInternet()
        }
    }

    private fun closeInternet() {
        internetRetryJob?.cancel()
        internetRetryJob = null
        val s = internetSession
        internetSession = null
        internetState = null
        runCatching { s?.close() }
        internetScope?.cancel()
        internetScope = null
        internetRetryAt = 0L
    }

    // ---------- Seleção e troca de transporte (uma sessão ativa por vez) ----------

    /** Fecha clientes/hosts locais para todos ficarem no servidor enquanto a Internet está ativa. */
    private fun stopLocalTransports() {
        closeWifiClient()
        closeBtClientSilently()
        stopHostSession()
        val wifi = wifiHost
        wifiHost = null
        runCatching { wifi?.stop() }
        val bt = btHost
        btHost = null
        runCatching { bt?.setPaused(false) }
        runCatching { bt?.stop() }
        wifiClients = 0
        btClients = 0
        wifiHostRetryAt = 0L
        btHostRetryAt = 0L
    }

    private fun updateActive() {
        if (stopped) return
        val wifiClientUsable = wifiClientSession != null && wifiClientState != null &&
            wifiClientState?.phase != ChannelPhase.CONNECTING
        val btClientUsable = btClientSession != null && btClientState != null &&
            btClientState?.phase != ChannelPhase.CONNECTING
        val hostUsable = hostSession != null && hostState != null &&
            hostState?.phase != ChannelPhase.CONNECTING && (wifiClients > 0 || btClients > 0)
        val internetUsable = internetSession != null && internetState != null &&
            internetState?.phase != ChannelPhase.CONNECTING

        val hostTransport = when {
            hostUsable && wifiClients > 0 -> AutoTransport.WIFI
            hostUsable && btClients > 0 -> AutoTransport.BLUETOOTH
            else -> null
        }
        val clientTransport = when {
            wifiClientUsable -> AutoTransport.WIFI
            btClientUsable -> AutoTransport.BLUETOOTH
            else -> null
        }

        val selection = AutoPolicy.select(hostTransport, clientTransport, internetUsable)
        val newTransport = selection.transport
        val newSession: ChannelSession? = when {
            newTransport == null -> null
            selection.useHost -> hostSession
            newTransport == AutoTransport.WIFI -> wifiClientSession
            newTransport == AutoTransport.BLUETOOTH -> btClientSession
            else -> internetSession
        }

        if (newTransport == AutoTransport.INTERNET) {
            // Internet é a sessão única: evita ficar preso num grupo local isolado.
            if (wifiClientSession != null || btClientSession != null || hostSession != null ||
                wifiHost != null || btHost != null || wifiClients > 0 || btClients > 0
            ) {
                stopLocalTransports()
            }
        }

        // Host vencedor (offline): fecha sessões cliente para nunca duplicar áudio.
        if (selection.closeClientSessions) {
            closeWifiClient()
            closeBtClientSilently()
        }

        if (newTransport != null) {
            val last = lastEstablishedTransport
            if (last != null && last != newTransport) {
                showSwitchNotice(AutoPolicy.switchNotice(newTransport))
            }
            lastEstablishedTransport = newTransport
        }

        val wasLocal = activeTransport == AutoTransport.WIFI || activeTransport == AutoTransport.BLUETOOTH
        activeTransport = newTransport
        activeSession = newSession

        // Wi‑Fi local tem prioridade: pausa/ignora Bluetooth recebido e fecha Internet.
        val pauseBtHost = newTransport == AutoTransport.WIFI || selection.pauseHostBluetooth
        runCatching { btHost?.setPaused(pauseBtHost) }
        if (selection.closeInternet) closeInternet()

        publish()

        val localNow = newTransport == AutoTransport.WIFI || newTransport == AutoTransport.BLUETOOTH
        if (!localNow) {
            if (wasLocal) {
                // Par local caiu: volta ao próximo disponível e retoma Internet sem esperar backoff.
                internetAttempt = 0
                ensureInternet(resetBackoff = true)
            } else {
                ensureInternet()
            }
        }
    }

    private fun showSwitchNotice(text: String) {
        switchNotice = text
        switchNoticeJob?.cancel()
        switchNoticeJob = scope.launch {
            delay(SWITCH_NOTICE_MS)
            if (switchNotice == text) {
                switchNotice = null
                publish()
            }
        }
    }

    private fun activeSessionState(): SessionState? = when (activeSession) {
        null -> null
        wifiClientSession -> wifiClientState
        btClientSession -> btClientState
        hostSession -> hostState
        internetSession -> internetState
        else -> null
    }

    private fun buildChannel(): ChannelUiState {
        val state = activeSessionState() ?: SessionState(
            phase = ChannelPhase.WAITING,
            myId = 0,
            myName = myName,
            peers = emptyList(),
        )
        return ChannelUiState(
            mode = Mode.AUTO,
            isHost = false,
            room = code,
            session = state,
            autoManaged = true,
            transport = activeTransport?.mode,
            autoStatus = switchNotice,
        )
    }

    private fun publish(force: Boolean = false) {
        if (stopped) return
        val channel = buildChannel()
        if (!force && channel == lastPublished) return
        lastPublished = channel
        onChannelUpdate(channel)
    }

    companion object {
        private const val LOCAL_FIRST_WINDOW_MS = 900L
        private const val DISCOVERY_TIMEOUT_MS = 700L
        private const val DISCOVERY_INTERVAL_MS = 900L
        private const val BT_PROBE_INTERVAL_MS = 4_500L
        private const val BT_CONNECT_TIMEOUT_MS = 2_500L
        private const val BT_ATTEMPT_TIMEOUT_MS = 6_500L
        private const val SWITCH_NOTICE_MS = 1_600L
    }
}
