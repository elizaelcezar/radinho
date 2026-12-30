package app.radinho.ptt.protocol

/**
 * Codec G.711 µ-law (ITU-T G.711), 8 bits por amostra, sem estado entre quadros.
 * Implementação pura em Kotlin para rodar também em testes JVM.
 */
object G711 {
    private const val BIAS = 0x84
    private const val CLIP = 32635

    /** Tabela de expoentes: expLut[i] = floor(log2(i)) para i >= 2 (0 para 0 e 1). */
    private val EXP_LUT = IntArray(256) { i ->
        if (i <= 1) 0 else 31 - Integer.numberOfLeadingZeros(i)
    }

    private val DECODE_TABLE = ShortArray(256) { i -> decodeSample(i) }

    fun encodeSample(sample: Int): Int {
        var value = sample
        val sign = (value shr 8) and 0x80
        if (sign != 0) value = -value
        if (value > CLIP) value = CLIP
        value += BIAS
        val exponent = EXP_LUT[(value shr 7) and 0xFF]
        val mantissa = (value shr (exponent + 3)) and 0x0F
        return (sign or (exponent shl 4) or mantissa).inv() and 0xFF
    }

    fun decodeSample(ulaw: Int): Short {
        val u = ulaw.inv() and 0xFF
        var t = ((u and 0x0F) shl 3) + BIAS
        t = t shl ((u and 0x70) shr 4)
        val value = if ((u and 0x80) != 0) BIAS - t else t - BIAS
        return value.toShort()
    }

    /** Codifica amostras PCM16 em µ-law escrevendo em [dst] a partir de [dstOffset]. */
    fun encode(src: ShortArray, srcOffset: Int, dst: ByteArray, dstOffset: Int, count: Int) {
        for (i in 0 until count) {
            dst[dstOffset + i] = encodeSample(src[srcOffset + i].toInt()).toByte()
        }
    }

    /** Decodifica [count] bytes µ-law em PCM16 escrevendo em [dst] a partir de [dstOffset]. */
    fun decode(src: ByteArray, srcOffset: Int, dst: ShortArray, dstOffset: Int, count: Int) {
        for (i in 0 until count) {
            dst[dstOffset + i] = DECODE_TABLE[src[srcOffset + i].toInt() and 0xFF]
        }
    }

    fun encode(src: ShortArray): ByteArray {
        val out = ByteArray(src.size)
        encode(src, 0, out, 0, src.size)
        return out
    }

    fun decode(src: ByteArray): ShortArray {
        val out = ShortArray(src.size)
        decode(src, 0, out, 0, src.size)
        return out
    }
}
