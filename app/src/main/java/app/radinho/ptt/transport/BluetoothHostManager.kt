package app.radinho.ptt.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object RadinhoBluetooth {
    const val SERVICE_NAME = "Radinho"
    val SERVICE_UUID: UUID = UUID.fromString("8b9c7a52-3f1e-4d7a-9b6f-2f5c1d8e4a10")
    const val CONNECT_TIMEOUT_MS = 8_000L
}

/** Host Bluetooth clássico (RFCOMM): aceita aparelhos pareados e entrega ao hub local. */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT é verificado antes de abrir o canal
class BluetoothHostManager(
    private val scope: CoroutineScope,
    private val hub: LocalHub,
    private val adapter: BluetoothAdapter,
    private val onFatalError: ((String) -> Unit)? = null,
) {
    private val gate = HostStartGate()
    private var serverSocket: BluetoothServerSocket? = null
    private var acceptJob: Job? = null
    private val sockets: MutableSet<BluetoothSocket> = Collections.synchronizedSet(HashSet())
    @Volatile
    private var paused = false

    /** Pausa as conexões Bluetooth recebidas (usado quando o Wi‑Fi local, mais prioritário, está ativo). */
    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        if (value) {
            val copy = synchronized(sockets) { sockets.toList() }
            copy.forEach { runCatching { it.close() } }
            sockets.clear()
        }
    }

    val deviceName: String
        get() = runCatching { adapter.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Radinho"

    suspend fun start(): String = withContext(Dispatchers.IO) {
        if (gate.isStopped) throw CancellationException("Canal encerrado")
        val server = try {
            adapter.listenUsingRfcommWithServiceRecord(RadinhoBluetooth.SERVICE_NAME, RadinhoBluetooth.SERVICE_UUID)
        } catch (e: SecurityException) {
            throw IOException("Permita o acesso ao Bluetooth para abrir o canal.", e)
        } catch (e: Exception) {
            throw IOException("Não foi possível abrir o canal Bluetooth.", e)
        }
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
        acceptJob = scope.launch(Dispatchers.IO) { acceptLoop(server) }
        deviceName
    }

    private suspend fun acceptLoop(server: BluetoothServerSocket) {
        var failures = 0
        while (!gate.isStopped && scope.isActive) {
            val socket = try {
                server.accept().also { failures = 0 }
            } catch (e: SecurityException) {
                // Permissão revogada: encerra o laço em vez de girar em erro.
                notifyFatal("Permissão de Bluetooth revogada. O canal foi encerrado.")
                break
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (gate.isStopped || server !== serverSocket || !scope.isActive) break
                failures++
                if (failures >= MAX_CONSECUTIVE_FAILURES) {
                    notifyFatal("O canal Bluetooth foi interrompido.")
                    break
                }
                delay(250L)
                continue
            }
            if (gate.isStopped) {
                runCatching { socket.close() }
                break
            }
            if (paused) {
                // Wi‑Fi local ativo: ignora conexões Bluetooth recebidas.
                runCatching { socket.close() }
                continue
            }
            // Só aceita aparelhos já pareados no sistema.
            val bonded = runCatching { socket.remoteDevice?.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
            if (!bonded) {
                runCatching { socket.close() }
                continue
            }
            val registered = gate.ifActive(
                onActive = {
                    sockets.add(socket)
                    true
                },
                onStopped = {
                    runCatching { socket.close() }
                    false
                },
            )
            if (!registered) break
            scope.launch(Dispatchers.IO) {
                try {
                    val link = StreamHubLink(socket.inputStream, socket.outputStream) {
                        runCatching { socket.close() }
                    }
                    // A contagem de clientes do Automático vem do roster autenticado (pós-hello).
                    hub.handle(link, tag = "bt")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // conexão encerrada
                } finally {
                    sockets.remove(socket)
                    runCatching { socket.close() }
                }
            }
        }
    }

    private fun notifyFatal(message: String) {
        runCatching { onFatalError?.invoke(message) }
    }

    fun stop() {
        gate.stop {
            runCatching { acceptJob?.cancel() }
            acceptJob = null
            runCatching { serverSocket?.close() }
            serverSocket = null
            val copy = synchronized(sockets) { sockets.toList() }
            copy.forEach { runCatching { it.close() } }
            sockets.clear()
        }
    }

    companion object {
        private const val MAX_CONSECUTIVE_FAILURES = 5
    }
}
