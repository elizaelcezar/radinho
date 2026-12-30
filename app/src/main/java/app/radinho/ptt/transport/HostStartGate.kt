package app.radinho.ptt.transport

/**
 * Coordena start() × stop() de hosts que abrem sockets em thread de I/O: se o host já foi
 * parado quando o recurso fica pronto, o recurso é fechado imediatamente (sem vazamento).
 * Lógica pura, testável em JVM.
 */
class HostStartGate {
    private val lock = Any()
    private var stopped = false

    val isStopped: Boolean get() = synchronized(lock) { stopped }

    /** Se ainda ativo, executa [onActive] atomicamente; se parado, executa [onStopped]. */
    fun <T> ifActive(onActive: () -> T, onStopped: () -> T): T = synchronized(lock) {
        if (stopped) onStopped() else onActive()
    }

    /** Marca como parado e executa [close] (fechamento dos recursos já registrados). */
    fun stop(close: () -> Unit) {
        synchronized(lock) { stopped = true }
        close()
    }
}
