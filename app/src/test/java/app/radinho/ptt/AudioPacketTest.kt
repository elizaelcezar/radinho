package app.radinho.ptt

import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.Framing
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPacketTest {
    private fun ulaw(seed: Int) = ByteArray(320) { ((it + seed) and 0xFF).toByte() }

    @Test
    fun buildProduces325BytePacketWithBigEndianHeader() {
        val payload = ulaw(7)
        val packet = AudioPacket.build(senderId = 0x1234, seq = 0xABCD, ulaw = payload)
        assertEquals(325, packet.size)
        assertEquals(0x01, packet[0].toInt() and 0xFF)
        assertEquals(0x12, packet[1].toInt() and 0xFF)
        assertEquals(0x34, packet[2].toInt() and 0xFF)
        assertEquals(0xAB, packet[3].toInt() and 0xFF)
        assertEquals(0xCD, packet[4].toInt() and 0xFF)
        assertArrayEquals(payload, packet.copyOfRange(5, 325))
        assertArrayEquals(payload, AudioPacket.copyPayload(packet))
        assertEquals(0x1234, AudioPacket.senderIdOf(packet))
        assertEquals(0xABCD, AudioPacket.seqOf(packet))
    }

    @Test
    fun writeHeaderFillsPreexistingBuffer() {
        val buf = ByteArray(325)
        AudioPacket.writeHeader(buf, 0xFFFE, 0x0102)
        assertEquals(0x01, buf[0].toInt())
        assertEquals(0xFFFE, AudioPacket.senderIdOf(buf))
        assertEquals(0x0102, AudioPacket.seqOf(buf))
        assertFalse(AudioPacket.isDirect(buf))
    }

    @Test
    fun directAudioPacketUsesType0x03AndRemainsValidAudio() {
        val payload = ulaw(5)
        val direct = AudioPacket.build(7, 99, payload, direct = true)
        assertEquals(0x03, direct[0].toInt() and 0xFF)
        assertTrue(AudioPacket.isAudio(direct))
        assertTrue(AudioPacket.isDirect(direct))
        assertEquals(7, AudioPacket.senderIdOf(direct))
        assertEquals(99, AudioPacket.seqOf(direct))
        assertArrayEquals(payload, AudioPacket.copyPayload(direct))

        val header = ByteArray(325)
        AudioPacket.writeHeader(header, 7, 99, AudioPacket.TYPE_AUDIO_DIRECT)
        assertEquals(0x03, header[0].toInt() and 0xFF)
        assertTrue(AudioPacket.isDirect(header))
        // withSenderId preserva o tipo 0x03.
        val relayed = AudioPacket.withSenderId(direct, 3)
        assertEquals(0x03, relayed[0].toInt() and 0xFF)
        assertEquals(3, AudioPacket.senderIdOf(relayed))
    }

    @Test
    fun withSenderIdOverwritesOnlySenderId() {
        val packet = AudioPacket.build(99, 513, ulaw(3))
        val relayed = AudioPacket.withSenderId(packet, 7)
        assertEquals(7, AudioPacket.senderIdOf(relayed))
        assertEquals(513, AudioPacket.seqOf(relayed))
        assertArrayEquals(packet.copyOfRange(5, 325), relayed.copyOfRange(5, 325))
        // original permanece intacto
        assertEquals(99, AudioPacket.senderIdOf(packet))
    }

    @Test
    fun validationRejectsWrongSizeOrType() {
        val ok = AudioPacket.build(1, 1, ulaw(0))
        assertTrue(AudioPacket.isAudio(ok))
        assertFalse(AudioPacket.isAudio(ok.copyOf(324)))
        assertFalse(AudioPacket.isAudio(ok.copyOf(326)))
        val wrongType = ok.copyOf().also { it[0] = 0x02 }
        assertFalse(AudioPacket.isAudio(wrongType))
        assertFalse(AudioPacket.isAudio("{\"t\":\"ping\"}".toByteArray()))
        assertThrows(IOException::class.java) { AudioPacket.withSenderId(wrongType, 2) }
    }

    @Test
    fun buildRejectsWrongPayloadLength() {
        assertThrows(IllegalArgumentException::class.java) {
            AudioPacket.build(1, 1, ByteArray(319))
        }
    }

    @Test
    fun framingEncodeUsesBigEndianLength() {
        val payload = byteArrayOf(1, 2, 3)
        val frame = Framing.encode(payload)
        assertArrayEquals(byteArrayOf(0, 0, 0, 3, 1, 2, 3), frame)
        assertArrayEquals(payload, Framing.readFrame(ByteArrayInputStream(frame)))
    }

    @Test
    fun framingRoundTripMultipleFramesAndCleanEof() {
        val out = ByteArrayOutputStream()
        val scratch = ByteArray(Framing.HEADER_SIZE + Framing.MAX_FRAME_SIZE)
        val first = AudioPacket.build(5, 6, ulaw(1))
        val second = "{\"t\":\"ping\"}".toByteArray()
        Framing.writeFrame(out, first, scratch)
        Framing.writeFrame(out, second, scratch)
        val input = ByteArrayInputStream(out.toByteArray())
        assertArrayEquals(first, Framing.readFrame(input))
        assertArrayEquals(second, Framing.readFrame(input))
        assertNull(Framing.readFrame(input))
    }

    @Test
    fun framingRejectsInvalidLengths() {
        // comprimento 0
        assertThrows(IOException::class.java) {
            Framing.readFrame(ByteArrayInputStream(byteArrayOf(0, 0, 0, 0)))
        }
        // comprimento acima de 4096 (0x00001001)
        assertThrows(IOException::class.java) {
            Framing.readFrame(ByteArrayInputStream(byteArrayOf(0, 0, 0x10, 0x01)))
        }
        // comprimento gigante (overflow de sinal)
        assertThrows(IOException::class.java) {
            Framing.readFrame(ByteArrayInputStream(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())))
        }
        // payload truncado
        assertThrows(EOFException::class.java) {
            Framing.readFrame(ByteArrayInputStream(byteArrayOf(0, 0, 0, 10, 1, 2, 3)))
        }
        // cabeçalho truncado
        assertThrows(EOFException::class.java) {
            Framing.readFrame(ByteArrayInputStream(byteArrayOf(0, 0)))
        }
    }

    @Test
    fun framingRejectsEmptyAndOversizePayloadOnEncode() {
        assertThrows(IllegalArgumentException::class.java) { Framing.encode(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { Framing.encode(ByteArray(4097)) }
        // 4096 é válido
        assertEquals(4 + 4096, Framing.encode(ByteArray(4096)).size)
    }
}
