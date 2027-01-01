package app.radinho.ptt.transport

import android.content.Context
import android.os.SystemClock
import app.radinho.ptt.audio.AudioCapture
import app.radinho.ptt.audio.AudioPlayer
import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.G711
import app.radinho.ptt.protocol.Messages
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.protocol.ServerMessage
import app.radinho.ptt.service.ReconnectPolicy
import app.radinho.ptt.ui.ChannelPhase
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.SessionState
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

data class SessionConfig(
    val mode: Mode,
    val name: String,
    val room: String? = null,
    val ownerKey: String? = null,
    val initialId: Int,
    val isHost: Boolean = false,
    /** Reconexão automática interna do WebSocket (manual = true; Automático controla por fora). */
    val autoReconnect: Boolean = true,
)

/**
 * Máquina de estados compartilhada por TCP, Bluetooth, loopback (host local) e WebSocket.
 * - Streaming ao vivo: cada quadro capturado é enviado na hora; o primeiro quadro recebido
 *   já entra na fila do AudioTrack e liga o indicador de fala.
 * - Nenhum quadro de 20 ms atualiza o StateFlow: só início/fim de fala, presença, conexão e erro.
 * - No modo Internet, queda de rede entra em reconexão automática com backoff curto,
 *   reenviando hello com a mesma sala/nome/id e mantendo o serviço ativo.
 */
