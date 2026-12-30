package app.radinho.ptt.transport

import app.radinho.ptt.protocol.AudioPacket

/** Validação pura dos quadros recebidos pelo WebSocket (testável em JVM). */
object WebSocketFrames {
    const val MAX_TEXT_BYTES = 4096
    const val MAX_TEXT_QUEUE = 64

    /** Binário só é aceito se for um pacote de áudio de 325 bytes (sala 0x01 ou direto 0x03). */
    fun isValidBinary(size: Int, firstByte: Int): Boolean {
        if (size != AudioPacket.SIZE) return false
        val type = firstByte and 0xFF
        return type == AudioPacket.TYPE_AUDIO || type == AudioPacket.TYPE_AUDIO_DIRECT
    }

    fun isWithinTextLimit(byteCount: Int): Boolean = byteCount in 1..MAX_TEXT_BYTES
}
