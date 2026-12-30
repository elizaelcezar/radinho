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
import app.radinho.ptt.ui.ChannelUiState
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Serviço em primeiro plano que é o dono da sessão ativa (transporte, hub local,
 * captura/reprodução de áudio e estado). A Activity apenas observa [state] e envia comandos.
 * Continua recebendo e tocando áudio com a tela apagada, app em segundo plano ou removido
 * dos recentes, enquanto o sistema mantiver o serviço em primeiro plano.
 */
class RadioService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(RadioState())
    val state: StateFlow<RadioState> = _state.asStateFlow()

    private var session: ChannelSession? = null
    private var sessionScope: CoroutineScope? = null
    private var autoController: AutoController? = null
    private var wifiHost: WifiHostManager? = null
    private var btHost: BluetoothHostManager? = null
    private var currentChannel: ChannelUiState? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (AudioFocusPolicy.actionFor(change)) {
            AudioFocusPolicy.Action.SILENCE -> {
                session?.stopTalking()
                session?.setPlaybackMuted(true)
                autoController?.stopTalking()
                autoController?.setPlaybackMuted(true)
            }
            AudioFocusPolicy.Action.RESUME -> {
                session?.setPlaybackMuted(false)
                autoController?.setPlaybackMuted(false)
            }
            AudioFocusPolicy.Action.NONE -> Unit
        }
    }

    private var inForeground = false
    private var lastNotificationTitle: String? = null
    private var lastNotificationText: String? = null
    private var noticeCounter = 0L
    @Volatile
    private var destroyed = false

    inner class LocalBinder : Binder() {
        fun radioState(): StateFlow<RadioState> = _state
        fun startTalking() = this@RadioService.startTalking()
        fun stopTalking() = this@RadioService.stopTalking()
        fun toggleTalking() = this@RadioService.toggleTalking()
        fun setDirectTarget(peerId: Int?) = this@RadioService.setDirectTarget(peerId)
        fun leaveChannel() = this@RadioService.leaveChannel()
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
                // Entra em primeiro plano imediatamente, mesmo antes de conectar.
                promoteToForeground(null)
                val kind = intent.getStringExtra(EXTRA_KIND)
                if (kind == null) {
                    finishChannelWithNotice("Não foi possível abrir o canal.")
                } else {
                    startChannel(kind, intent)
                }
            }
            ACTION_LEAVE -> leaveChannel()
            else -> {
                // Serviço recriado sem comando (não usamos START_STICKY): não deixa fantasma.
                if (currentChannel == null) stopSelfSafely()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // App removido dos recentes: mantém o canal e o serviço em primeiro plano ativos.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        destroyed = true
        cleanupChannel()
        if (inForeground) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            inForeground = false
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    // ---------- Comandos para a Activity ----------

    fun startTalking() {
        session?.startTalking()
        autoController?.startTalking()
    }

    fun stopTalking() {
        session?.stopTalking()
        autoController?.stopTalking()
    }

    fun toggleTalking() {
        session?.toggleTalking()
        autoController?.toggleTalking()
    }

    fun setDirectTarget(peerId: Int?) {
        session?.setDirectTarget(peerId)
        autoController?.setDirectTarget(peerId)
    }

    fun leaveChannel() {
        cleanupChannel()
        currentChannel = null
        stopForegroundAndSelf()
        _state.value = RadioState(channel = null)
    }

    // ---------- Abertura de canais ----------

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun startChannel(kind: String, intent: Intent) {
        cleanupChannel()
        val name = Validation.sanitizeName(intent.getStringExtra(EXTRA_NAME), Validation.MAX_NAME_LENGTH, "Meu celular")
        when (kind) {
            KIND_AUTO -> {
                val code = intent.getStringExtra(EXTRA_ROOM)?.takeIf { Validation.isValidRoom(it) }
                val url = ServerUrl.check(intent.getStringExtra(EXTRA_URL), BuildConfig.DEBUG).url
                val scope = newScope()
                sessionScope = scope
                val node = Prefs(applicationContext).node
                val controller = AutoController(
                    context = applicationContext,
                    myName = name,
                    node = node,
                    code = code,
                    serverUrl = url,
                    onChannelUpdate = { ch -> onAutoChannel(scope, ch) },
                )
                autoController = controller
                acquireRuntimeResources(Mode.AUTO)
                val initial = controller.initialChannel()
                currentChannel = initial
                _state.update { it.copy(channel = initial, endNotice = null) }
                if (!inForeground) promoteToForeground(initial) else forceUpdateNotification(initial)
                controller.start()
            }

            KIND_INTERNET -> {
                val room = intent.getStringExtra(EXTRA_ROOM)
                val url = ServerUrl.normalize(intent.getStringExtra(EXTRA_URL))
                if (!Validation.isValidRoom(room) || url == null) {
                    finishChannelWithNotice("Não foi possível abrir o canal.")
                    return
                }
                val scope = newScope()
                val info = ChannelUiState(mode = Mode.INTERNET, isHost = false, room = room)
                val config = SessionConfig(Mode.INTERNET, name, room, Validation.newClientId(), isHost = false)
                startSession(scope, info, config) { WebSocketTransport(url) }
            }

            KIND_WIFI_HOST -> {
                val scope = newScope()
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
                            if (scope === sessionScope) finishChannelWithNotice(message)
                        }
                    },
                )
                wifiHost = manager
                val info = ChannelUiState(mode = Mode.WIFI, isHost = true)
                val config = SessionConfig(Mode.WIFI, name, null, Validation.newClientId(), isHost = true)
                startSession(scope, info, config) { pair.clientTransport }
                scope.launch {
                    try {
                        val started = manager.start()
                        // Só atualiza se este ainda é o canal atual (evita corrida com cleanup/novo canal).
                        if (scope === sessionScope) {
                            val address = started.ip?.let { "$it:${started.port}" } ?: "porta ${started.port}"
                            updateChannelInfo { ch ->
                                if (ch.isHost && ch.mode == Mode.WIFI) ch.copy(hostAddress = address) else ch
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (scope === sessionScope) {
                            finishChannelWithNotice(e.message ?: "Não foi possível abrir o canal Wi-Fi.")
                        }
                    }
                }
            }

            KIND_WIFI_CLIENT -> {
                val host = intent.getStringExtra(EXTRA_HOST)
                val port = intent.getIntExtra(EXTRA_PORT, Discovery.DEFAULT_TCP_PORT)
                val display = intent.getStringExtra(EXTRA_DISPLAY_NAME)
                if (host.isNullOrBlank() || port !in 1..65535) {
                    finishChannelWithNotice("Endereço do canal inválido.")
                    return
                }
                val scope = newScope()
                val label = display?.takeIf { it.isNotBlank() }?.let { "$it · $host:$port" } ?: "$host:$port"
                val info = ChannelUiState(mode = Mode.WIFI, isHost = false, partnerName = label)
                val config = SessionConfig(Mode.WIFI, name, null, Validation.newClientId(), isHost = false)
                startSession(scope, info, config) { TcpClientTransport(host, port) }
            }

            KIND_BT_HOST -> {
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null) {
                    finishChannelWithNotice("Este aparelho não tem Bluetooth.")
                    return
                }
                val scope = newScope()
                val hub = LocalHub()
                val pair = LoopbackPair.create()
                scope.launch(Dispatchers.IO) { runCatching { hub.handle(pair.hubLink) } }
                val manager = BluetoothHostManager(
                    scope = scope,
                    hub = hub,
                    adapter = adapter,
                    onFatalError = { message ->
                        scope.launch(Dispatchers.Main.immediate) {
                            if (scope === sessionScope) finishChannelWithNotice(message)
                        }
                    },
                )
                btHost = manager
                val deviceName = runCatching { manager.deviceName }.getOrDefault("Radinho")
                val info = ChannelUiState(mode = Mode.BLUETOOTH, isHost = true, hostName = deviceName)
                val config = SessionConfig(Mode.BLUETOOTH, name, null, Validation.newClientId(), isHost = true)
                startSession(scope, info, config) { pair.clientTransport }
                scope.launch {
                    try {
                        val startedName = manager.start()
                        if (scope === sessionScope) {
                            updateChannelInfo { ch ->
                                if (ch.isHost && ch.mode == Mode.BLUETOOTH) ch.copy(hostName = startedName) else ch
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (scope === sessionScope) {
                            finishChannelWithNotice(e.message ?: "Não foi possível abrir o canal Bluetooth.")
                        }
                    }
                }
            }

            KIND_BT_CLIENT -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: "Bluetooth"
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null) {
                    finishChannelWithNotice("Bluetooth indisponível neste aparelho.")
                    return
                }
                val device = try {
                    address?.let { adapter.getRemoteDevice(it) }
                } catch (_: Exception) {
                    null
                }
                if (device == null) {
                    finishChannelWithNotice("Não foi possível acessar o aparelho Bluetooth.")
                    return
                }
                val scope = newScope()
                val info = ChannelUiState(mode = Mode.BLUETOOTH, isHost = false, partnerName = deviceName, hostName = deviceName)
                val config = SessionConfig(Mode.BLUETOOTH, name, null, Validation.newClientId(), isHost = false)
                startSession(scope, info, config) { BluetoothClientTransport(device, adapter) }
            }

            else -> finishChannelWithNotice("Modo de canal desconhecido.")
        }
    }

    private fun startSession(
        scope: CoroutineScope,
        info: ChannelUiState,
        config: SessionConfig,
        transportFactory: () -> ClientTransport,
    ) {
        sessionScope = scope
        val initial = info.copy(session = SessionState(myName = config.name))
        currentChannel = initial
        _state.update { it.copy(channel = initial, endNotice = null) }
        acquireRuntimeResources(config.mode)
        if (!inForeground) {
            promoteToForeground(initial)
        } else {
            forceUpdateNotification(initial)
        }
        val newSession = ChannelSession(
            scope = scope,
            transportFactory = transportFactory,
            config = config,
            context = applicationContext,
            onState = { st ->
                val ch = currentChannel
                if (ch != null) {
                    val updated = ch.copy(session = st)
                    currentChannel = updated
                    _state.update { it.copy(channel = updated) }
                    updateNotification(updated)
                }
            },
            onEnded = { message ->
                if (scope === sessionScope) finishChannelWithNotice(message)
            },
        )
        session = newSession
        newSession.start()
    }

    private fun onAutoChannel(scope: CoroutineScope, channel: ChannelUiState) {
        if (scope !== sessionScope) return
        currentChannel = channel
        _state.update { it.copy(channel = channel) }
        updateNotification(channel)
    }

    private fun updateChannelInfo(transform: (ChannelUiState) -> ChannelUiState) {
        val ch = currentChannel ?: return
        val updated = transform(ch)
        if (updated == ch) return
        currentChannel = updated
        _state.update { it.copy(channel = updated) }
        updateNotification(updated)
    }

    private fun cleanupChannel() {
        val s = session
        session = null
        runCatching { s?.close() }
        val auto = autoController
        autoController = null
        runCatching { auto?.stop() }
        val scope = sessionScope
        sessionScope = null
        runCatching { wifiHost?.stop() }
        wifiHost = null
        runCatching { btHost?.stop() }
        btHost = null
        scope?.cancel()
        releaseRuntimeResources()
    }

    private fun finishChannelWithNotice(message: String) {
        cleanupChannel()
        currentChannel = null
        noticeCounter++
        stopForegroundAndSelf()
        _state.update { RadioState(channel = null, endNotice = message, endNoticeId = noticeCounter) }
    }

    private fun stopForegroundAndSelf() {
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

    private fun acquireRuntimeResources(mode: Mode) {
        try {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                // Salvaguarda de 12 h; o release normal acontece no cleanupChannel.
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (_: Exception) {
            wakeLock = null
        }
        if (mode == Mode.WIFI || mode == Mode.AUTO) {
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
        }
        try {
            val am = getSystemService(AudioManager::class.java)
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

    private fun releaseRuntimeResources() {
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
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Canal do Radinho",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Mostra quando o canal de voz está ativo em segundo plano."
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            // Código da sala e nome de quem fala não aparecem com a tela bloqueada.
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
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
        val target = channel ?: currentChannel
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
            .setColor(0xFFFF6B2C.toInt())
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
        const val CHANNEL_ID = "radinho_canal"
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

        fun startAuto(context: Context, room: String?, serverUrl: String?, name: String): Boolean =
            launchStart(context, KIND_AUTO, name) {
                if (room != null) putExtra(EXTRA_ROOM, room)
                if (serverUrl != null) putExtra(EXTRA_URL, serverUrl)
            }

        fun startInternet(context: Context, room: String, serverUrl: String, name: String): Boolean =
            launchStart(context, KIND_INTERNET, name) {
                putExtra(EXTRA_ROOM, room)
                putExtra(EXTRA_URL, serverUrl)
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
