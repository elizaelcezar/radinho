package app.radinho.ptt.transport

import android.content.Context
import android.net.wifi.WifiManager
import app.radinho.ptt.protocol.Discovery
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Descoberta de hosts Radinho na mesma rede via UDP broadcast (porta 8988). */
object WifiDiscovery {
    suspend fun discover(
        context: Context,
        timeoutMs: Long = Discovery.DISCOVER_TIMEOUT_MS,
        onFound: (Discovery.HostInfo) -> Unit = {},
    ): List<Discovery.HostInfo> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val multicastLock = try {
            appContext.getSystemService(WifiManager::class.java)?.let { wm ->
                wm.createMulticastLock(MULTICAST_LOCK_TAG).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {
            null
        }
        val found = LinkedHashMap<String, Discovery.HostInfo>()
        val socket = try {
            DatagramSocket().apply {
                broadcast = true
                soTimeout = 250
            }
        } catch (_: Exception) {
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
            return@withContext emptyList()
        }
        try {
            val message = Discovery.DISCOVER_MESSAGE.toByteArray(Charsets.UTF_8)
            val targets = buildList {
                addAll(LocalNetwork.broadcastAddresses())
                runCatching { add(InetAddress.getByName("255.255.255.255")) }
            }.distinct()
            for (target in targets) {
                runCatching {
                    socket.send(DatagramPacket(message, message.size, target, Discovery.UDP_PORT))
                }
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buffer = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
                socket.soTimeout = remaining.coerceAtMost(300L).toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val host = Discovery.parseAnnounce(text, packet.address.hostAddress ?: continue) ?: continue
                if (found.putIfAbsent(host.key, host) == null) {
                    withContext(Dispatchers.Main.immediate) { onFound(host) }
                }
            }
        } finally {
            runCatching { socket.close() }
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        }
        found.values.toList()
    }

    private const val MULTICAST_LOCK_TAG = "radinho:discovery"
}
