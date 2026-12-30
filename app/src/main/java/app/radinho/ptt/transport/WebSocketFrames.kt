package app.radinho.ptt.transport

import app.radinho.ptt.protocol.AudioPacket

/** Validação pura dos quadros recebidos pelo WebSocket (testável em JVM). */
object WebSocketFrames {
    const val MAX_TEXT_BYTES = 4096
    const val MAX_TEXT_QUEUE = 64

    /** Binário só é aceito se for exatamente um pacote de áudio (325 bytes, tipo 0x01). */
    fun isValidBinary(size: Int, firstByte: Int): Boolean =
        size == AudioPacket.SIZE && (firstByte and 0xFF) == AudioPacket.TYPE_AUDIO

    fun isWithinTextLimit(byteCount: Int): Boolean = byteCount in 1..MAX_TEXT_BYTES
}
