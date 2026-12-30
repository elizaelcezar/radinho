package app.radinho.ptt.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import app.radinho.ptt.protocol.Framing
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Cliente RFCOMM: conecta a um aparelho pareado com timeout de 8 s e usa o mesmo enquadramento do TCP. */
class BluetoothClientTransport(
    private val device: BluetoothDevice,
    private val adapter: BluetoothAdapter,
    private val connectTimeoutMs: Long = RadinhoBluetooth.CONNECT_TIMEOUT_MS,
) : ClientTransport {
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private val writeMutex = Mutex()
    private val scratch = ByteArray(Framing.HEADER_SIZE + Framing.MAX_FRAME_SIZE)
    @Volatile
    private var closed = false

    @SuppressLint("MissingPermission")
    override suspend fun connect() {
        withContext(Dispatchers.IO) {
            if (closed) throw IOException("Conexão encerrada")
            runCatching { adapter.cancelDiscovery() }
            val s = try {
                device.createRfcommSocketToServiceRecord(RadinhoBluetooth.SERVICE_UUID)
            } catch (e: SecurityException) {
                throw IOException("Permita o acesso ao Bluetooth para conectar.", e)
            } catch (e: Exception) {
                throw IOException("Bluetooth indisponível.", e)
            }
            var timedOut = false
            try {
                coroutineScope {
                    val closer = launch {
                        delay(connectTimeoutMs)
                        timedOut = true
                        runCatching { s.close() }
                    }
                    try {
                        s.connect()
                    } catch (e: IOException) {
                        if (timedOut) throw SocketTimeoutException("Tempo esgotado ao conectar")
                        throw e
                    } finally {
                        closer.cancel()
                    }
                }
                socket = s
                // close() pode ter acontecido durante o connect(): fecha o socket recém-criado.
                if (closed) {
                    runCatching { s.close() }
                    socket = null
                    throw IOException("Conexão encerrada")
                }
                input = s.inputStream
                output = s.outputStream
            } catch (e: Exception) {
                runCatching { s.close() }
                throw e
            }
        }
    }

    override suspend fun send(payload: ByteArray) {
        writeMutex.withLock {
            val out = output ?: throw IOException("Conexão encerrada")
            withContext(Dispatchers.IO) {
                Framing.writeFrame(out, payload, scratch)
            }
        }
    }

    override suspend fun receive(): ByteArray? {
        val stream = input ?: return null
        return withContext(Dispatchers.IO) {
            try {
                Framing.readFrame(stream)
            } catch (e: Exception) {
                if (closed) null else throw e
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket?.close() }
        socket = null
    }
}
