package app.radinho.ptt

import app.radinho.ptt.protocol.G711
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G711Test {
    @Test
    fun knownEncodeValuesMatchG711() {
        assertEquals(0xCE, G711.encodeSample(1000))
        assertEquals(0xFF, G711.encodeSample(0))
        assertEquals(0x80, G711.encodeSample(32767))
        assertEquals(0x00, G711.encodeSample(-32768))
        assertEquals(0x7F, G711.encodeSample(-1))
    }

    @Test
    fun knownDecodeValuesMatchG711() {
        assertEquals(0.toShort(), G711.decodeSample(0xFF))
        assertEquals(0.toShort(), G711.decodeSample(0x7F))
        assertEquals(32124.toShort(), G711.decodeSample(0x80))
        assertEquals((-32124).toShort(), G711.decodeSample(0x00))
        assertEquals(988.toShort(), G711.decodeSample(0xCE))
    }

    @Test
    fun encodeDecodeRoundTripWithinTolerance() {
        val random = Random(42)
        val input = ShortArray(4096) { random.nextInt(-32768, 32768).toShort() }
        val decoded = G711.decode(G711.encode(input))
        assertEquals(input.size, decoded.size)
        var totalError = 0L
        for (i in input.indices) {
            val error = abs(input[i].toInt() - decoded[i].toInt())
            totalError += error
            // G.711 µ-law: erro máximo ~ 4% do fundo de escala (alguns valores extremos na borda)
            assertTrue("Erro excessivo em ${input[i]}: $error", error <= 1100)
        }
        assertTrue("Erro médio alto: ${totalError / input.size}", totalError / input.size < 400)
    }

    @Test
    fun sineWaveHasGoodSnr() {
        val samples = ShortArray(3200) { i ->
            val t = i / 16000.0
            (sin(2 * PI * 440.0 * t) * 12000.0).roundToInt().toShort()
        }
        val decoded = G711.decode(G711.encode(samples))
        var signal = 0.0
        var noise = 0.0
        for (i in samples.indices) {
            val s = samples[i].toDouble()
            val e = s - decoded[i].toDouble()
            signal += s * s
            noise += e * e
        }
        val snrDb = 10 * kotlin.math.log10(signal / noise)
        assertTrue("SNR baixo: $snrDb dB", snrDb > 30.0)
    }

    @Test
    fun streamingEncodeDecodeBuffersMatchesArrayVersion() {
        val input = ShortArray(320) { (it * 100 - 16000).toShort() }
        val ulawFull = G711.encode(input)
        val ulawDst = ByteArray(325)
        G711.encode(input, 0, ulawDst, 5, 320)
        val pcm = ShortArray(325)
        G711.decode(ulawDst, 5, pcm, 0, 320)
        assertEquals(ulawFull.toList(), ulawDst.copyOfRange(5, 325).toList())
        assertEquals(G711.decode(ulawFull).toList(), pcm.copyOfRange(0, 320).toList())
    }
}
