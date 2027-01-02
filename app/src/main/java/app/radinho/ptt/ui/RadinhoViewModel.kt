package app.radinho.ptt.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.radinho.ptt.BuildConfig
import app.radinho.ptt.data.Contact
import app.radinho.ptt.data.ContactBook
import app.radinho.ptt.data.Prefs
import app.radinho.ptt.data.RelayConfig
import app.radinho.ptt.data.ServerChannelsManager
import app.radinho.ptt.data.RoomBook
import app.radinho.ptt.data.SavedRoom
import app.radinho.ptt.data.UpdateManager
import app.radinho.ptt.protocol.Discovery
import app.radinho.ptt.protocol.ServerUrl
import app.radinho.ptt.protocol.UpdateReleaseParser
import app.radinho.ptt.protocol.Validation
import app.radinho.ptt.service.ChannelUiPolicy
import app.radinho.ptt.service.RadioService
import app.radinho.ptt.service.RadioState
import app.radinho.ptt.transport.ServerTester
import app.radinho.ptt.transport.WifiDiscovery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Camada de apresentação: configurações, navegação e observação do [RadioService].
 * O serviço é o dono da sessão ativa; a ViewModel só envia comandos e espelha o estado.
 */
class RadinhoViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)

    private val onlineNow = hasInternet()
    private val connectivity = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var connectivityJob: Job? = null
    private var lastUpdateCheckAt = 0L
    private var lastChannelsFetchAt = 0L

    private val _ui = MutableStateFlow(
        UiState(
            screen = Screen.HOME,
            mode = if (onlineNow) Mode.INTERNET else Mode.AUTO,
            online = onlineNow,
            name = prefs.name.take(Prefs.MAX_UI_NAME),
            serverUrl = RelayConfig.effectiveServer(prefs),
            tapToTalk = prefs.tapToTalk,
            uiSounds = prefs.uiSounds,
            pttHintSeen = prefs.pttHintSeen,
            savedRooms = prefs.savedRooms,
            contacts = prefs.contacts,
            update = UpdateUi(
                latest = prefs.cachedUpdate?.takeIf {
                    UpdateReleaseParser.isNewer(it.version, BuildConfig.VERSION_NAME)
                },
            ),
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var binder: RadioService.LocalBinder? = null
    private var bound = false
    private var stateJob: Job? = null
    private var discoveryJob: Job? = null
    private var serverTestJob: Job? = null
    private var lastNoticeId = 0L

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val local = service as? RadioService.LocalBinder ?: return
            binder = local
            stateJob?.cancel()
            stateJob = viewModelScope.launch {
                local.radioState().collect { radio -> onRadioState(radio) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binder = null
            stateJob?.cancel()
            stateJob = null
        }
    }

    init {
        SoundFeedback.enabled = prefs.uiSounds
        bindIfRunning()
        watchConnectivity()
        checkForUpdate(manual = false)
    }

    /** Verifica no GitHub se há release com APK mais novo que o BuildConfig.VERSION_NAME. */
    fun checkForUpdate(manual: Boolean = true) {
        val state = _ui.value.update
        if (state.checking || state.downloading) return
        lastUpdateCheckAt = android.os.SystemClock.elapsedRealtime()
        _ui.update { it.copy(update = it.update.copy(checking = true, error = null, upToDate = null)) }
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) { UpdateManager.fetchLatest() }
            val newer = latest?.takeIf { UpdateReleaseParser.isNewer(it.version, BuildConfig.VERSION_NAME) }
            if (newer != null) prefs.cachedUpdate = newer
            if (latest != null && newer == null) prefs.cachedUpdate = null
            _ui.update { ui ->
                when {
                    // Falha de rede/rate limit: nunca apaga o aviso já conhecido.
                    latest == null -> ui.copy(
                        update = ui.update.copy(
                            checking = false,
                            upToDate = null,
                            error = if (manual) {
                                "Não foi possível verificar a atualização. Verifique sua internet."
                            } else null,
                        )
                    )
                    newer != null -> ui.copy(
                        update = ui.update.copy(
                            checking = false,
                            latest = newer,
                            upToDate = false,
                            error = null,
                        )
                    )
                    else -> ui.copy(
                        update = ui.update.copy(
                            checking = false,
                            latest = null,
                            upToDate = true,
                            error = null,
                        )
                    )
                }
            }
        }
    }

    /** Revalida ao voltar ao app, com intervalo mínimo para não consultar o GitHub sem necessidade. */
    fun refreshUpdateOnForeground() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastUpdateCheckAt >= 60_000L) checkForUpdate(manual = false)
        refreshServerChannels()
    }

    /** Atualiza "Histórico de canais" conforme o roster persistido no servidor. */
    fun refreshServerChannels(force: Boolean = false) {
        val name = effectiveName().trim()
        if (name.isEmpty()) return
        if (!_ui.value.online) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastChannelsFetchAt < 60_000L) return
        val serverUrl = _ui.value.serverUrl.takeIf { it.isNotBlank() } ?: RelayConfig.effectiveServer(prefs)
        if (serverUrl.isNullOrBlank()) return
        lastChannelsFetchAt = now
        viewModelScope.launch {
            val codes = withContext(Dispatchers.IO) {
                runCatching { ServerChannelsManager.fetch(serverUrl, name) }.getOrDefault(emptyList())
            }
            if (codes.isEmpty()) return@launch
            val current = _ui.value
            val merged = codes.fold(current.savedRooms) { acc, code ->
                if (Validation.isValidRoom(code)) {
                    RoomBook.add(acc, SavedRoom(code, Mode.AUTO))
                } else acc
            }
            if (merged != current.savedRooms) {
                prefs.savedRooms = merged
                _ui.update { it.copy(savedRooms = merged) }
            }
        }
    }

    /** Baixa o APK mais recente e abre o instalador do Android. */
    fun downloadUpdate() {
        val release = _ui.value.update.latest ?: return
        if (_ui.value.update.downloading) return
        _ui.update { it.copy(update = it.update.copy(downloading = true, progress = 0, error = null)) }
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    UpdateManager.download(getApplication(), release) { pct ->
                        _ui.update { it.copy(update = it.update.copy(progress = pct)) }
                    }
                }
                _ui.update { it.copy(update = it.update.copy(downloading = false, progress = 100)) }
                try {
                    UpdateManager.install(getApplication(), file)
                } catch (_: Exception) {
                    _ui.update { it.copy(update = it.update.copy(error = "Não foi possível abrir o instalador.")) }
                    showEvent("Não foi possível abrir o instalador.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _ui.update {
                    it.copy(update = it.update.copy(downloading = false, error = "Não foi possível baixar o APK. Tente novamente."))
                }
            }
        }
    }

    private fun hasInternet(): Boolean = try {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Exception) {
        false
    }

    private fun refreshOnline() {
        val online = hasInternet()
        val wasOnline = _ui.value.online
        _ui.update { ui ->
            if (ui.online == online) ui
            else {
                val mode = when {
                    online -> Mode.INTERNET
                    ui.mode == Mode.INTERNET -> Mode.AUTO
                    else -> ui.mode
                }
                ui.copy(online = online, mode = mode)
            }
        }
        if (online && !wasOnline && _ui.value.update.latest == null && !_ui.value.update.downloading) {
            checkForUpdate(manual = false)
        }
    }

    private fun watchConnectivity() {
        val cm = connectivity ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshOnline()
            override fun onLost(network: Network) {
                refreshOnline()
                // Recheca rápido após a perda: algumas ROMs demoram a limpar a rota ativa.
                viewModelScope.launch {
                    delay(150)
                    refreshOnline()
                    delay(400)
                    refreshOnline()
                }
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshOnline()
            override fun onUnavailable() = refreshOnline()
        }
        networkCallback = callback
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        // Rede de segurança: mesmo sem callback, sugere os modos locais em <1 s ao ficar offline.
        connectivityJob?.cancel()
        connectivityJob = viewModelScope.launch {
            while (isActive) {
                delay(700)
                refreshOnline()
            }
        }
    }

    // ---------- Serviço ----------

    private fun bindIfRunning() {
        if (bound) return
        val app = getApplication<Application>()
        bound = runCatching {
            app.bindService(Intent(app, RadioService::class.java), serviceConnection, 0)
        }.getOrDefault(false)
    }

    private fun bindForChannel() {
        unbindService()
        val app = getApplication<Application>()
        bound = runCatching {
            app.bindService(Intent(app, RadioService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    private fun unbindService() {
        stateJob?.cancel()
        stateJob = null
        binder = null
        if (bound) {
            runCatching { getApplication<Application>().unbindService(serviceConnection) }
            bound = false
        }
    }

    private fun onRadioState(radio: RadioState) {
        if (radio.endNoticeId != lastNoticeId) {
            lastNoticeId = radio.endNoticeId
            if (!radio.endNotice.isNullOrBlank()) {
                SoundFeedback.play(UiSound.ERROR)
                _events.tryEmit(radio.endNotice)
            }
        }
        val previousReceiving = _ui.value.channels.filter { it.session.receiving }.map { it.key }.toSet()
        val incoming = radio.channels.ifEmpty { listOfNotNull(radio.channel) }
        // Fim de fala remota só em sessão estável (não toca roger beep ao cair a rede).
        val remoteEnded = incoming.any { ch ->
            ch.key in previousReceiving && !ch.session.receiving && !ch.session.transmitting &&
                !ch.session.reconnecting && ch.session.phase != ChannelPhase.CONNECTING
        }
        if (remoteEnded) SoundFeedback.play(UiSound.PTT_STOP)
        // Registra contatos vistos em qualquer canal (somente no aparelho).
        var contacts = _ui.value.contacts
        var contactsChanged = false
        val now = System.currentTimeMillis()
        incoming.forEach { ch ->
            ch.session.peers
                .filter { it.id != ch.session.myId && it.name.isNotBlank() }
                .forEach { peer ->
                    val next = ContactBook.upsert(contacts, peer.name, ch.room, ch.mode, now)
                    if (next !== contacts) {
                        contacts = next
                        contactsChanged = true
                    }
                }
        }
        if (contactsChanged) {
            prefs.contacts = contacts
            _ui.update { it.copy(contacts = contacts) }
        }
        _ui.update { ui ->
            val channels = radio.channels.ifEmpty { listOfNotNull(radio.channel) }
            val focused = radio.channel
                ?: channels.firstOrNull { it.key == radio.focusedKey }
                ?: channels.firstOrNull()
            val decision = ChannelUiPolicy.afterRadioState(ui.screen, ui.minimized, channels.isNotEmpty())
            ui.copy(
                channel = focused,
                channels = channels,
                screen = decision.screen,
                minimized = decision.minimized,
            )
        }
    }

    // ---------- Navegação e configurações ----------

    fun selectMode(mode: Mode) {
        SoundFeedback.play(UiSound.TAP)
        _ui.update { it.copy(mode = mode) }
    }

    fun setRoomInput(value: String) {
        val digits = value.filter { it.isDigit() }.take(6)
        _ui.update { it.copy(roomInput = digits) }
    }

    /**
     * Cria uma nova sala (código único de 6 dígitos) para [mode], salva e seleciona.
     * O código nunca repete nenhuma sala salva/atual/canal ativo — sem duplicatas
     * entre Automático (local/Bluetooth) e Internet.
     */
    private fun ensureOwnerKey(room: String): String = prefs.ensureOwnerKey(room)

    /** Sorteia um código único para mostrar na confirmação antes de criar de fato. */
    fun previewRoomCode(): String {
        val current = _ui.value
        val excluded = buildSet {
            addAll(current.savedRooms.map { it.code })
            if (current.roomInput.isNotEmpty()) add(current.roomInput)
            current.channel?.room?.let { add(it) }
        }
        return Validation.generateUniqueRoom(excluded)
    }

    /** Salva a sala (código escolhido/confirmado), cria a chave de dono e devolve o código. */
    fun createRoom(mode: Mode, code: String? = null): String {
        val current = _ui.value
        val room = code?.takeIf { Validation.isValidRoom(it) } ?: previewRoomCode()
        val updated = RoomBook.add(current.savedRooms, SavedRoom(room, mode))
        prefs.savedRooms = updated
        ensureOwnerKey(room)
        _ui.update { it.copy(savedRooms = updated, roomInput = room, mode = mode) }
        SoundFeedback.play(UiSound.ROOM_CREATED)
        return room
    }

    /** Seleciona uma sala salva e muda para o modo em que ela foi criada. */
    fun selectRoom(code: String) {
        SoundFeedback.play(UiSound.TAP)
        val saved = RoomBook.find(_ui.value.savedRooms, code)
        if (saved != null) {
            _ui.update { it.copy(roomInput = saved.code, mode = saved.mode) }
            return
        }
        if (!Validation.isValidRoom(code)) return
        _ui.update { it.copy(roomInput = code) }
    }

    /** Salva a sala se ainda não existir; duplicatas são ignoradas (mantém o modo original). */
    private fun rememberRoom(code: String?, mode: Mode) {
        val room = code?.takeIf { Validation.isValidRoom(it) } ?: return
        val existing = RoomBook.find(_ui.value.savedRooms, room)
        if (existing != null) {
            if (_ui.value.mode != existing.mode) _ui.update { it.copy(mode = existing.mode) }
            return
        }
        val updated = RoomBook.add(_ui.value.savedRooms, SavedRoom(room, mode))
        prefs.savedRooms = updated
        _ui.update { it.copy(savedRooms = updated) }
    }

    /**
     * Reabre os canais que estavam ativos quando o app/serviço foi encerrado pelo
     * sistema (mesmo após sair do app e demorar a voltar). Somente canais ativos
     * de verdade são restaurados; o histórico nunca é conectado sozinho.
     */
    fun restoreActiveChannelsIfNeeded() {
        if (_ui.value.channels.isNotEmpty()) return
        val rooms = prefs.activeChannels
        if (rooms.isEmpty()) {
            refreshServerChannels(force = true)
            return
        }
        val app = getApplication<Application>()
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val name = effectiveName()
        if (name.isBlank()) return
        val serverCandidate = RelayConfig.effectiveServer(prefs)
        val serverUrl = ServerUrl.check(serverCandidate, BuildConfig.DEBUG).url
        var startedAny = false
        rooms.forEach { saved ->
            val room = saved.code
            val ownerKey = prefs.ensureOwnerKey(room)
            rememberRoom(room, saved.mode)
            val started = try {
                if (saved.mode == Mode.AUTO) {
                    RadioService.startAuto(app, room, serverUrl, name, ownerKey)
                } else {
                    RadioService.startInternet(app, room, serverUrl.orEmpty(), name, ownerKey)
                }
            } catch (_: Exception) {
                false
            }
            if (started) startedAny = true
        }
        if (startedAny) {
            _ui.update { it.copy(minimized = true) }
            if (binder == null) bindForChannel()
        }
        refreshServerChannels(force = true)
    }

    fun openContacts() {
        SoundFeedback.play(UiSound.TAP)
        _ui.update { it.copy(screen = Screen.CONTACTS) }
    }

    fun closeContacts() {
        SoundFeedback.play(UiSound.TAP)
        _ui.update { it.copy(screen = Screen.HOME) }
    }

    /** Se o contato está em um canal ativo, foca o canal e ativa áudio privado direto nele. */
    fun callContact(contact: Contact) {
        val online = _ui.value.channels.firstNotNullOfOrNull { ch ->
            val peer = ch.session.peers.firstOrNull {
                it.id != ch.session.myId && it.name.equals(contact.name, ignoreCase = true)
            }
            if (peer != null) ch to peer else null
        }
        if (online != null) {
            val (channel, peer) = online
            binder?.selectChannel(channel.key)
            binder?.setDirectTarget(peer.id)
            SoundFeedback.play(UiSound.PRIVATE)
            _ui.update {
                it.copy(
                    channel = channel,
                    screen = Screen.CHANNEL,
                    minimized = false,
                )
            }
            showEvent("Falando em privado com ${peer.name}")
        } else {
            openContactChannel(contact)
        }
    }

    /** Fora de canais ativos, reabre o último canal do contato (precisa da pessoa lá). */
    fun openContactChannel(contact: Contact) {
        val code = contact.channel
        if (!Validation.isValidRoom(code)) {
            showEvent("${contact.name} não está em um canal ativo agora.")
            return
        }
        SoundFeedback.play(UiSound.TAP)
        _ui.update {
            it.copy(
                screen = Screen.HOME,
                roomInput = code!!,
                mode = if (contact.mode == Mode.AUTO) Mode.AUTO else Mode.INTERNET,
            )
        }
        showEvent("Canal ${contact.channel} selecionado. Toque em Entrar para chamar ${contact.name}.")
    }

    fun openSettings() {
        SoundFeedback.play(UiSound.TAP)
        _ui.update { it.copy(screen = Screen.SETTINGS, serverError = null) }
    }

    fun closeSettings() {
        SoundFeedback.play(UiSound.TAP)
        cancelServerTest()
        _ui.update { it.copy(screen = Screen.HOME, serverError = null, serverTest = ServerTestUi()) }
        stopWifiDiscovery()
    }

    fun updateName(value: String) {
        val limited = value.take(Prefs.MAX_UI_NAME).trim()
        prefs.name = limited
        _ui.update { ui ->
            fun rename(ch: ChannelUiState): ChannelUiState {
                val st = ch.session
                return ch.copy(
                    session = st.copy(
                        myName = limited,
                        peers = st.peers.map { if (it.id == st.myId) it.copy(name = limited) else it },
                    )
                )
            }
            ui.copy(
                name = limited,
                channel = ui.channel?.let(::rename),
                channels = ui.channels.map(::rename),
            )
        }
        if (limited.isNotBlank()) {
            binder?.updateName(limited)
            lastChannelsFetchAt = 0L
            refreshServerChannels(force = true)
            SoundFeedback.play(UiSound.SUCCESS)
        }
    }

    fun setTapToTalk(enabled: Boolean) {
        SoundFeedback.play(UiSound.TAP)
        prefs.tapToTalk = enabled
        _ui.update { it.copy(tapToTalk = enabled) }
    }

    fun setUiSounds(enabled: Boolean) {
        prefs.uiSounds = enabled
        SoundFeedback.enabled = enabled
        _ui.update { it.copy(uiSounds = enabled) }
        if (enabled) SoundFeedback.play(UiSound.SUCCESS)
    }

    /** Valida/normaliza e salva o servidor. Retorna false e preenche serverError se inválido. */
    fun saveServerUrl(raw: String): Boolean {
        val result = ServerUrl.check(raw, BuildConfig.DEBUG)
        val normalized = result.url
        if (normalized == null) {
            _ui.update { it.copy(serverError = result.error ?: ServerUrl.ERROR_INVALID) }
            return false
        }
        prefs.serverUrl = normalized
        _ui.update { it.copy(serverUrl = normalized, serverError = null) }
        _events.tryEmit("Servidor salvo")
        SoundFeedback.play(UiSound.SUCCESS)
        return true
    }

    fun showEvent(message: String) {
        _events.tryEmit(message)
    }

    fun clearServerError() {
        cancelServerTest()
        if (_ui.value.serverError != null || _ui.value.serverTest != ServerTestUi()) {
            _ui.update { it.copy(serverError = null, serverTest = ServerTestUi()) }
        }
    }

    private fun cancelServerTest() {
        serverTestJob?.cancel()
        serverTestJob = null
    }

    /** Testa a conexão WebSocket ao servidor informado (sem enviar hello). */
    fun testServerConnection(raw: String) {
        cancelServerTest()
        val result = ServerUrl.check(raw, BuildConfig.DEBUG)
        val url = result.url
        if (url == null) {
            _ui.update { it.copy(serverTest = ServerTestUi(testing = false, ok = false, message = result.error ?: ServerUrl.ERROR_INVALID)) }
            return
        }
        _ui.update { it.copy(serverTest = ServerTestUi(testing = true, ok = null, message = null)) }
        serverTestJob = viewModelScope.launch {
            val error = try {
                ServerTester.test(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "Não foi possível conectar ao servidor. Verifique o endereço e sua internet."
            }
            if (error == null) {
                _ui.update { it.copy(serverTest = ServerTestUi(testing = false, ok = true, message = "Conexão OK")) }
            } else {
                _ui.update { it.copy(serverTest = ServerTestUi(testing = false, ok = false, message = error)) }
            }
        }
    }

    // ---------- Entrar em canais (o serviço assume a sessão) ----------

    private fun effectiveName(): String =
        Validation.sanitizeName(_ui.value.name, Validation.MAX_NAME_LENGTH, "")

    private fun bluetoothAdapter(): BluetoothAdapter? = try {
        getApplication<Application>().getSystemService(BluetoothManager::class.java)?.adapter
    } catch (_: Exception) {
        null
    }

    private fun launchChannel(start: (Application) -> Boolean) {
        if (effectiveName().isBlank()) {
            showEvent("Defina seu nome antes de entrar.")
            return
        }
        val started = try {
            start(getApplication())
        } catch (_: Exception) {
            false
        }
        if (!started) {
            showEvent("Não foi possível iniciar o canal. Tente novamente.")
            SoundFeedback.play(UiSound.ERROR)
            return
        }
        SoundFeedback.play(UiSound.ROOM_ENTERED)
        _ui.update {
            it.copy(
                minimized = false,
                screen = if (it.channels.isNotEmpty() && it.screen == Screen.HOME) Screen.CHANNEL else it.screen,
            )
        }
        if (binder == null) bindForChannel()
    }

    /**
     * Modo Automático: código opcional isola a sala no local (Wi-Fi/Bluetooth) e,
     * junto com o servidor, também no fallback Internet. Se a sala salva foi criada
     * para Internet, muda para o modo Internet e conecta por lá.
     */
    fun startAutoChannel(code: String?) {
        val room = code?.takeIf { Validation.isValidRoom(it) }
        if (room != null && RoomBook.modeOf(_ui.value.savedRooms, room) == Mode.INTERNET) {
            _ui.update { it.copy(mode = Mode.INTERNET, roomInput = room) }
            launchInternet(room)
            return
        }
        rememberRoom(room, Mode.AUTO)
        launchAuto(room)
    }

    private fun launchAuto(room: String?) {
        val serverCandidate = _ui.value.serverUrl.takeIf { it.isNotBlank() }
            ?: RelayConfig.effectiveServer(prefs)
        val url = if (room != null && serverCandidate.isNotBlank()) {
            ServerUrl.check(serverCandidate, BuildConfig.DEBUG).url
        } else {
            null
        }
        val name = effectiveName()
        val ownerKey = room?.let { ensureOwnerKey(it) }
        launchChannel { RadioService.startAuto(it, room, url, name, ownerKey) }
    }

    /**
     * Modo Internet: exige sala completa e servidor. Se a sala salva foi criada para
     * Automático (local/Bluetooth com fallback Internet), muda para Automático.
     */
    fun startInternetChannel() {
        val room = _ui.value.roomInput
        if (!Validation.isValidRoom(room)) {
            showEvent("Digite o código de 6 dígitos.")
            return
        }
        if (RoomBook.modeOf(_ui.value.savedRooms, room) == Mode.AUTO) {
            _ui.update { it.copy(mode = Mode.AUTO, roomInput = room) }
            launchAuto(room)
            return
        }
        launchInternet(room)
    }

    private fun launchInternet(room: String) {
        val url = _ui.value.serverUrl.takeIf { it.isNotBlank() } ?: RelayConfig.effectiveServer(prefs)
        if (url.isNullOrBlank()) {
            showEvent("Configure o servidor de voz para usar pela internet.")
            return
        }
        val checked = ServerUrl.check(url, BuildConfig.DEBUG)
        val normalized = checked.url
        if (normalized == null) {
            _ui.update { it.copy(serverError = checked.error) }
            showEvent(checked.error ?: ServerUrl.ERROR_INVALID)
            return
        }
        rememberRoom(room, Mode.INTERNET)
        val name = effectiveName()
        val ownerKey = ensureOwnerKey(room)
        launchChannel { RadioService.startInternet(it, room, normalized, name, ownerKey) }
    }

    /** Troca o tipo de conexão do canal atual (Internet/Automático/Wi-Fi/Bluetooth). */
    fun changeChannelConnection(mode: Mode) {
        val ui = _ui.value
        val ch = ui.channel ?: return
        if (ch.mode == mode) return
        val room = ch.room
        if (room != null) {
            val updated = ui.savedRooms.map { if (it.code == room) it.copy(mode = mode) else it }
                .let { list -> if (list.any { it.code == room }) list else list + SavedRoom(room, mode) }
            prefs.savedRooms = updated
            _ui.update { it.copy(savedRooms = updated) }
        }
        leaveChannel(ch.key)
        if (room != null) {
            _ui.update { it.copy(mode = mode, roomInput = room) }
            when (mode) {
                Mode.INTERNET -> launchInternet(room)
                Mode.AUTO -> launchAuto(room)
                Mode.WIFI -> { _ui.update { it.copy(mode = Mode.WIFI) }; startWifiHost() }
                Mode.BLUETOOTH -> { _ui.update { it.copy(mode = Mode.BLUETOOTH) }; startBluetoothHost() }
            }
        } else {
            _ui.update { it.copy(mode = mode) }
            when (mode) {
                Mode.INTERNET -> showEvent("Canal local sem código: entre por um código Internet.")
                Mode.AUTO -> showEvent("Canal local sem código: use Automático com um código.")
                Mode.WIFI -> startWifiHost()
                Mode.BLUETOOTH -> startBluetoothHost()
            }
        }
    }

    fun startWifiHost() {
        val name = effectiveName()
        launchChannel { RadioService.startWifiHost(it, name) }
    }

    fun startWifiClient(host: String, port: Int, displayName: String?) {
        val name = effectiveName()
        launchChannel { RadioService.startWifiClient(it, host, port, displayName, name) }
    }

    fun startBluetoothHost() {
        if (bluetoothAdapter() == null) {
            showEvent("Este aparelho não tem Bluetooth.")
            return
        }
        val name = effectiveName()
        launchChannel { RadioService.startBluetoothHost(it, name) }
    }

    fun startBluetoothClient(address: String, deviceName: String) {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            showEvent("Bluetooth indisponível neste aparelho.")
            return
        }
        try {
            adapter.getRemoteDevice(address)
        } catch (_: Exception) {
            showEvent("Não foi possível acessar o aparelho. Permita o Bluetooth e tente novamente.")
            return
        }
        val name = effectiveName()
        launchChannel { RadioService.startBluetoothClient(it, address, deviceName, name) }
    }

    // ---------- Minimizar / voltar / encerrar ----------

    /** Voltar/minimizar: mantém o canal ativo no serviço e mostra o banner na tela inicial. */
    fun minimizeChannel() {
        if (_ui.value.channel == null) return
        binder?.stopTalking()
        val decision = ChannelUiPolicy.afterMinimize()
        _ui.update { it.copy(screen = decision.screen, minimized = decision.minimized) }
    }

    /** Volta para a tela do canal ativo, opcionalmente focando a sala [key] (aba/banner). */
    fun openChannel(key: String? = null) {
        SoundFeedback.play(UiSound.TAP)
        if (key != null) {
            binder?.selectChannel(key)
        }
        val target = key?.let { k -> _ui.value.channels.firstOrNull { it.key == k } } ?: _ui.value.channel ?: return
        val decision = ChannelUiPolicy.afterReturnToChannel()
        _ui.update { ui ->
            ui.copy(
                channel = target,
                screen = decision.screen,
                minimized = decision.minimized,
            )
        }
    }

    fun openChannelFromNotification() = openChannel()

    /** Foca uma aba de sala ativa sem encerrar as demais. */
    fun setRoomMuted(key: String, muted: Boolean) {
        binder?.setRoomMuted(key, muted)
        SoundFeedback.play(UiSound.TAP)
        _ui.update { ui ->
            fun upd(ch: ChannelUiState) = if (ch.key == key) ch.copy(muted = muted) else ch
            ui.copy(
                channel = ui.channel?.let(::upd),
                channels = ui.channels.map(::upd),
            )
        }
    }

    fun selectActiveChannel(key: String) {
        val target = _ui.value.channels.firstOrNull { it.key == key } ?: return
        SoundFeedback.play(UiSound.TAP)
        binder?.selectChannel(key)
        _ui.update { it.copy(channel = target, screen = Screen.CHANNEL, minimized = false) }
    }

    /** Encerra a sala [key] (ou a sala em foco) sem encerrar as outras. */
    fun leaveChannel(key: String? = null) {
        val targetKey = key ?: _ui.value.channel?.key
        val b = binder
        if (b != null) {
            b.leaveChannel(targetKey)
        } else if (!RadioService.requestLeave(getApplication())) {
            showEvent("Não foi possível encerrar o canal. Tente pela notificação.")
            return
        }
        _ui.update { ui ->
            val remaining = if (targetKey == null) ui.channels.filterNot { it.key == ui.channel?.key }
            else ui.channels.filterNot { it.key == targetKey }
            val next = remaining.lastOrNull()
            if (next == null) {
                ui.copy(
                    channel = null,
                    channels = emptyList(),
                    screen = if (ui.screen == Screen.CHANNEL) Screen.HOME else ui.screen,
                    minimized = false,
                )
            } else {
                ui.copy(
                    channel = if (ui.channel?.key == targetKey || ui.channel?.key == null) next else ui.channel,
                    channels = remaining,
                )
            }
        }
    }

    /** Activity foi para segundo plano: para só a captura; o canal continua no serviço. */
    fun onAppBackgrounded() {
        stopWifiDiscovery()
        binder?.stopTalking()
    }

    // ---------- PTT ----------

    private fun markPttHintSeen() {
        if (!prefs.pttHintSeen) {
            prefs.pttHintSeen = true
            _ui.update { it.copy(pttHintSeen = true) }
        }
    }

    fun startTalking() {
        markPttHintSeen()
        // Bip de início antes de abrir o microfone (o modo comunicação pode abafar o som depois).
        SoundFeedback.play(UiSound.PTT_START)
        binder?.startTalking()
    }

    fun stopTalking() {
        // Sempre toca o roger beep ao soltar, mesmo em toque rápido antes do estado atualizar.
        binder?.stopTalking()
        SoundFeedback.play(UiSound.PTT_STOP)
    }

    fun toggleTalking() {
        markPttHintSeen()
        val talking = _ui.value.channel?.session?.transmitting == true
        if (talking) {
            binder?.toggleTalking()
            SoundFeedback.play(UiSound.PTT_STOP)
        } else {
            SoundFeedback.play(UiSound.PTT_START)
            binder?.toggleTalking()
        }
    }

    fun setDirectTarget(peerId: Int?) {
        binder?.setDirectTarget(peerId)
        SoundFeedback.play(if (peerId == null) UiSound.ALL else UiSound.PRIVATE)
    }

    fun kickPeer(peerId: Int) {
        binder?.kickPeer(peerId)
    }

    fun blockPeer(peerId: Int) {
        binder?.blockPeer(peerId)
        SoundFeedback.play(UiSound.ERROR)
    }

    fun deleteRoom(key: String? = null) {
        val targetKey = key ?: _ui.value.channel?.key
        val b = binder
        if (b != null) b.deleteRoom(key) else RadioService.requestLeave(getApplication())
        val room = _ui.value.channels.firstOrNull { it.key == targetKey }?.room ?: _ui.value.channel?.room
        val remainingSaved = RoomBook.remove(_ui.value.savedRooms, room)
        if (room != null && remainingSaved != _ui.value.savedRooms) {
            prefs.savedRooms = remainingSaved
        }
        // Excluir sempre volta para a Home (se houver outras salas ativas, ficam no banner).
        _ui.update { ui ->
            val remaining = ui.channels.filterNot { it.key == targetKey }
            ui.copy(
                savedRooms = remainingSaved,
                screen = Screen.HOME,
                minimized = remaining.isNotEmpty(),
                channel = if (ui.channel?.key == targetKey) remaining.lastOrNull() else ui.channel,
                channels = remaining,
            )
        }
    }

    // ---------- Descoberta Wi-Fi ----------

    fun startWifiDiscovery() {
        stopWifiDiscovery()
        _ui.update { it.copy(discovery = DiscoveryUi(searching = true)) }
        discoveryJob = viewModelScope.launch {
            try {
                val hosts = WifiDiscovery.discover(getApplication(), Discovery.DISCOVER_TIMEOUT_MS) { host ->
                    _ui.update { ui ->
                        if (ui.discovery.hosts.none { it.key == host.key }) {
                            ui.copy(discovery = ui.discovery.copy(hosts = ui.discovery.hosts + host))
                        } else ui
                    }
                }
                _ui.update { ui ->
                    val merged = (ui.discovery.hosts + hosts).distinctBy { it.key }
                    ui.copy(discovery = ui.discovery.copy(searching = false, hosts = merged, error = null))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _ui.update {
                    it.copy(discovery = it.discovery.copy(searching = false, error = "Não foi possível buscar canais na rede."))
                }
            }
        }
    }

    fun stopWifiDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _ui.update {
            if (it.discovery.searching) it.copy(discovery = it.discovery.copy(searching = false)) else it
        }
    }

    // ---------- Bluetooth pareado ----------

    fun refreshPairedDevices() {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            _ui.update {
                it.copy(
                    pairedDevices = emptyList(),
                    pairedDevicesLoaded = true,
                    pairedDevicesError = "Bluetooth indisponível neste aparelho.",
                )
            }
            return
        }
        try {
            val list = adapter.bondedDevices.orEmpty()
                .mapNotNull { device ->
                    val address = runCatching { device.address }.getOrNull() ?: return@mapNotNull null
                    val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: address
                    PairedDevice(address, name)
                }
                .sortedBy { it.name.lowercase() }
            _ui.update {
                it.copy(pairedDevices = list, pairedDevicesLoaded = true, pairedDevicesError = null)
            }
        } catch (_: SecurityException) {
            _ui.update {
                it.copy(
                    pairedDevices = emptyList(),
                    pairedDevicesLoaded = true,
                    pairedDevicesError = "Permita o acesso ao Bluetooth para ver os aparelhos pareados.",
                )
            }
        } catch (_: Exception) {
            _ui.update {
                it.copy(
                    pairedDevices = emptyList(),
                    pairedDevicesLoaded = true,
                    pairedDevicesError = "Não foi possível listar os aparelhos pareados.",
                )
            }
        }
    }

    fun resetPairedDevices() {
        _ui.update { it.copy(pairedDevices = emptyList(), pairedDevicesLoaded = false, pairedDevicesError = null) }
    }

    override fun onCleared() {
        // Não encerra o canal: apenas solta a ligação com o serviço em primeiro plano.
        discoveryJob?.cancel()
        cancelServerTest()
        networkCallback?.let { runCatching { connectivity?.unregisterNetworkCallback(it) } }
        networkCallback = null
        connectivityJob?.cancel()
        connectivityJob = null
        unbindService()
        super.onCleared()
    }
}
