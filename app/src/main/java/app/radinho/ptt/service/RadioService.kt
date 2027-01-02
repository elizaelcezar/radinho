package app.radinho.ptt.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.radinho.ptt.BuildConfig
import app.radinho.ptt.MainActivity
import app.radinho.ptt.R
import app.radinho.ptt.data.Prefs
import app.radinho.ptt.data.RelayConfig
import app.radinho.ptt.data.SavedRoom
import app.radinho.ptt.protocol.Discovery
import app.radinho.ptt.protocol.ServerUrl
import app.radinho.ptt.protocol.Validation
import app.radinho.ptt.transport.BluetoothClientTransport
import app.radinho.ptt.transport.BluetoothHostManager
import app.radinho.ptt.transport.ChannelSession
import app.radinho.ptt.transport.ClientTransport
import app.radinho.ptt.transport.LocalHub
import app.radinho.ptt.transport.LoopbackPair
import app.radinho.ptt.transport.SessionConfig
import app.radinho.ptt.transport.TcpClientTransport
import app.radinho.ptt.transport.WebSocketTransport
import app.radinho.ptt.transport.WifiHostManager
import app.radinho.ptt.ui.ChannelPhase
import app.radinho.ptt.ui.ChannelUiState
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/**
 * Serviço em primeiro plano dono de uma ou mais salas ativas simultaneamente
 * (transporte, hub local, captura/reprodução e estado). A Activity observa [state],
 * escolhe a sala em foco (abas) e envia comandos; as demais salas continuam
 * conectadas e recebendo em segundo plano, com o áudio silenciado até ficarem em foco.
 */
