package app.radinho.ptt.protocol

import java.io.IOException

/**
 * Pacote de áudio do protocolo v1: 325 bytes.
 * [0] tipo (0x01 = sala, 0x03 = direto/privado) | [1..2] senderId uint16 BE |
 * [3..4] seq uint16 BE | [5..324] 320 bytes µ-law.
 *
 * O tipo 0x03 só é aceito pelo hub/servidor quando o remetente definiu um destino
 * válido via `{"t":"dm","v":1,"to":<id>}`; o relay roteia somente para esse destino.
 * Servidores antigos rejeitam 0x03 (fail-closed: nunca vaza áudio privado como sala).
 */
object AudioPacket {
    const val TYPE_AUDIO = 0x01
    const val TYPE_AUDIO_DIRECT = 0x03
    const val HEADER_SIZE = 5
    const val ULAW_SAMPLES = 320
    const val SIZE = HEADER_SIZE + ULAW_SAMPLES
    const val FRAME_SAMPLES = ULAW_SAMPLES
    const val SAMPLE_RATE = 16000
    const val FRAME_DURATION_MS = 20

    fun build(senderId: Int, seq: Int, ulaw: ByteArray, direct: Boolean = false): ByteArray {
        require(ulaw.size == ULAW_SAMPLES) { "Quadro µ-law deve ter $ULAW_SAMPLES bytes" }
        val out = ByteArray(SIZE)
        writeHeader(out, senderId, seq, if (direct) TYPE_AUDIO_DIRECT else TYPE_AUDIO)
        System.arraycopy(ulaw, 0, out, HEADER_SIZE, ULAW_SAMPLES)
        return out
    }

    /** Preenche apenas o cabeçalho de um pacote pré-alocado (caminho de captura sem alocações). */
    fun writeHeader(packet: ByteArray, senderId: Int, seq: Int, type: Int = TYPE_AUDIO) {
        packet[0] = type.toByte()
        packet[1] = ((senderId shr 8) and 0xFF).toByte()
        packet[2] = (senderId and 0xFF).toByte()
        packet[3] = ((seq shr 8) and 0xFF).toByte()
        packet[4] = (seq and 0xFF).toByte()
    }

    fun isAudio(payload: ByteArray): Boolean {
        if (payload.size != SIZE) return false
        val type = payload[0].toInt() and 0xFF
        return type == TYPE_AUDIO || type == TYPE_AUDIO_DIRECT
    }

    fun isDirect(payload: ByteArray): Boolean =
        payload.size == SIZE && (payload[0].toInt() and 0xFF) == TYPE_AUDIO_DIRECT

    fun senderIdOf(packet: ByteArray): Int =
        ((packet[1].toInt() and 0xFF) shl 8) or (packet[2].toInt() and 0xFF)

    fun seqOf(packet: ByteArray): Int =
        ((packet[3].toInt() and 0xFF) shl 8) or (packet[4].toInt() and 0xFF)

    fun copyPayload(packet: ByteArray): ByteArray =
        packet.copyOfRange(HEADER_SIZE, SIZE)

    /** Retorna uma cópia do pacote com o senderId sobrescrito (usado pelo hub/servidor). */
    fun withSenderId(packet: ByteArray, senderId: Int): ByteArray {
        if (!isAudio(packet)) throw IOException("Pacote de áudio inválido")
        val out = packet.copyOf()
        out[1] = ((senderId shr 8) and 0xFF).toByte()
        out[2] = (senderId and 0xFF).toByte()
        return out
    }
}

/** Quadro de áudio recebido; [packet] tem 325 bytes e o payload começa em [AudioPacket.HEADER_SIZE]. */
data class AudioFrame(val senderId: Int, val seq: Int, val packet: ByteArray)
