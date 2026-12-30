package app.radinho.ptt.transport

import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.ClientMessage
import app.radinho.ptt.protocol.Messages
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.protocol.Validation
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Participante autenticado (após hello) com a origem da conexão ("wifi", "bt", "host"). */
data class RosterPeer(val id: Int, val name: String, val tag: String? = null)

/**
 * Hub local unificado para Wi‑Fi (TCP) e Bluetooth (RFCOMM).
 * Regras do protocolo v1: hello/welcome, presença, limite de 8, floor de 350 ms,
 * busy limitado a 1 aviso/250 ms, relay sem eco, ping/pong, remoção ao desconectar.
 *
 * Backpressure: cada peer tem fila de controle (prioridade) e fila de áudio curta com
 * writer próprio. O relay nunca espera I/O de terceiros: áudio é descartado se a fila
 * do receptor lotar e mensagens de controle que não couberem removem o peer lento.
 */
class LocalHub(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val helloTimeoutMs: Long = Messages.HELLO_TIMEOUT_MS,
    private val random: Random = Random.Default,
    private val onRosterChanged: ((version: Long, roster: List<RosterPeer>) -> Unit)? = null,
) {
    private class Peer(val id: Int, val name: String, val link: HubLink, val tag: String? = null) {
        val control = Channel<ByteArray>(CONTROL_QUEUE_CAPACITY)
        val audio = Channel<ByteArray>(AUDIO_QUEUE_CAPACITY)
        @Volatile
        var closed: Boolean = false
        @Volatile
        var lastBusyAt: Long = Long.MIN_VALUE / 2
    }

    private data class RosterSnapshot(
        val targets: List<Peer>,
        val json: ByteArray,
        val roster: List<RosterPeer>,
        val version: Long,
    )

    private val mutex = Mutex()
    private val peers = LinkedHashMap<Int, Peer>()
    private var floorOwner: Int? = null
    private var lastFloorAt: Long = 0L
    // Versão monotônica do roster, incrementada dentro do mesmo mutex que captura o snapshot.
    private var rosterVersion = 0L

    /** Atende uma conexão até ela encerrar; erros de um cliente não afetam os demais. */
    suspend fun handle(link: HubLink, tag: String? = null) {
        var peer: Peer? = null
        try {
            val first = readFirstWithTimeout(link)
            if (first == null) {
                runCatching { link.close() }
                return
            }
            val hello = parseHello(first)
            if (hello == null) {
                writeBestEffort(link, Messages.error("bad_hello", "Envie hello primeiro").toByteArray(Charsets.UTF_8))
                runCatching { link.close() }
                return
            }
            val joined = mutex.withLock {
                if (peers.size >= Validation.MAX_PARTICIPANTS) {
                    null
                } else {
                    val id = Validation.allocateId(hello.id, peers.keys, random)
                    val p = Peer(id, hello.name, link, tag)
                    peers[id] = p
                    p
                }
            }
            if (joined == null) {
                writeBestEffort(link, Messages.error("room_full", "Canal cheio").toByteArray(Charsets.UTF_8))
                runCatching { link.close() }
                return
            }
            peer = joined
            // Sempre welcome antes de presence (inclusive para quem entrou).
            if (!enqueueControl(joined, Messages.welcome(joined.id).toByteArray(Charsets.UTF_8))) {
                removePeer(joined)
                return
            }
            broadcastPresence()

            coroutineScope {
                val writer = launch { writerLoop(joined) }
                try {
                    while (!joined.closed) {
                        val frame = link.read() ?: break
                        handleFrame(joined, frame)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Conexão quebrada/encerrada: o finally limpa o participante.
                } finally {
                    removePeer(joined)
                    writer.cancel()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Erros isolados de um cliente não derrubam os demais.
        } finally {
            runCatching { link.close() }
            peer?.let { removePeer(it) }
        }
    }

    /**
     * Primeiro quadro (hello) com watchdog: streams bloqueantes não são interrompidos por
     * timeout cooperativo, então fechamos o link de verdade ao estourar o prazo.
     */
    private suspend fun readFirstWithTimeout(link: HubLink): ByteArray? = coroutineScope {
        val watchdog = launch {
            delay(helloTimeoutMs)
            runCatching { link.close() }
        }
        try {
            link.read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } finally {
            watchdog.cancel()
        }
    }

    private suspend fun writeBestEffort(link: HubLink, payload: ByteArray) {
        try {
            link.write(payload)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // conexão já caiu
        }
    }

    private fun parseHello(frame: ByteArray): ClientMessage.Hello? {
        if (!isJsonFrame(frame)) return null
        // parseClientMessage exige v == 1; ausente/divergente vira bad_hello.
        return Messages.parseClientMessage(frame.toString(Charsets.UTF_8)) as? ClientMessage.Hello
    }

    /** Writer exclusivo do peer: controle tem prioridade sobre áudio. */
    private suspend fun writerLoop(peer: Peer) {
        try {
            while (!peer.closed) {
                val control = peer.control.tryReceive().getOrNull()
                val payload: ByteArray = if (control != null) {
                    control
                } else {
                    val selected = select<ByteArray?> {
                        peer.control.onReceiveCatching { it.getOrNull() }
                        peer.audio.onReceiveCatching { it.getOrNull() }
                    }
                    if (selected == null) {
                        if (peer.closed) return
                        val fallback = peer.control.tryReceive().getOrNull()
                            ?: peer.audio.tryReceive().getOrNull()
                            ?: return
                        fallback
                    } else {
                        selected
                    }
                }
                try {
                    peer.link.write(payload)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    removePeer(peer)
                    return
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            removePeer(peer)
        }
    }

    private fun enqueueControl(peer: Peer, payload: ByteArray): Boolean {
        if (peer.closed) return false
        return peer.control.trySend(payload).isSuccess
    }

    private fun enqueueAudio(peer: Peer, payload: ByteArray): Boolean {
        if (peer.closed) return false
        if (peer.audio.trySend(payload).isSuccess) return true
        // Fila de áudio cheia: descarta o quadro MAIS ANTIGO e mantém o mais recente (tempo real).
        peer.audio.tryReceive()
        return peer.audio.trySend(payload).isSuccess
    }

    private suspend fun handleFrame(peer: Peer, frame: ByteArray) {
        if (AudioPacket.isAudio(frame)) {
            handleAudio(peer, frame)
            return
        }
        if (!isJsonFrame(frame)) return
        when (Messages.parseClientMessage(frame.toString(Charsets.UTF_8))) {
            ClientMessage.Ping -> {
                if (!enqueueControl(peer, Messages.pong().toByteArray(Charsets.UTF_8))) removePeer(peer)
            }
            else -> Unit // hello repetido e mensagens desconhecidas são ignorados
        }
    }

    private suspend fun handleAudio(peer: Peer, frame: ByteArray) {
        val now = clock()
        var relay: ByteArray? = null
        var targets: List<Peer> = emptyList()
        var sendBusy = false
        var busyTarget: Peer? = null

        mutex.withLock {
            if (peers[peer.id] !== peer) return
            val current = floorOwner
            if (current != null && now - lastFloorAt > Messages.FLOOR_TIMEOUT_MS) {
                floorOwner = null
            }
            if (floorOwner == null || floorOwner == peer.id) {
                floorOwner = peer.id
                lastFloorAt = now
                // Sobrescreve o senderId com o id autenticado e nunca devolve ao remetente.
                relay = AudioPacket.withSenderId(frame, peer.id)
                targets = peers.values.filter { it.id != peer.id }
            } else {
                if (now - peer.lastBusyAt >= Messages.BUSY_THROTTLE_MS) {
                    peer.lastBusyAt = now
                    sendBusy = true
                    busyTarget = peer
                }
            }
        }

        val payload = relay
        if (payload != null) {
            // Não bloqueia em I/O: se a fila do receptor estiver cheia, o quadro é descartado.
            for (target in targets) enqueueAudio(target, payload)
        } else if (sendBusy) {
            val target = busyTarget ?: return
            if (!enqueueControl(target, Messages.busy().toByteArray(Charsets.UTF_8))) {
                removePeer(target)
            }
        }
    }

    private suspend fun broadcastPresence() {
        val (targets, json, roster, version) = mutex.withLock {
            val list = peers.values.toList()
            val peerInfos = list.map { PeerInfo(it.id, it.name) }
            val tagged = list.map { RosterPeer(it.id, it.name, it.tag) }
            rosterVersion += 1
            RosterSnapshot(list, Messages.presence(peerInfos).toByteArray(Charsets.UTF_8), tagged, rosterVersion)
        }
        runCatching { onRosterChanged?.invoke(version, roster) }
        if (targets.isEmpty()) return
        val failed = ArrayList<Peer>()
        for (target in targets) {
            // Controle tem prioridade; se nem o controle couber, o peer é removido/fechado.
            if (!enqueueControl(target, json)) failed.add(target)
        }
        for (target in failed) removePeer(target)
    }

    private suspend fun removePeer(peer: Peer) {
        val removed = mutex.withLock {
            val existed = peers[peer.id] === peer
            if (existed) {
                peers.remove(peer.id)
                if (floorOwner == peer.id) floorOwner = null
            }
            existed
        }
        peer.closed = true
        peer.control.close()
        peer.audio.close()
        runCatching { peer.link.close() }
        if (removed) broadcastPresence()
    }

    companion object {
        const val CONTROL_QUEUE_CAPACITY = 32
        const val AUDIO_QUEUE_CAPACITY = 6 // ~120 ms de áudio; acima disso descarta o mais antigo

        fun isJsonFrame(frame: ByteArray): Boolean =
            frame.isNotEmpty() && frame[0].toInt() == '{'.code
    }
}
