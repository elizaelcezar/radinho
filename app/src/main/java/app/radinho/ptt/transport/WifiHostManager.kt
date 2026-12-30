package app.radinho.ptt.transport

import android.content.Context
import android.net.wifi.WifiManager
import app.radinho.ptt.protocol.Discovery
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Host Wi‑Fi local: servidor TCP (8989..8998) + respondedor de descoberta UDP (8988). */
class WifiHostManager(
    private val scope: CoroutineScope,
    private val hub: LocalHub,
    private val displayName: String,
    context: Context,
    private val onFatalError: ((String) -> Unit)? = null,
    private val autoNode: String? = null,
    private val autoRoom: String? = null,
) {
    data class Started(val ip: String?, val port: Int)

    private val appContext = context.applicationContext
    private val gate = HostStartGate()
    private val stateLock = Any()
    private var serverSocket: ServerSocket? = null
    private var discoverySocket: DatagramSocket? = null
    private var discoveryJob: Job? = null
    private var acceptJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val sockets: MutableSet<Socket> = Collections.synchronizedSet(HashSet())

    suspend fun start(): Started = withContext(Dispatchers.IO) {
        if (gate.isStopped) throw CancellationException("Canal encerrado")
        val server = openServerSocket() ?: throw IOException("Não foi possível abrir a porta do canal Wi-Fi.")
        val accepted = gate.ifActive(
            onActive = {
                serverSocket = server
                true
            },
            onStopped = {
                runCatching { server.close() }
                false
            },
        )
        if (!accepted || !scope.isActive) {
            runCatching { server.close() }
            throw CancellationException("Canal encerrado")
        }
        val port = server.localPort
        val ip = LocalNetwork.findLocalIpv4()?.ip
        acceptJob = scope.launch(Dispatchers.IO) { acceptLoop(server) }
        startDiscovery(port)
        Started(ip, port)
    }

    private fun openServerSocket(): ServerSocket? {
        for (port in Discovery.DEFAULT_TCP_PORT until Discovery.DEFAULT_TCP_PORT + Discovery.PORT_ATTEMPTS) {
            if (gate.isStopped) return null
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress("0.0.0.0", port))
                return socket
            } catch (_: Exception) {
                runCatching { socket.close() }
            }
        }
        return null
    }

    private suspend fun acceptLoop(server: ServerSocket) {
        var failures = 0
        while (!gate.isStopped && !server.isClosed && scope.isActive) {
            val client = try {
                server.accept().also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (gate.isStopped || server.isClosed || !scope.isActive) break
                // Erro persistente: backoff curto e parada após algumas falhas (sem loop quente).
                failures++
                if (failures >= MAX_CONSECUTIVE_FAILURES) {
                    notifyFatal("Não foi possível continuar aceitando conexões Wi-Fi.")
                    break
                }
                delay(200L)
                continue
            }
            if (gate.isStopped || !scope.isActive) {
                runCatching { client.close() }
                break
            }
            try {
                client.tcpNoDelay = true
                runCatching { client.trafficClass = 0x10 } // IPTOS_LOWDELAY
            } catch (_: Exception) {
                // segue sem ajuste
            }
            val registered = gate.ifActive(
                onActive = {
                    sockets.add(client)
                    true
                },
                onStopped = {
                    runCatching { client.close() }
                    false
                },
            )
            if (!registered) break
            scope.launch(Dispatchers.IO) {
                try {
                    val link = StreamHubLink(client.getInputStream(), client.getOutputStream()) {
                        runCatching { client.close() }
                    }
                    // A contagem de clientes do Automático vem do roster autenticado (pós-hello).
                    hub.handle(link, tag = "wifi")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // conexão encerrada
                } finally {
                    sockets.remove(client)
                    runCatching { client.close() }
                }
            }
        }
    }

    private fun notifyFatal(message: String) {
        runCatching { onFatalError?.invoke(message) }
    }

    private fun startDiscovery(port: Int) {
        if (gate.isStopped) return
        val socket = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(Discovery.UDP_PORT))
            }
        } catch (_: Exception) {
            return // sem descoberta automática; o host ainda funciona com IP manual
        }
        val registered = gate.ifActive(
            onActive = {
                discoverySocket = socket
                true
            },
            onStopped = {
                runCatching { socket.close() }
                false
            },
        )
        if (!registered) return
        acquireMulticastLock()
        discoveryJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(512)
            while (isActive && !gate.isStopped && !socket.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (gate.isStopped || socket.isClosed || !isActive) break
                    delay(50L)
                    continue
                }
                val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                if (text == Discovery.DISCOVER_MESSAGE) {
                    val reply = Discovery.buildAnnounce(
                        port,
                        displayName,
                        auto = autoNode != null,
                        node = autoNode,
                        room = autoRoom,
                    ).toByteArray(Charsets.UTF_8)
                    runCatching {
                        socket.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                    }
                }
            }
        }
    }

    private fun acquireMulticastLock() {
        try {
            val wm = appContext.getSystemService(WifiManager::class.java) ?: return
            val lock = wm.createMulticastLock(MULTICAST_LOCK_TAG)
            lock.setReferenceCounted(false)
            lock.acquire()
            synchronized(stateLock) {
                if (gate.isStopped) {
                    runCatching { lock.release() }
                } else {
                    multicastLock = lock
                }
            }
        } catch (_: Exception) {
            // Sem MulticastLock a descoberta pode falhar em alguns aparelhos; o host segue ativo.
        }
    }

    fun stop() {
        gate.stop {
            runCatching { acceptJob?.cancel() }
            acceptJob = null
            runCatching { serverSocket?.close() }
            serverSocket = null
            runCatching { discoveryJob?.cancel() }
            discoveryJob = null
            runCatching { discoverySocket?.close() }
            discoverySocket = null
            val copy = synchronized(sockets) { sockets.toList() }
            copy.forEach { runCatching { it.close() } }
            sockets.clear()
        }
        val lock = synchronized(stateLock) {
            val current = multicastLock
            multicastLock = null
            current
        }
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    companion object {
        private const val MAX_CONSECUTIVE_FAILURES = 5
        private const val MULTICAST_LOCK_TAG = "radinho:host"
    }
}