class RadioService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(RadioState())
    val state: StateFlow<RadioState> = _state.asStateFlow()

    private class Slot(
        val key: String,
        val scope: CoroutineScope,
        var info: ChannelUiState,
    ) {
        var session: ChannelSession? = null
        var autoController: AutoController? = null
        var wifiHost: WifiHostManager? = null
        var btHost: BluetoothHostManager? = null
    }

    private val slots = LinkedHashMap<String, Slot>()
    private val mutedKeys = HashSet<String>()
    private var focusedKey: String? = null
    private var audioSilenced = false

    private var wakeLock: PowerManager.WakeLock? = null
    private var keepAliveJob: kotlinx.coroutines.Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var focusRetryJob: kotlinx.coroutines.Job? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (AudioFocusPolicy.actionFor(change)) {
            AudioFocusPolicy.Action.SILENCE -> {
                audioSilenced = true
                stopTalking()
                applyPlaybackMutes()
                // Perda permanente (outro app tomou o foco): tenta retomar sozinho.
                // Perda transitória (ligação) espera o GAIN; ações do usuário recuperam.
                if (change == AudioFocusPolicy.FOCUS_LOSS) scheduleFocusRecovery(1200L)
            }
            AudioFocusPolicy.Action.RESUME -> {
                focusRetryJob?.cancel()
                focusRetryJob = null
                audioSilenced = false
                applyPlaybackMutes()
            }
            AudioFocusPolicy.Action.NONE -> Unit
        }
    }

    private var inForeground = false
    private var lastNotificationTitle: String? = null
    private var lastNotificationText: String? = null
    private var noticeCounter = 0L
    private var pendingTalkKey: String? = null
    private var lastSpeakingSignature: String? = null
    @Volatile
    private var destroyed = false

    inner class LocalBinder : Binder() {
        fun radioState(): StateFlow<RadioState> = _state
        fun startTalking() = this@RadioService.startTalking()
        fun stopTalking() = this@RadioService.stopTalking()
        fun toggleTalking() = this@RadioService.toggleTalking()
        fun setDirectTarget(peerId: Int?) = this@RadioService.setDirectTarget(peerId)
        fun updateName(name: String) = this@RadioService.updateName(name)
        fun kickPeer(peerId: Int) = this@RadioService.kickPeer(peerId)
        fun blockPeer(peerId: Int) = this@RadioService.blockPeer(peerId)
        fun deleteRoom(key: String? = null) = this@RadioService.deleteRoom(key)
        fun leaveChannel(key: String? = null) = this@RadioService.leaveChannel(key)
        fun selectChannel(key: String?) = this@RadioService.selectChannel(key)
        fun setRoomMuted(key: String, muted: Boolean) = this@RadioService.setRoomMuted(key, muted)
    }

    private val binder = LocalBinder()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                promoteToForeground(focusedSlot()?.info)
                val kind = intent.getStringExtra(EXTRA_KIND)
                if (kind == null) {
                    failStartWithNotice("Não foi possível abrir o canal.")
                } else {
                    startChannel(kind, intent)
                }
            }
            ACTION_LEAVE -> leaveChannel(intent.getStringExtra(EXTRA_CHANNEL_KEY))
            ACTION_TOGGLE_TALK -> toggleTalkFromNotification(intent.getStringExtra(EXTRA_CHANNEL_KEY))
            else -> {
                if (slots.isEmpty()) restorePersistedActiveChannels()
                if (slots.isEmpty()) stopSelfSafely()
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        destroyed = true
        cancelSpeakingNotification()
        val all = slots.values.toList()
        slots.clear()
        all.forEach { cleanupSlot(it) }
        focusedKey = null
        releaseRuntimeResources()
        if (inForeground) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            inForeground = false
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun focusedSlot(): Slot? = focusedKey?.let { slots[it] } ?: slots.values.lastOrNull()

    /** Persiste no aparelho somente os canais Internet/Automático realmente ativos. */
    private fun persistActiveChannels() {
        val active = slots.values.mapNotNull { slot ->
            val info = slot.info
            val room = info.room?.takeIf { Validation.isValidRoom(it) } ?: return@mapNotNull null
            when (info.mode) {
                Mode.AUTO -> SavedRoom(room, Mode.AUTO)
                Mode.INTERNET -> SavedRoom(room, Mode.INTERNET)
                else -> null
            }
        }.distinctBy { it.code }
        val prefs = Prefs(applicationContext)
        if (prefs.activeChannels != active) prefs.activeChannels = active
    }

    /** Reinicia os canais ativos após o sistema recriar o serviço (START_STICKY nulo). */
    private fun restorePersistedActiveChannels() {
        val prefs = Prefs(applicationContext)
        val rooms = prefs.activeChannels
        if (rooms.isEmpty()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val name = Validation.sanitizeName(prefs.name, Validation.MAX_NAME_LENGTH, "")
        if (name.isBlank()) return
        val serverUrl = ServerUrl.check(RelayConfig.effectiveServer(prefs), BuildConfig.DEBUG).url
        for (saved in rooms) {
            val room = saved.code
            val kind = if (saved.mode == Mode.AUTO) KIND_AUTO else KIND_INTERNET
            val key = if (saved.mode == Mode.AUTO) "auto:$room" else "internet:$room"
            if (slots.containsKey(key)) continue
            val intent = Intent(this, RadioService::class.java)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_ROOM, room)
                .putExtra(EXTRA_OWNER_KEY, prefs.ensureOwnerKey(room))
            if (kind == KIND_INTERNET) {
                if (serverUrl == null) continue
                intent.putExtra(EXTRA_URL, serverUrl)
            } else if (serverUrl != null) {
                intent.putExtra(EXTRA_URL, serverUrl)
            }
            startChannel(kind, intent)
        }
    }

    // ---------- Comandos para a Activity ----------

    fun startTalking() {
        val slot = focusedSlot() ?: return
        recoverAudioFocusIfSilenced()
        slot.session?.startTalking() ?: slot.autoController?.startTalking()
    }

    fun stopTalking() {
        slots.values.forEach { slot ->
            runCatching { slot.session?.stopTalking() }
            runCatching { slot.autoController?.stopTalking() }
        }
    }

    fun toggleTalking() {
        val slot = focusedSlot() ?: return
        slot.session?.toggleTalking() ?: slot.autoController?.toggleTalking()
    }

    fun updateName(name: String) {
        val clean = Validation.sanitizeName(name, Validation.MAX_NAME_LENGTH, "")
        if (clean.isBlank()) return
        slots.values.forEach { slot ->
            runCatching { slot.session?.setName(clean) }
            runCatching { slot.autoController?.updateName(clean) }
            val st = slot.info.session
            slot.info = slot.info.copy(
                session = st.copy(
                    myName = clean,
                    peers = st.peers.map { if (it.id == st.myId) it.copy(name = clean) else it },
                )
            )
        }
        publishState()
    }

    fun setDirectTarget(peerId: Int?) {
        val slot = focusedSlot() ?: return
        slot.session?.setDirectTarget(peerId) ?: slot.autoController?.setDirectTarget(peerId)
    }

    fun kickPeer(peerId: Int) {
        focusedSlot()?.session?.kickPeer(peerId)
    }

    fun blockPeer(peerId: Int) {
        focusedSlot()?.session?.blockPeer(peerId)
    }

    fun deleteRoom(key: String? = null) {
        val slot = key?.let { slots[it] } ?: focusedSlot() ?: return
        runCatching { slot.session?.deleteRoom() }
        runCatching { slot.autoController?.deleteRoom() }
        endSlotLocally(slot.key)
    }

    fun selectChannel(key: String?) {
        val slot = key?.let { slots[it] } ?: return
        recoverAudioFocusIfSilenced()
        // Ao entrar na sala, o silenciamento temporário é desfeito.
        mutedKeys.remove(slot.key)
        if (slot.info.muted) slot.info = slot.info.copy(muted = false)
        if (focusedKey == slot.key) {
            applyPlaybackMutes()
            publishState()
            return
        }
        stopTalking()
        focusedKey = slot.key
        applyPlaybackMutes()
        publishState()
    }

    fun setRoomMuted(key: String, muted: Boolean) {
        val slot = slots[key] ?: return
        if (muted) mutedKeys.add(key) else mutedKeys.remove(key)
        slot.info = slot.info.copy(muted = muted)
        if (muted && focusedKey == key) stopTalking()
        applyPlaybackMutes()
        publishState()
    }

    fun leaveChannel(key: String? = null) {
        val target = key ?: focusedKey ?: return
        val slot = slots[target] ?: return
        runCatching { slot.session?.leave() }
        runCatching { slot.autoController?.leave() }
        endSlotLocally(target)
    }

    /** Remove a sala do serviço e atualiza o estado (sem enviar leave ao servidor). */
    private fun endSlotLocally(target: String) {
        val slot = slots.remove(target) ?: return
        mutedKeys.remove(target)
        cleanupSlot(slot)
        persistActiveChannels()
        if (slots.isEmpty()) {
            focusedKey = null
            releaseRuntimeResources()
            stopForegroundAndSelf()
            _state.value = RadioState()
            return
        }
        if (focusedKey == target) focusedKey = slots.keys.last()
        applyPlaybackMutes()
        publishState()
    }

    /** Ação do botão "Responder/Parar" da notificação flutuante, sem abrir o app. */
    private fun toggleTalkFromNotification(key: String?) {
        val slot = key?.let { slots[it] } ?: focusedSlot() ?: return
        selectChannel(slot.key)
        val st = slot.info.session
        when {
            st.transmitting -> {
                pendingTalkKey = null
                slot.session?.stopTalking() ?: slot.autoController?.stopTalking()
            }
            pendingTalkKey == slot.key -> pendingTalkKey = null
            st.phase == ChannelPhase.ACTIVE && !st.receiving && !st.reconnecting -> {
                pendingTalkKey = null
                serviceScope.launch {
                    slot.session?.startTalking() ?: slot.autoController?.startTalking()
                    publishState()
                }
            }
            st.receiving -> pendingTalkKey = slot.key
            else -> {
                pendingTalkKey = null
                serviceScope.launch {
                    slot.session?.startTalking() ?: slot.autoController?.startTalking()
                    publishState()
                }
            }
        }
        publishState()
    }

    private fun applyPlaybackMutes() {
        slots.values.forEach { slot ->
            val muted = audioSilenced || slot.key != focusedKey || slot.key in mutedKeys
            runCatching { slot.session?.setPlaybackMuted(muted) }
            runCatching { slot.autoController?.setPlaybackMuted(muted) }
        }
    }

    // ---------- Abertura de canais (adiciona sala, não encerra as demais) ----------

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun focusExisting(key: String): Boolean {
        val slot = slots[key] ?: return false
        mutedKeys.remove(key)
        if (slot.info.muted) slot.info = slot.info.copy(muted = false)
        if (focusedKey != key) {
            stopTalking()
            focusedKey = key
            applyPlaybackMutes()
            publishState(clearNotice = true)
        } else {
            applyPlaybackMutes()
            publishState()
        }
        return true
    }

    private fun createSlot(key: String, scope: CoroutineScope, initial: ChannelUiState): Slot {
        val first = slots.isEmpty()
        val slot = Slot(key, scope, initial.copy(key = key))
        stopTalking()
        slots[key] = slot
        focusedKey = key
        if (first) acquireRuntimeResources()
        _state.update { it.copy(endNotice = null) }
        return slot
    }

    private fun showNewSlot(slot: Slot) {
        val focused = slot.info
        _state.update {
            it.copy(
                channel = focused,
                channels = slots.values.map { s -> s.info },
                focusedKey = focusedKey,
                endNotice = null,
            )
        }
        if (!inForeground) promoteToForeground(focused) else forceUpdateNotification(focused)
        applyPlaybackMutes()
        persistActiveChannels()
    }

    private fun startChannel(kind: String, intent: Intent) {
        val name = Validation.sanitizeName(intent.getStringExtra(EXTRA_NAME), Validation.MAX_NAME_LENGTH, "Meu celular")
        val ownerKey = intent.getStringExtra(EXTRA_OWNER_KEY)?.takeIf { it.length in 8..64 }
        val scope = newScope()
        when (kind) {
            KIND_AUTO -> {
                val code = intent.getStringExtra(EXTRA_ROOM)?.takeIf { Validation.isValidRoom(it) }
                val url = ServerUrl.check(intent.getStringExtra(EXTRA_URL), BuildConfig.DEBUG).url
                val key = "auto:${code ?: "open"}"
                if (focusExisting(key)) return
                val initial = ChannelUiState(
                    mode = Mode.AUTO,
                    room = code,
                    session = SessionState(myName = name),
                    key = key,
                    autoManaged = true,
                )
                val slot = createSlot(key, scope, initial)
                val node = Prefs(applicationContext).node
                val controller = AutoController(
                    context = applicationContext,
                    myName = name,
                    node = node,
                    code = code,
                    serverUrl = url,
                    ownerKey = ownerKey,
                    onChannelUpdate = { ch -> onSlotAutoChannel(slot, ch) },
                )
                slot.autoController = controller
                slot.info = controller.initialChannel().copy(key = key)
                showNewSlot(slot)
                controller.start()
            }

            KIND_INTERNET -> {
                val room = intent.getStringExtra(EXTRA_ROOM)
                val url = ServerUrl.normalize(intent.getStringExtra(EXTRA_URL))
                if (!Validation.isValidRoom(room) || url == null) {
                    failStartWithNotice("Não foi possível abrir o canal.")
                    return
                }
                val key = "internet:$room"
                if (focusExisting(key)) return
                val info = ChannelUiState(mode = Mode.INTERNET, isHost = false, room = room, key = key)
                val config = SessionConfig(Mode.INTERNET, name, room, ownerKey, Validation.newClientId(), isHost = false)
                val slot = createSlot(key, scope, info)
                attachSession(slot, info, config) { WebSocketTransport(url) }
            }

            KIND_WIFI_HOST -> {
                val key = "wifi-host"
                if (focusExisting(key)) return
                val initial = ChannelUiState(mode = Mode.WIFI, isHost = true, key = key)
                val slot = createSlot(key, scope, initial)
                val hub = LocalHub()
                val pair = LoopbackPair.create()
                scope.launch(Dispatchers.IO) { runCatching { hub.handle(pair.hubLink) } }
                val manager = WifiHostManager(
                    scope = scope,
                    hub = hub,
                    displayName = name,
                    context = applicationContext,
                    onFatalError = { message ->
                        scope.launch(Dispatchers.Main.immediate) {
                            if (slots[key] === slot) onSlotEnded(slot, message)
                        }
                    },
                )
                slot.wifiHost = manager
                val config = SessionConfig(Mode.WIFI, name, null, null, Validation.newClientId(), isHost = true)
                attachSession(slot, initial, config) { pair.clientTransport }
                scope.launch {
                    try {
                        val started = manager.start()
                        if (slots[key] === slot) {
                            val address = started.ip?.let { "$it:${started.port}" } ?: "porta ${started.port}"
                            updateSlotInfo(slot) { ch ->
                                if (ch.isHost && ch.mode == Mode.WIFI) ch.copy(hostAddress = address) else ch
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (slots[key] === slot) onSlotEnded(slot, e.message ?: "Não foi possível abrir o canal Wi-Fi.")
                    }
                }
            }

            KIND_WIFI_CLIENT -> {
                val host = intent.getStringExtra(EXTRA_HOST)
                val port = intent.getIntExtra(EXTRA_PORT, Discovery.DEFAULT_TCP_PORT)
                val display = intent.getStringExtra(EXTRA_DISPLAY_NAME)
                if (host.isNullOrBlank() || port !in 1..65535) {
                    failStartWithNotice("Endereço do canal inválido.")
                    return
                }
                val key = "wifi-client:$host:$port"
                if (focusExisting(key)) return
                val label = display?.takeIf { it.isNotBlank() }?.let { "$it · $host:$port" } ?: "$host:$port"
                val info = ChannelUiState(mode = Mode.WIFI, isHost = false, partnerName = label, key = key)
                val config = SessionConfig(Mode.WIFI, name, null, null, Validation.newClientId(), isHost = false)
                val slot = createSlot(key, scope, info)
                attachSession(slot, info, config) { TcpClientTransport(host, port) }
            }

            KIND_BT_HOST -> {
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null) {
                    failStartWithNotice("Este aparelho não tem Bluetooth.")
                    return
                }
                val key = "bt-host"
                if (focusExisting(key)) return
                val hub = LocalHub()
                val pair = LoopbackPair.create()
                scope.launch(Dispatchers.IO) { runCatching { hub.handle(pair.hubLink) } }
                val manager = BluetoothHostManager(
                    scope = scope,
                    hub = hub,
                    adapter = adapter,
                    onFatalError = { message ->
                        scope.launch(Dispatchers.Main.immediate) {
                            if (slots[key] === null) return@launch
                            slots[key]?.let { s -> if (s.scope === scope) onSlotEnded(s, message) }
                        }
                    },
                )
                val deviceName = runCatching { manager.deviceName }.getOrDefault("Radinho")
                val initial = ChannelUiState(mode = Mode.BLUETOOTH, isHost = true, hostName = deviceName, key = key)
                val slot = createSlot(key, scope, initial)
                slot.btHost = manager
                val config = SessionConfig(Mode.BLUETOOTH, name, null, null, Validation.newClientId(), isHost = true)
                attachSession(slot, initial, config) { pair.clientTransport }
                scope.launch {
                    try {
                        val startedName = manager.start()
                        if (slots[key] === slot) {
                            updateSlotInfo(slot) { ch ->
                                if (ch.isHost && ch.mode == Mode.BLUETOOTH) ch.copy(hostName = startedName) else ch
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (slots[key] === slot) onSlotEnded(slot, e.message ?: "Não foi possível abrir o canal Bluetooth.")
                    }
                }
            }

            KIND_BT_CLIENT -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: "Bluetooth"
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null) {
                    failStartWithNotice("Bluetooth indisponível neste aparelho.")
                    return
                }
                val device = try {
                    address?.let { adapter.getRemoteDevice(it) }
                } catch (_: Exception) {
                    null
                }
                if (device == null) {
                    failStartWithNotice("Não foi possível acessar o aparelho Bluetooth.")
                    return
                }
                val key = "bt-client:$address"
                if (focusExisting(key)) return
                val info = ChannelUiState(mode = Mode.BLUETOOTH, isHost = false, partnerName = deviceName, hostName = deviceName, key = key)
                val config = SessionConfig(Mode.BLUETOOTH, name, null, null, Validation.newClientId(), isHost = false)
                val slot = createSlot(key, scope, info)
                attachSession(slot, info, config) { BluetoothClientTransport(device, adapter) }
            }

            else -> failStartWithNotice("Modo de canal desconhecido.")
        }
    }

    private fun attachSession(
        slot: Slot,
        info: ChannelUiState,
        config: SessionConfig,
        transportFactory: () -> ClientTransport,
    ) {
        slot.info = info.copy(key = slot.key, session = SessionState(myName = config.name))
        showNewSlot(slot)
        var sessionRef: ChannelSession? = null
        val newSession = ChannelSession(
            scope = slot.scope,
            transportFactory = transportFactory,
            config = config,
            context = applicationContext,
            onState = { st ->
                if (slot.session === sessionRef && slots[slot.key] === slot) {
                    slot.info = slot.info.copy(session = st)
                    publishState()
                }
            },
            onEnded = { message ->
                if (slot.session === sessionRef) onSlotEnded(slot, message)
            },
        )
        sessionRef = newSession
        slot.session = newSession
        applyPlaybackMutes()
        newSession.start()
    }

    private fun onSlotAutoChannel(slot: Slot, channel: ChannelUiState) {
        if (slots[slot.key] !== slot) return
        slot.info = channel.copy(key = slot.key, muted = slot.key in mutedKeys)
        publishState()
    }

    private fun updateSlotInfo(slot: Slot, transform: (ChannelUiState) -> ChannelUiState) {
        if (slots[slot.key] !== slot) return
        val updated = transform(slot.info)
        if (updated == slot.info) return
        slot.info = updated
        publishState()
    }

    private fun cleanupSlot(slot: Slot) {
        val s = slot.session
        slot.session = null
        runCatching { s?.close() }
        val auto = slot.autoController
        slot.autoController = null
        runCatching { auto?.stop() }
        runCatching { slot.wifiHost?.stop() }
        slot.wifiHost = null
        runCatching { slot.btHost?.stop() }
        slot.btHost = null
        slot.scope.cancel()
    }

    private fun onSlotEnded(slot: Slot, message: String?) {
        if (slots[slot.key] !== slot) return
        slots.remove(slot.key)
        cleanupSlot(slot)
        persistActiveChannels()
        noticeCounter++
        if (slots.isEmpty()) {
            focusedKey = null
            releaseRuntimeResources()
            stopForegroundAndSelf()
            _state.value = RadioState(channel = null, channels = emptyList(), focusedKey = null, endNotice = message, endNoticeId = noticeCounter)
            return
        }
        if (focusedKey == slot.key) focusedKey = slots.keys.last()
        applyPlaybackMutes()
        publishState()
        _state.update { it.copy(endNotice = message, endNoticeId = noticeCounter) }
    }

    private fun publishState(clearNotice: Boolean = false) {
        persistActiveChannels()
        val channels = slots.values.map { it.info }
        val focused = focusedSlot()?.info ?: channels.lastOrNull()
        _state.update {
            it.copy(
                channel = focused,
                channels = channels,
                focusedKey = focused?.key,
                endNotice = if (clearNotice) null else it.endNotice,
            )
        }
        if (focused != null) updateNotification(focused)
        ensureKeepAlive()
        val pending = pendingTalkKey
        if (pending != null) {
            val slot = slots[pending]
            if (slot == null) {
                pendingTalkKey = null
            } else {
                val st = slot.info.session
                if (st.transmitting) {
                    pendingTalkKey = null
                } else if (!st.receiving && st.phase == ChannelPhase.ACTIVE && !st.reconnecting) {
                    pendingTalkKey = null
                    serviceScope.launch {
                        slot.session?.startTalking() ?: slot.autoController?.startTalking()
                        publishState()
                    }
                }
            }
        }
        updateSpeakingNotification()
    }

    private fun failStartWithNotice(message: String) {
        noticeCounter++
        if (slots.isEmpty()) {
            stopForegroundAndSelf()
            _state.value = RadioState(channel = null, channels = emptyList(), focusedKey = null, endNotice = message, endNoticeId = noticeCounter)
        } else {
            _state.update { it.copy(endNotice = message, endNoticeId = noticeCounter) }
        }
    }

    /** Ping silencioso periódico para manter NAT/vivo enquanto houver canal ativo. */
    private fun ensureKeepAlive() {
        if (slots.isEmpty()) {
            keepAliveJob?.cancel()
            keepAliveJob = null
            return
        }
        if (keepAliveJob?.isActive == true) return
        keepAliveJob = serviceScope.launch {
            while (isActive && slots.isNotEmpty()) {
                kotlinx.coroutines.delay(45_000L)
                if (slots.isEmpty()) break
                slots.values.forEach { slot ->
                    runCatching { slot.session?.ping() ?: slot.autoController?.ping() }
                }
                runCatching {
                    wakeLock?.let { if (!it.isHeld) it.acquire(WAKE_LOCK_TIMEOUT_MS) }
                }
                updateSpeakingNotification()
            }
        }
    }

    private fun stopForegroundAndSelf() {
        cancelSpeakingNotification()
        if (inForeground) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            inForeground = false
        }
        lastNotificationTitle = null
        lastNotificationText = null
        stopSelfSafely()
    }

    private fun stopSelfSafely() {
        if (!destroyed) runCatching { stopSelf() }
    }

    // ---------- Recursos de execução em segundo plano ----------

    private fun acquireRuntimeResources() {
        if (wakeLock != null || audioFocusRequest != null) return
        try {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                // Salvaguarda de 12 h; o release normal acontece ao sair da última sala.
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (_: Exception) {
            wakeLock = null
        }
        try {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, WIFI_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            wifiLock = null
        }
        requestAudioFocus()
    }

    private fun requestAudioFocus(force: Boolean = false) {
        try {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (force) {
                audioFocusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
                audioFocusRequest = null
            } else if (audioFocusRequest != null) {
                return
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            am.requestAudioFocus(request)
            audioFocusRequest = request
        } catch (_: Exception) {
            audioFocusRequest = null
        }
    }

    private fun scheduleFocusRecovery(delayMs: Long) {
        focusRetryJob?.cancel()
        focusRetryJob = serviceScope.launch {
            delay(delayMs)
            if (destroyed || slots.isEmpty() || !audioSilenced) return@launch
            audioSilenced = false
            applyPlaybackMutes()
            requestAudioFocus(force = true)
        }
    }

    private fun recoverAudioFocusIfSilenced() {
        if (!audioSilenced) return
        focusRetryJob?.cancel()
        focusRetryJob = null
        audioSilenced = false
        applyPlaybackMutes()
        requestAudioFocus(force = true)
    }

    private fun releaseRuntimeResources() {
        keepAliveJob?.cancel()
        keepAliveJob = null
        focusRetryJob?.cancel()
        focusRetryJob = null
        audioSilenced = false
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        wifiLock = null
        runCatching {
            val request = audioFocusRequest
            if (request != null) {
                getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(request)
            }
        }
        audioFocusRequest = null
    }

    // ---------- Notificação em primeiro plano ----------

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Canal do Radinho",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Mostra quando o canal de voz está ativo em segundo plano."
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(channel)
        }
        // Canal antigo (sem full-screen intent) é removido para o novo valer.
        runCatching { manager.deleteNotificationChannel("radinho_falando") }
        if (manager.getNotificationChannel(CHANNEL_ID_TALKING) == null) {
            val talking = NotificationChannel(
                CHANNEL_ID_TALKING,
                "Fala em andamento",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Notificação flutuante quando alguém está falando em um canal ativo."
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(talking)
        }
    }

    private fun buildOpenPending(key: String?): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_CHANNEL
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            if (key == null) 0 else key.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelSpeakingNotification() {
        if (lastSpeakingSignature == null) return
        lastSpeakingSignature = null
        runCatching { NotificationManagerCompat.from(this).cancel(SPEAKING_NOTIFICATION_ID) }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun updateSpeakingNotification() {
        if (!canPostNotifications()) return
        val manager = NotificationManagerCompat.from(this)
        if (destroyed || slots.isEmpty()) {
            cancelSpeakingNotification()
            return
        }
        val transmitting = slots.values.firstOrNull { it.info.session.transmitting }
        val pending = pendingTalkKey?.let { slots[it] }
        val receiving = slots.values.firstOrNull {
            it.info.session.receiving && it.info.session.remoteSpeakerId != null
        }
        val speaking = transmitting ?: pending ?: receiving
        if (speaking == null) {
            cancelSpeakingNotification()
            return
        }
        val session = speaking.info.session
        val label = speaking.info.tabLabel
        val speaker = speaking.info.remoteSpeakerName ?: "Alguém"
        val title: String
        val text: String
        val actionLabel: String
        val accent: Int
        when {
            transmitting != null -> {
                title = "Você está falando"
                text = "Canal $label · toque em Parar para encerrar a transmissão"
                actionLabel = "Parar"
                accent = 0xFFFF790D.toInt()
            }
            pending != null -> {
                title = "Preparando resposta…"
                text = "Canal $label · aguarde $speaker terminar (toque para cancelar)"
                actionLabel = "Cancelar"
                accent = 0xFF36AAFF.toInt()
            }
            else -> {
                title = if (session.receivingDirect) "$speaker falou em privado" else "$speaker está falando"
                text = "Canal $label · toque em Responder para falar quando $speaker terminar"
                actionLabel = "Responder"
                accent = 0xFF4BE28A.toInt()
            }
        }
        val sig = "${speaking.key}|$title|$text|$actionLabel"
        if (sig == lastSpeakingSignature) return
        lastSpeakingSignature = sig
        val toggleIntent = Intent(this, RadioService::class.java).apply {
            action = ACTION_TOGGLE_TALK
            putExtra(EXTRA_CHANNEL_KEY, speaking.key)
        }
        val togglePending = PendingIntent.getService(
            this,
            2000 + speaking.key.hashCode(),
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID_TALKING)
            .setSmallIcon(R.drawable.ic_stat_radinho)
            .setColor(accent)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(buildOpenPending(speaking.key))
            // Full-screen intent + categoria chamada garante o heads-up mesmo com tela
            // apagada/bloqueada e em canais silenciosos de fabricantes agressivos.
            .setFullScreenIntent(buildOpenPending(speaking.key), true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, actionLabel, togglePending)
            .build()
        runCatching { manager.notify(SPEAKING_NOTIFICATION_ID, notification) }
    }

    private fun foregroundTypes(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        // MICROPHONE só existe a partir do Android 11 (API 30).
        if (hasMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return types
    }

    private fun promoteToForeground(channel: ChannelUiState?) {
        val target = channel ?: focusedSlot()?.info
        val notification = buildNotification(target)
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundTypes())
        } catch (_: SecurityException) {
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } catch (_: Exception) {
                fallbackStartForeground(notification)
            }
        } catch (_: Exception) {
            fallbackStartForeground(notification)
        }
        inForeground = true
        rememberNotification(target)
    }

    @Suppress("DEPRECATION")
    private fun fallbackStartForeground(notification: Notification) {
        runCatching { startForeground(NOTIFICATION_ID, notification) }
    }

    private fun rememberNotification(channel: ChannelUiState?) {
        lastNotificationTitle = NotificationTexts.title(channel)
        lastNotificationText = NotificationTexts.text(channel)
    }

    private fun updateNotification(channel: ChannelUiState) {
        if (lastNotificationTitle == NotificationTexts.title(channel) &&
            lastNotificationText == NotificationTexts.text(channel)
        ) return
        forceUpdateNotification(channel)
    }

    @android.annotation.SuppressLint("MissingPermission") // canPostNotifications() verifica POST_NOTIFICATIONS
    private fun forceUpdateNotification(channel: ChannelUiState) {
        if (!inForeground) return
        rememberNotification(channel)
        if (!canPostNotifications()) return
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(channel)) }
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun buildNotification(channel: ChannelUiState?): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_CHANNEL
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val leaveIntent = Intent(this, RadioService::class.java).setAction(ACTION_LEAVE)
        val leavePending = PendingIntent.getService(
            this,
            1,
            leaveIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_radinho)
            .setColor(0xFFFF790D.toInt())
            .setContentTitle(NotificationTexts.title(channel))
            .setContentText(NotificationTexts.text(channel))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Encerrar", leavePending)
            .build()
    }

    companion object {
        const val ACTION_START = "app.radinho.ptt.action.START"
        const val ACTION_LEAVE = "app.radinho.ptt.action.LEAVE"
        const val NOTIFICATION_ID = 101
        const val SPEAKING_NOTIFICATION_ID = 102
        const val CHANNEL_ID = "radinho_canal"
        const val CHANNEL_ID_TALKING = "radinho_falando_v2"
        const val ACTION_TOGGLE_TALK = "app.radinho.ptt.action.TOGGLE_TALK"
        const val WAKE_LOCK_TAG = "radinho:canal"
        const val WIFI_LOCK_TAG = "radinho:wifi"
        const val WAKE_LOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L

        private const val EXTRA_KIND = "kind"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_ROOM = "room"
        private const val EXTRA_URL = "url"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_DISPLAY_NAME = "display_name"
        private const val EXTRA_ADDRESS = "address"
        private const val EXTRA_DEVICE_NAME = "device_name"
        private const val EXTRA_OWNER_KEY = "owner_key"
        private const val EXTRA_CHANNEL_KEY = "channel_key"

        private const val KIND_AUTO = "auto"
        private const val KIND_INTERNET = "internet"
        private const val KIND_WIFI_HOST = "wifi_host"
        private const val KIND_WIFI_CLIENT = "wifi_client"
        private const val KIND_BT_HOST = "bt_host"
        private const val KIND_BT_CLIENT = "bt_client"

        private fun launchStart(context: Context, kind: String, name: String, configure: Intent.() -> Unit): Boolean {
            val intent = Intent(context, RadioService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_NAME, name)
                .apply(configure)
            return runCatching { ContextCompat.startForegroundService(context, intent) }.isSuccess
        }

        fun startAuto(context: Context, room: String?, serverUrl: String?, name: String, ownerKey: String? = null): Boolean =
            launchStart(context, KIND_AUTO, name) {
                if (room != null) putExtra(EXTRA_ROOM, room)
                if (serverUrl != null) putExtra(EXTRA_URL, serverUrl)
                if (ownerKey != null) putExtra(EXTRA_OWNER_KEY, ownerKey)
            }

        fun startInternet(context: Context, room: String, serverUrl: String, name: String, ownerKey: String? = null): Boolean =
            launchStart(context, KIND_INTERNET, name) {
                putExtra(EXTRA_ROOM, room)
                putExtra(EXTRA_URL, serverUrl)
                if (ownerKey != null) putExtra(EXTRA_OWNER_KEY, ownerKey)
            }

        fun startWifiHost(context: Context, name: String): Boolean =
            launchStart(context, KIND_WIFI_HOST, name) {}

        fun startWifiClient(context: Context, host: String, port: Int, displayName: String?, name: String): Boolean =
            launchStart(context, KIND_WIFI_CLIENT, name) {
                putExtra(EXTRA_HOST, host)
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_DISPLAY_NAME, displayName)
            }

        fun startBluetoothHost(context: Context, name: String): Boolean =
            launchStart(context, KIND_BT_HOST, name) {}

        fun startBluetoothClient(context: Context, address: String, deviceName: String, name: String): Boolean =
            launchStart(context, KIND_BT_CLIENT, name) {
                putExtra(EXTRA_ADDRESS, address)
                putExtra(EXTRA_DEVICE_NAME, deviceName)
            }

        fun requestLeave(context: Context): Boolean = runCatching {
            context.startService(Intent(context, RadioService::class.java).setAction(ACTION_LEAVE))
        }.isSuccess
    }
}
