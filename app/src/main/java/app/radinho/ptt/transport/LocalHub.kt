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
 * Regras do protocolo v1: hello/welcome, presença, limite de 16, floor de 350 ms,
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
    /** Sala do hub: se definida, só aceita hello com o mesmo código de 6 dígitos. */
    private val room: String? = null,
) {
    private class Peer(val id: Int, var name: String, val link: HubLink, val tag: String? = null) {
        val control = Channel<ByteArray>(CONTROL_QUEUE_CAPACITY)
        val audio = Channel<ByteArray>(AUDIO_QUEUE_CAPACITY)
        @Volatile
        var closed: Boolean = false
        @Volatile
        var lastBusyAt: Long = Long.MIN_VALUE / 2
        /** Destino do áudio direto (tipo 0x03); null = falar para o canal toda. */
        @Volatile
        var dmTarget: Int? = null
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
    private var ownerId: Int? = null
    private var ownerKey: String? = null
    private val blockedIds = HashSet<Int>()
    private val blockedNames = HashSet<String>()
    private var deletingRoom = false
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
            if ((hello.room ?: null) != room) {
                // Isolamento de salas no Automático local: código diferente é rejeitado.
                writeBestEffort(link, Messages.error("bad_room", "Código de canal inválido").toByteArray(Charsets.UTF_8))
                runCatching { link.close() }
                return
            }
            val isBlocked = mutex.withLock {
                hello.name in blockedNames || (hello.id != null && hello.id in blockedIds)
            }
            if (isBlocked) {
                writeBestEffort(link, Messages.error("blocked", "Você foi bloqueado neste canal").toByteArray(Charsets.UTF_8))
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
                    if (ownerKey == null) {
                        if (hello.ownerKey != null) {
                            ownerKey = hello.ownerKey
                            ownerId = id
                        } else if (ownerId == null) {
                            ownerId = id
                        }
                    } else if (hello.ownerKey != null && hello.ownerKey == ownerKey) {
                        ownerId = id
                    }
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
            if (!enqueueControl(joined, Messages.welcome(joined.id, room).toByteArray(Charsets.UTF_8))) {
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
        when (val msg = Messages.parseClientMessage(frame.toString(Charsets.UTF_8))) {
            is ClientMessage.DirectTarget -> setDirectTarget(peer, msg.to)
            is ClientMessage.Rename -> renamePeer(peer, msg.name)
            is ClientMessage.Kick -> ownerAction(peer, msg.target, block = false)
            is ClientMessage.Block -> ownerAction(peer, msg.target, block = true)
            is ClientMessage.DeleteRoom -> ownerDeleteRoom(peer)
            ClientMessage.Ping -> {
                if (!enqueueControl(peer, Messages.pong().toByteArray(Charsets.UTF_8))) removePeer(peer)
            }
            else -> Unit // hello repetido e mensagens desconhecidas são ignorados
        }
    }

    private suspend fun renamePeer(peer: Peer, name: String) {
        val changed = mutex.withLock {
            if (peers[peer.id] !== peer) return@withLock false
            if (peer.name == name) false else {
                peer.name = name
                true
            }
        }
        if (changed) broadcastPresence()
    }

    private suspend fun ownerAction(owner: Peer, targetId: Int, block: Boolean) {
        var target: Peer? = null
        val allowed = mutex.withLock {
            if (peers[owner.id] !== owner) return@withLock false
            if (ownerId != owner.id) return@withLock false
            val t = peers[targetId]
            if (t != null && t !== owner) {
                if (block) {
                    blockedIds.add(t.id)
                    blockedNames.add(t.name)
                }
                target = t
            }
            true
        }
        if (!allowed) {
            enqueueControl(owner, Messages.error("not_owner", "Apenas o proprietário pode fazer isso").toByteArray(Charsets.UTF_8))
            return
        }
        val t = target ?: return
        val code = if (block) "blocked" else "kicked"
        val message = if (block) "Você foi bloqueado neste canal pelo proprietário" else "Você foi removido do canal pelo proprietário"
        writeBestEffort(t.link, Messages.error(code, message).toByteArray(Charsets.UTF_8))
        removePeer(t)
    }

    private suspend fun ownerDeleteRoom(owner: Peer) {
        val allowed = mutex.withLock { ownerId == owner.id && peers[owner.id] === owner }
        if (!allowed) {
            enqueueControl(owner, Messages.error("not_owner", "Apenas o proprietário pode fazer isso").toByteArray(Charsets.UTF_8))
            return
        }
        deletingRoom = true
        val targets = mutex.withLock { ownerId = null; ownerKey = null; peers.values.toList() }
        val payload = Messages.error("room_deleted", "O canal foi encerrado pelo proprietário").toByteArray(Charsets.UTF_8)
        for (t in targets) {
            writeBestEffort(t.link, payload)
            removePeer(t)
        }
        deletingRoom = false
    }

    /** Define (ou limpa) o destino do áudio direto. Destino inexistente/igual a si = limpa. */
    private suspend fun setDirectTarget(peer: Peer, to: Int) {
        mutex.withLock {
            if (peers[peer.id] !== peer) return
            peer.dmTarget = if (to != 0 && to != peer.id && peers.containsKey(to)) to else null
        }
    }

    private suspend fun handleAudio(peer: Peer, frame: ByteArray) {
        val now = clock()
        val direct = AudioPacket.isDirect(frame)
        var relay: ByteArray? = null
        var targets: List<Peer> = emptyList()
        var sendBusy = false
        var busyTarget: Peer? = null

        mutex.withLock {
            if (peers[peer.id] !== peer) return
            // Áudio direto sem destino válido é descartado (nunca vira broadcast por fallback).
            var directTarget: Peer? = null
            if (direct) {
                val to = peer.dmTarget
                val candidate = if (to != null && to != peer.id) peers[to] else null
                if (candidate == null) {
                    peer.dmTarget = null
                    return
                }
                directTarget = candidate
            }
            val current = floorOwner
            if (current != null && now - lastFloorAt > Messages.FLOOR_TIMEOUT_MS) {
                floorOwner = null
            }
            if (floorOwner == null || floorOwner == peer.id) {
                floorOwner = peer.id
                lastFloorAt = now
                // Sobrescreve o senderId com o id autenticado e nunca devolve ao remetente.
                relay = AudioPacket.withSenderId(frame, peer.id)
                targets = if (direct) {
                    listOfNotNull(directTarget)
                } else {
                    peers.values.filter { it.id != peer.id }
                }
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
            RosterSnapshot(list, Messages.presence(peerInfos, ownerId).toByteArray(Charsets.UTF_8), tagged, rosterVersion)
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
                if (ownerId == peer.id) {
                    ownerId = if (ownerKey != null) null else peers.keys.firstOrNull()
                }
                // Quem falava em privado para este participante volta a exigir novo destino.
                for (other in peers.values) {
                    if (other.dmTarget == peer.id) other.dmTarget = null
                }
            }
            existed
        }
        peer.closed = true
        peer.control.close()
        peer.audio.close()
        runCatching { peer.link.close() }
        if (removed && !deletingRoom) broadcastPresence()
    }

    companion object {
        const val CONTROL_QUEUE_CAPACITY = 32
        const val AUDIO_QUEUE_CAPACITY = 6 // ~120 ms de áudio; acima disso descarta o mais antigo

        fun isJsonFrame(frame: ByteArray): Boolean =
            frame.isNotEmpty() && frame[0].toInt() == '{'.code
    }
}
