package app.radinho.ptt.transport

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Utilitários de rede local: IP local (preferindo Wi-Fi/hotspot) e broadcasts para descoberta. */
object LocalNetwork {
    data class LocalIpv4(val ip: String, val iface: String, val broadcasts: List<InetAddress>)

    private val preferredPrefixes = listOf("wlan", "wifi", "ap", "swlan", "softap", "hotspot", "rndis", "eth")

    fun findLocalIpv4(): LocalIpv4? {
        val candidates = ArrayList<Pair<Int, LocalIpv4>>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        for (nif in interfaces) {
            try {
                if (!nif.isUp || nif.isLoopback) continue
                val addresses = nif.interfaceAddresses
                for (ia in addresses) {
                    val addr = ia.address as? Inet4Address ?: continue
                    if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                    val name = nif.name.lowercase()
                    val rank = preferredPrefixes.indexOfFirst { name.startsWith(it) || name.contains(it) }
                        .let { if (it < 0) preferredPrefixes.size else it }
                    val bcast = ia.broadcast?.let { listOf(it) }.orEmpty()
                    candidates.add(rank to LocalIpv4(addr.hostAddress ?: continue, nif.name, bcast))
                }
            } catch (_: Exception) {
                // Interface instável: ignora.
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    fun broadcastAddresses(): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        for (nif in interfaces) {
            try {
                if (!nif.isUp || nif.isLoopback) continue
                for (ia in nif.interfaceAddresses) {
                    if (ia.address is Inet4Address) {
                        ia.broadcast?.let { result.add(it) }
                    }
                }
            } catch (_: Exception) {
                // ignora
            }
        }
        runCatching {
            result.add(InetAddress.getByName("255.255.255.255"))
        }
        return result.toList()
    }
}