class ChannelSession(
    private val scope: CoroutineScope,
    private val transportFactory: () -> ClientTransport,
    private val config: SessionConfig,
    context: Context,
    private val onState: (SessionState) -> Unit,
    private val onEnded: (String) -> Unit,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private sealed interface JoinOutcome {
        data object Ready : JoinOutcome
        data class Fatal(val message: String) : JoinOutcome
        data class Failed(val message: String) : JoinOutcome
    }

    private val appContext = context.applicationContext
    private val reconnectEnabled: Boolean
        get() = config.autoReconnect && ReconnectPolicy.isReconnectable(config.mode)
    private val _state = MutableStateFlow(SessionState(myName = config.name))
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val ended = AtomicBoolean(false)
    @Volatile
    private var closed = false
    @Volatile
    private var myId: Int = config.initialId
    @Volatile
    private var currentName: String = config.name
    @Volatile
    private var transport: ClientTransport? = null
    @Volatile
    private var lastRemoteAt: Long = 0L
    private var seq: Int = 0

    private var runJob: Job? = null
    private var tickerJob: Job? = null
    private var sendJob: Job? = null
    private var noticeJob: Job? = null

    private var player: AudioPlayer? = null
    private var capture: AudioCapture? = null
    private var micReady = false
    private var playerReady = false
    private var playbackWarningShown = false
    @Volatile
    private var playbackMuted = false
    @Volatile
    private var directTargetId: Int? = null

    // Pool de buffers para o caminho de captura não alocar por quadro.
    private val freeBuffers = Channel<ByteArray>(BUFFER_POOL)
    private val sendQueue = Channel<ByteArray>(SEND_QUEUE_CAPACITY)

    fun start() {
        val playerInstance = AudioPlayer()
        playerReady = playerInstance.prepare()
        // Aplica o mute desejado mesmo que tenha sido definido antes de a sessão iniciar.
        playerInstance.setMuted(playbackMuted)
        player = playerInstance

        val captureInstance = AudioCapture(appContext)
        micReady = captureInstance.prepare()
        captureInstance.setCallbacks(
            onFrame = { pcm -> onPcmFrame(pcm) },
            onError = { error -> onCaptureError(error) },
        )
        capture = captureInstance

        repeat(BUFFER_POOL) { freeBuffers.trySend(ByteArray(AudioPacket.SIZE)) }
        sendJob = scope.launch(Dispatchers.IO) { sendLoop() }
        tickerJob = scope.launch { tickerLoop() }
        runJob = scope.launch { run() }
        if (!playerReady) {
            showNotice("Saída de áudio indisponível neste aparelho.", 3000L)
        }
    }

    fun toggleTalking() {
        if (_state.value.transmitting) stopTalking() else startTalking()
    }

    /**
     * Define o participante que receberá o áudio privado (null = falar com a sala toda).
     * Só aceita alguém presente na sala; destino inválido limpa a seleção.
     */
    fun setDirectTarget(peerId: Int?) {
        if (closed || ended.get()) return
        val st = _state.value
        val candidate = peerId?.takeIf { id ->
            id != 0 && id != st.myId && st.peers.any { it.id == id }
        }
        if (candidate == directTargetId && candidate == st.directTargetId) return
        if (st.transmitting) stopTalking()
        directTargetId = candidate
        update { it.copy(directTargetId = candidate) }
        // Avisa o relay/hub; ele valida o destino e descarta áudio direto se ele sumir.
        val payload = Messages.directTarget(candidate).toByteArray(Charsets.UTF_8)
        scope.launch(Dispatchers.IO) {
            runCatching { transport?.send(payload) }
        }
    }

    /** Atualiza o próprio nome na sala atual (e nas próximas reconexões) sem sair. */
    fun setName(name: String) {
        val clean = app.radinho.ptt.protocol.Validation.sanitizeName(name, app.radinho.ptt.protocol.Validation.MAX_NAME_LENGTH, "")
        if (clean.isBlank() || clean == currentName) return
        currentName = clean
        val selfId = myId
        update { st ->
            st.copy(
                myName = clean,
                peers = st.peers.map { if (it.id == selfId) it.copy(name = clean) else it },
            )
        }
        sendJsonControl(Messages.rename(clean))
    }

    /** Comandos do proprietário da sala. */
    fun kickPeer(peerId: Int) {
        removePeerLocally(peerId)
        sendJsonControl(Messages.kick(peerId))
    }

    fun blockPeer(peerId: Int) {
        removePeerLocally(peerId)
        sendJsonControl(Messages.block(peerId))
    }

    private fun removePeerLocally(peerId: Int) {
        if (closed || ended.get()) return
        update { st ->
            st.copy(
                peers = st.peers.filterNot { it.id == peerId },
                directTargetId = if (st.directTargetId == peerId) null else st.directTargetId,
                remoteSpeakerId = if (st.remoteSpeakerId == peerId) null else st.remoteSpeakerId,
                receiving = if (st.remoteSpeakerId == peerId) false else st.receiving,
                receivingDirect = if (st.remoteSpeakerId == peerId) false else st.receivingDirect,
            )
        }
    }
    /** Envia o comando de exclusão e aguarda brevemente o envio antes da limpeza local. */
    fun deleteRoom() {
        if (closed || ended.get()) return
        val payload = Messages.deleteRoom().toByteArray(Charsets.UTF_8)
        runCatching {
            runBlocking {
                withTimeoutOrNull(300L) { transport?.send(payload) }
            }
        }
    }

    private fun sendJsonControl(payloadText: String) {
        if (closed || ended.get()) return
        val payload = payloadText.toByteArray(Charsets.UTF_8)
        scope.launch(Dispatchers.IO) { runCatching { transport?.send(payload) } }
    }

    /** Mudo/restaura a reprodução (perda de foco de áudio). Vale também para antes de start(). */
    fun setPlaybackMuted(muted: Boolean) {
        playbackMuted = muted
        player?.setMuted(muted)
    }

    fun startTalking() {
        if (closed || ended.get()) return
        val st = _state.value
        if (st.phase != ChannelPhase.ACTIVE || st.reconnecting || st.receiving || st.transmitting) return
        if (!micReady || capture == null) {
            showNotice("Permita o acesso ao microfone para falar.")
            return
        }
        // Estado e captura disparam juntos no mesmo toque; o worker inicia a gravação em seguida.
        update {
            it.copy(
                transmitting = true,
                notice = null,
                lastSpeakerName = currentName,
                lastSpokeAt = System.currentTimeMillis(),
            )
        }
        if (!capture!!.start()) {
            update { it.copy(transmitting = false) }
            showNotice("Microfone indisponível.")
        }
    }

    fun stopTalking() {
        if (!_state.value.transmitting) return
        capture?.stop()
        if (!closed) update { it.copy(transmitting = false) }
    }

    private fun onPcmFrame(pcm: ShortArray) {
        if (closed || !_state.value.transmitting) return
        // Buffer do pool: se todos estiverem em uso, descarta o quadro (baixa latência).
        val buffer = freeBuffers.tryReceive().getOrNull() ?: return
        G711.encode(pcm, 0, buffer, AudioPacket.HEADER_SIZE, AudioPacket.ULAW_SAMPLES)
        val frameSeq = seq
        seq = (seq + 1) and 0xFFFF
        val packetType = if (directTargetId != null) AudioPacket.TYPE_AUDIO_DIRECT else AudioPacket.TYPE_AUDIO
        AudioPacket.writeHeader(buffer, myId, frameSeq, packetType)
        if (!sendQueue.trySend(buffer).isSuccess) {
            val oldest = sendQueue.tryReceive().getOrNull()
            if (oldest != null) freeBuffers.trySend(oldest)
            if (!sendQueue.trySend(buffer).isSuccess) freeBuffers.trySend(buffer)
        }
    }

    private suspend fun sendLoop() {
        try {
            for (packet in sendQueue) {
                try {
                    val current = transport
                    if (!closed && current != null) current.send(packet)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (!closed && !reconnectEnabled) {
                        scope.launch(Dispatchers.Main.immediate) {
                            endWith(NetworkErrors.describeDisconnect(config.mode))
                        }
                        break
                    }
                    // No modo Internet, descarta o quadro e segue: o laço de recebimento detecta
                    // a queda do WebSocket e inicia a reconexão automaticamente.
                } finally {
                    freeBuffers.trySend(packet)
                }
            }
        } catch (e: CancellationException) {
            throw e
        }
    }

    private fun clearSendQueue() {
        while (true) {
            val item = sendQueue.tryReceive().getOrNull() ?: break
            freeBuffers.trySend(item)
        }
    }

    private fun stopCaptureAndClearQueue() {
        capture?.stop()
        clearSendQueue()
    }

    private fun onCaptureError(error: Throwable) {
        if (closed) return
        scope.launch(Dispatchers.Main.immediate) {
            if (closed) return@launch
            capture?.stop()
            if (_state.value.transmitting) {
                update { it.copy(transmitting = false) }
                showNotice("Não foi possível capturar o áudio.")
            }
        }
    }

    private suspend fun run() {
        try {
            var attempt = 0
            var reconnecting = false
            var everConnected = false
            while (!closed) {
                if (reconnecting) {
                    update {
                        it.copy(
                            phase = ChannelPhase.CONNECTING,
                            reconnecting = true,
                            transmitting = false,
                            receiving = false,
                            receivingDirect = false,
                            remoteSpeakerId = null,
                            directTargetId = null,
                            peers = emptyList(),
                            ownerId = null,
                        )
                    }
                    directTargetId = null
                }
                val currentTransport = transportFactory()
                transport = currentTransport
                val outcome = attemptJoin(currentTransport)
                if (closed) return
                when (outcome) {
                    is JoinOutcome.Ready -> {
                        attempt = 0
                        reconnecting = false
                        everConnected = true
                        val fatal = receiveLoop(currentTransport)
                        if (closed) return
                        stopCaptureAndClearQueue()
                        if (fatal != null) {
                            endWith(fatal)
                            return
                        }
                        runCatching { currentTransport.close() }
                        if (transport === currentTransport) transport = null
                        if (!reconnectEnabled) {
                            endWith(NetworkErrors.describeDisconnect(config.mode))
                            return
                        }
                        // Internet: rede caiu (ex.: handover Wi-Fi ↔ 4G). Mantém o canal e reconecta.
                        reconnecting = true
                        update {
                            it.copy(
                                phase = ChannelPhase.CONNECTING,
                                reconnecting = true,
                                peers = emptyList(),
                            ownerId = null,
                                receiving = false,
                                receivingDirect = false,
                                remoteSpeakerId = null,
                                directTargetId = null,
                                transmitting = false,
                            )
                        }
                        directTargetId = null
                    }
                    is JoinOutcome.Fatal -> {
                        if (!closed) endWith(outcome.message)
                        return
                    }
                    is JoinOutcome.Failed -> {
                        runCatching { currentTransport.close() }
                        if (transport === currentTransport) transport = null
                        // Falha na primeira entrada mostra erro amigável e encerra; só um canal
                        // já estabelecido que cai (rede móvel/handover) entra em reconexão.
                        if (!reconnectEnabled || !everConnected) {
                            endWith(outcome.message)
                            return
                        }
                        reconnecting = true
                        update {
                            it.copy(
                                phase = ChannelPhase.CONNECTING,
                                reconnecting = true,
                                peers = emptyList(),
                            ownerId = null,
                                receiving = false,
                                receivingDirect = false,
                                remoteSpeakerId = null,
                                directTargetId = null,
                                transmitting = false,
                            )
                        }
                        directTargetId = null
                    }
                }
                if (closed) return
                val waitMs = ReconnectPolicy.delayForAttempt(attempt)
                attempt++
                delay(waitMs)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (!closed && !ended.get()) {
                endWith(NetworkErrors.describeDisconnect(config.mode))
            }
        }
    }

    private suspend fun attemptJoin(t: ClientTransport): JoinOutcome {
        try {
            val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                t.connect()
                true
            }
            if (connected == null) {
                runCatching { t.close() }
                return JoinOutcome.Failed(NetworkErrors.describeConnectError(SocketTimeoutException("timeout"), config.mode))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { t.close() }
            return JoinOutcome.Failed(NetworkErrors.describeConnectError(e, config.mode))
        }
        if (closed) {
            runCatching { t.close() }
            return JoinOutcome.Failed(NetworkErrors.describeDisconnect(config.mode))
        }

        try {
            // Reenvia o id já adotado no welcome (na primeira entrada é o config.initialId).
            t.send(Messages.hello(myId, currentName, config.room, config.ownerKey).toByteArray(Charsets.UTF_8))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return JoinOutcome.Failed(NetworkErrors.describeConnectError(e, config.mode))
        }

        // Watchdog fecha o transporte ao estourar o prazo (funciona também em TCP/RFCOMM).
        return when (
            val res = JoinHandshake.awaitWelcome(
                transport = t,
                timeoutMs = Messages.HELLO_TIMEOUT_MS,
                timeoutMessage = NetworkErrors.describeHandshakeTimeout(config.mode),
                disconnectMessage = NetworkErrors.describeDisconnect(config.mode),
                onWelcome = { id ->
                    myId = id
                    update {
                        it.copy(
                            myId = id,
                            phase = ChannelPhase.WAITING,
                            reconnecting = false,
                            peers = listOf(PeerInfo(id, currentName)),
                        )
                    }
                },
            )
        ) {
            is JoinHandshake.Result.Welcome -> JoinOutcome.Ready
            is JoinHandshake.Result.Fatal -> JoinOutcome.Fatal(res.message)
            is JoinHandshake.Result.Failed -> JoinOutcome.Failed(res.message)
        }
    }

    /** Retorna null em queda inesperada; retorna mensagem em erro fatal do servidor. */
    private suspend fun receiveLoop(t: ClientTransport): String? {
        while (!closed) {
            val frame = try {
                t.receive()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return null
            if (AudioPacket.isAudio(frame)) {
                onRemoteAudio(frame)
                continue
            }
            if (!LocalHub.isJsonFrame(frame)) continue
            when (val msg = Messages.parseServerMessage(frame.toString(Charsets.UTF_8))) {
                is ServerMessage.Presence -> onPresence(msg.peers, msg.ownerId, msg.removed)
                is ServerMessage.Busy -> onBusy()
                is ServerMessage.ErrorMsg -> return Messages.errorMessageFor(msg.code, msg.message)
                else -> Unit // welcome repetido, pong e desconhecidas são ignorados
            }
        }
        return null
    }

    private fun onPresence(peers: List<PeerInfo>, ownerId: Int?, removed: List<Int> = emptyList()) {
        val selfId = myId
        val removedSet = removed.toSet()
        val incoming = peers.filter { it.id != 0 && it.id !in removedSet }.distinctBy { it.id }
        val incomingById = incoming.associateBy { it.id }
        val incomingOnlineNames = incoming.filter { it.online && it.id != selfId }.map { it.name }.toSet()
        val merged = ArrayList<PeerInfo>(incoming.size + 4)
        val addedIds = HashSet<Int>()
        // Preserva a ordem dos participantes já conhecidos; quem ficou inativo vira offline.
        for (old in _state.value.peers) {
            if (old.id == selfId || old.id in removedSet) continue
            // Evita "eu offline" duplicado de conexões antigas com o mesmo nome.
            if (!old.online && old.name == currentName) continue
            val now = incomingById[old.id]
            if (now != null) {
                if (addedIds.add(now.id)) merged.add(now.copy(online = now.online))
            } else if (old.name !in incomingOnlineNames) {
                if (addedIds.add(old.id)) merged.add(old.copy(online = false))
            }
        }
        for (p in incoming) {
            if (p.id in removedSet) continue
            if (addedIds.add(p.id)) merged.add(if (p.id == selfId) p.copy(online = true, name = currentName) else p)
        }
        if (merged.none { it.id == selfId }) {
            merged.add(PeerInfo(selfId, currentName, online = true))
        }
        val onlineOthers = merged.count { it.id != selfId && it.online }
        val phase = if (onlineOthers > 0) ChannelPhase.ACTIVE else ChannelPhase.WAITING
        val targetStillHere = directTargetId?.let { id -> merged.any { it.id == id && it.online } } == true
        if (!targetStillHere) directTargetId = null
        update { current ->
            val speakerStillHere = current.remoteSpeakerId?.let { id -> merged.any { it.id == id && it.online } } == true
            current.copy(
                peers = merged,
                phase = phase,
                reconnecting = false,
                receiving = if (speakerStillHere) current.receiving else false,
                receivingDirect = if (speakerStillHere) current.receivingDirect else false,
                remoteSpeakerId = if (speakerStillHere) current.remoteSpeakerId else null,
                directTargetId = if (targetStillHere) directTargetId else null,
                ownerId = ownerId,
            )
        }
    }

    private fun onRemoteAudio(packet: ByteArray) {
        val senderId = AudioPacket.senderIdOf(packet)
        if (senderId == 0 || senderId == myId) return // semi-duplex: nunca toca o próprio áudio
        val direct = AudioPacket.isDirect(packet)
        val nowMs = clock()
        lastRemoteAt = nowMs
        val st = _state.value
        val newTalk = !st.receiving || st.remoteSpeakerId != senderId || st.receivingDirect != direct
        if (newTalk) {
            // Primeiro quadro do turno: limpa resíduo e já coloca o quadro para tocar.
            player?.onNewTalk()
            if (st.transmitting) {
                capture?.stop()
                clearSendQueue()
            }
            player?.enqueue(packet)
            if (!playerReady && !playbackWarningShown) {
                playbackWarningShown = true
                showNotice("Não foi possível reproduzir o áudio neste aparelho.", 3000L)
            }
            val senderName = st.peers.firstOrNull { p -> p.id == senderId }?.name ?: "Alguém"
            update {
                it.copy(
                    receiving = true,
                    receivingDirect = direct,
                    remoteSpeakerId = senderId,
                    transmitting = false,
                    lastSpeakerName = senderName,
                    lastSpokeAt = System.currentTimeMillis(),
                )
            }
        } else {
            player?.enqueue(packet)
        }
    }

    private fun onBusy() {
        if (!_state.value.transmitting) return
        capture?.stop()
        clearSendQueue()
        update { it.copy(transmitting = false) }
        showNotice("Canal ocupado — solte e tente novamente", 2500L)
    }

    private suspend fun tickerLoop() {
        while (scope.isActive && !closed) {
            delay(TICK_MS)
            if (closed) break
            val st = _state.value
            if (st.receiving && clock() - lastRemoteAt > SPEECH_HANGOVER_MS) {
                update { it.copy(receiving = false, receivingDirect = false, remoteSpeakerId = null) }
            }
        }
    }

    private fun showNotice(text: String, durationMs: Long = 2500L) {
        noticeJob?.cancel()
        update { it.copy(notice = text) }
        noticeJob = scope.launch {
            delay(durationMs)
            update { if (it.notice == text) it.copy(notice = null) else it }
        }
    }

    private fun update(transform: (SessionState) -> SessionState) {
        while (true) {
            val current = _state.value
            val next = transform(current)
            if (next == current) return
            if (_state.compareAndSet(current, next)) {
                onState(next)
                return
            }
        }
    }

    private fun endWith(message: String) {
        if (!ended.compareAndSet(false, true)) return
        closed = true
        runCatching { capture?.stop() }
        onEnded(message)
    }

    /** Encerramento pelo usuário (ou limpeza): libera tudo sem disparar onEnded. */
    /** Aviso explícito de saída: o servidor remove o participante do roster. */
    fun leave() {
        if (!closed) {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(200L) {
                        transport?.send(Messages.leave().toByteArray(Charsets.UTF_8))
                    }
                }
            }
        }
        close()
    }

    /** Ping silencioso para manter a conexão viva (NAT/operadora). */
    fun ping() = sendJsonControl(Messages.ping())

    fun close() {
        closed = true
        ended.set(true)
        runJob?.cancel()
        tickerJob?.cancel()
        sendJob?.cancel()
        noticeJob?.cancel()
        sendQueue.close()
        freeBuffers.close()
        runCatching { capture?.release() }
        capture = null
        runCatching { player?.release() }
        player = null
        runCatching { transport?.close() }
        transport = null
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        private const val TICK_MS = 60L
        private const val BUFFER_POOL = 8
        private const val SEND_QUEUE_CAPACITY = 12
        // Tolerância de silêncio de rede antes de encerrar o turno visual/áudio (evita cortes por jitter).
        private const val SPEECH_HANGOVER_MS = 800L
    }
}
