package app.radinho.ptt.protocol

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Enquadramento de stream (TCP/RFCOMM): uint32 BE de comprimento (1..4096) + payload.
 * Payload é um pacote de áudio de 325 bytes ou JSON UTF-8.
 */
object Framing {
    const val MAX_FRAME_SIZE = 4096
    const val HEADER_SIZE = 4

    fun encode(payload: ByteArray): ByteArray {
        if (payload.isEmpty() || payload.size > MAX_FRAME_SIZE) {
            throw IllegalArgumentException("Tamanho de quadro inválido: ${payload.size}")
        }
        val out = ByteArray(HEADER_SIZE + payload.size)
        writeFrameInto(out, payload)
        return out
    }

    /** Escreve cabeçalho + payload em [dst] (precisa ter 4 + payload.size bytes). */
    fun writeFrameInto(dst: ByteArray, payload: ByteArray) {
        val len = payload.size
        dst[0] = ((len ushr 24) and 0xFF).toByte()
        dst[1] = ((len ushr 16) and 0xFF).toByte()
        dst[2] = ((len ushr 8) and 0xFF).toByte()
        dst[3] = (len and 0xFF).toByte()
        System.arraycopy(payload, 0, dst, HEADER_SIZE, len)
    }

    /** Lê um quadro. Retorna null em EOF limpo entre quadros; lança IOException se inválido/truncado. */
    fun readFrame(input: InputStream): ByteArray? {
        val header = ByteArray(HEADER_SIZE)
        var read = 0
        while (read < HEADER_SIZE) {
            val n = input.read(header, read, HEADER_SIZE - read)
            if (n < 0) {
                if (read == 0) return null
                throw EOFException("Quadro truncado no cabeçalho")
            }
            read += n
        }
        val len = ((header[0].toInt() and 0xFF) shl 24) or
            ((header[1].toInt() and 0xFF) shl 16) or
            ((header[2].toInt() and 0xFF) shl 8) or
            (header[3].toInt() and 0xFF)
        if (len !in 1..MAX_FRAME_SIZE) throw IOException("Comprimento de quadro inválido: $len")
        val payload = ByteArray(len)
        var offset = 0
        while (offset < len) {
            val n = input.read(payload, offset, len - offset)
            if (n < 0) throw EOFException("Quadro truncado")
            offset += n
        }
        return payload
    }

    /** Escreve um quadro em um único write + flush (baixa latência; usar com TCP_NODELAY). */
    fun writeFrame(output: OutputStream, payload: ByteArray, scratch: ByteArray) {
        if (payload.isEmpty() || payload.size > MAX_FRAME_SIZE) {
            throw IOException("Tamanho de quadro inválido: ${payload.size}")
        }
        val total = HEADER_SIZE + payload.size
        if (scratch.size < total) throw IllegalArgumentException("Buffer de escrita pequeno")
        writeFrameInto(scratch, payload)
        output.write(scratch, 0, total)
        output.flush()
    }
}
