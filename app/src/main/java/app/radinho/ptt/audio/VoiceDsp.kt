package app.radinho.ptt.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Biquad RBJ (Robert Bristow-Johnson) em Transposed Direct Form II, com estado interno em
 * [Double]. Por que Double: o Radinho usa 16 kHz e ganhos pequenos; em Float o ruído de
 * quantização dos pólos próximos de DC/Nyquist pode gerar zumbido ou instabilidade. O custo
 * de Double em 320 amostras por quadro é irrelevante.
 *
 * A forma direta transposta II é usada por ter só dois estados (z1/z2), boa precisão numérica
 * e nenhuma alocação por amostra. A saída de [process] não é clampada (serve para encadear
 * filtros em Double); [processInPlace] aplica o filtro in-place em PCM16 e garante faixa Short.
 */
class Biquad private constructor(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var z1 = 0.0
    private var z2 = 0.0

    /** Processa uma amostra. Se algo virar NaN/Infinity, zera o estado e devolve silêncio. */
    fun process(x: Double): Double {
        val input = if (x.isFinite()) x else 0.0
        val y = b0 * input + z1
        z1 = b1 * input - a1 * y + z2
        z2 = b2 * input - a2 * y
        if (!y.isFinite() || !z1.isFinite() || !z2.isFinite()) {
            reset()
            return 0.0
        }
        return y
    }

    /** Aplica o filtro in-place em um quadro PCM16, sem alocar. */
    fun processInPlace(frame: ShortArray) {
        for (i in frame.indices) {
            frame[i] = clampToShort(process(frame[i].toDouble()))
        }
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    companion object {
        private const val MIN_Q = 0.1
        private const val MAX_Q = 20.0
        private const val DEFAULT_Q = 0.7071067811865476

        private fun safeSampleRate(sampleRate: Double): Double =
            if (sampleRate.isFinite() && sampleRate > 0.0) sampleRate else 16000.0

        private fun safeFreq(sampleRate: Double, freqHz: Double): Double {
            val nyquist = sampleRate * 0.5
            val f = if (freqHz.isFinite()) freqHz else 1000.0
            return f.coerceIn(1.0, nyquist * 0.95)
        }

        private fun safeQ(q: Double): Double =
            if (q.isFinite()) q.coerceIn(MIN_Q, MAX_Q) else DEFAULT_Q

        private fun safeGainDb(gainDb: Double): Double =
            if (gainDb.isFinite()) gainDb.coerceIn(-24.0, 24.0) else 0.0

        private fun safeSlope(slope: Double): Double =
            if (slope.isFinite() && slope > 0.0) slope else 1.0

        private fun build(
            b0: Double,
            b1: Double,
            b2: Double,
            a0: Double,
            a1: Double,
            a2: Double,
        ): Biquad {
            val denom = if (a0.isFinite() && abs(a0) > 1e-12) a0 else 1.0
            val nb0 = b0 / denom
            val nb1 = b1 / denom
            val nb2 = b2 / denom
            val na1 = a1 / denom
            val na2 = a2 / denom
            if (!nb0.isFinite() || !nb1.isFinite() || !nb2.isFinite() ||
                !na1.isFinite() || !na2.isFinite()
            ) {
                // Fallback seguro: identidade (nunca propaga NaN/Infinity pelo encadeamento).
                return Biquad(1.0, 0.0, 0.0, 0.0, 0.0)
            }
            return Biquad(nb0, nb1, nb2, na1, na2)
        }

        /** Passa-altas RBJ de 2ª ordem (Q padrão Butterworth 0,707). */
        fun highPass(sampleRate: Double, cutoffHz: Double, q: Double = DEFAULT_Q): Biquad {
            val sr = safeSampleRate(sampleRate)
            val f = safeFreq(sr, cutoffHz)
            val qq = safeQ(q)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * qq)
            return build(
                b0 = (1.0 + c) / 2.0,
                b1 = -(1.0 + c),
                b2 = (1.0 + c) / 2.0,
                a0 = 1.0 + alpha,
                a1 = -2.0 * c,
                a2 = 1.0 - alpha,
            )
        }

        /** Passa-baixas RBJ de 2ª ordem. */
        fun lowPass(sampleRate: Double, cutoffHz: Double, q: Double = DEFAULT_Q): Biquad {
            val sr = safeSampleRate(sampleRate)
            val f = safeFreq(sr, cutoffHz)
            val qq = safeQ(q)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * qq)
            return build(
                b0 = (1.0 - c) / 2.0,
                b1 = 1.0 - c,
                b2 = (1.0 - c) / 2.0,
                a0 = 1.0 + alpha,
                a1 = -2.0 * c,
                a2 = 1.0 - alpha,
            )
        }

        /** Low-shelf RBJ: reforça/corta graves abaixo de [freqHz] mantendo agudos em 0 dB. */
        fun lowShelf(
            sampleRate: Double,
            freqHz: Double,
            gainDb: Double,
            slope: Double = 1.0,
        ): Biquad {
            val sr = safeSampleRate(sampleRate)
            val f = safeFreq(sr, freqHz)
            val a = 10.0.pow(safeGainDb(gainDb) / 40.0)
            val s = safeSlope(slope)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val sinW = sin(w0)
            val alpha = sinW / 2.0 *
                sqrt(((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).coerceAtLeast(0.0))
            val sqrtA = sqrt(a)
            return build(
                b0 = a * ((a + 1.0) - (a - 1.0) * c + 2.0 * sqrtA * alpha),
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * c),
                b2 = a * ((a + 1.0) - (a - 1.0) * c - 2.0 * sqrtA * alpha),
                a0 = (a + 1.0) + (a - 1.0) * c + 2.0 * sqrtA * alpha,
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * c),
                a2 = (a + 1.0) + (a - 1.0) * c - 2.0 * sqrtA * alpha,
            )
        }

        /** High-shelf RBJ: dá brilho/ar acima de [freqHz]. */
        fun highShelf(
            sampleRate: Double,
            freqHz: Double,
            gainDb: Double,
            slope: Double = 1.0,
        ): Biquad {
            val sr = safeSampleRate(sampleRate)
            val f = safeFreq(sr, freqHz)
            val a = 10.0.pow(safeGainDb(gainDb) / 40.0)
            val s = safeSlope(slope)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val sinW = sin(w0)
            val alpha = sinW / 2.0 *
                sqrt(((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).coerceAtLeast(0.0))
            val sqrtA = sqrt(a)
            return build(
                b0 = a * ((a + 1.0) + (a - 1.0) * c + 2.0 * sqrtA * alpha),
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * c),
                b2 = a * ((a + 1.0) + (a - 1.0) * c - 2.0 * sqrtA * alpha),
                a0 = (a + 1.0) - (a - 1.0) * c + 2.0 * sqrtA * alpha,
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * c),
                a2 = (a + 1.0) - (a - 1.0) * c - 2.0 * sqrtA * alpha,
            )
        }

        /** Peaking RBJ: reforça ou corta uma banda estreita ao redor de [freqHz]. */
        fun peaking(
            sampleRate: Double,
            freqHz: Double,
            gainDb: Double,
            q: Double = 1.0,
        ): Biquad {
            val sr = safeSampleRate(sampleRate)
            val f = safeFreq(sr, freqHz)
            val qq = safeQ(q)
            val a = 10.0.pow(safeGainDb(gainDb) / 40.0)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * qq)
            return build(
                b0 = 1.0 + alpha * a,
                b1 = -2.0 * c,
                b2 = 1.0 - alpha * a,
                a0 = 1.0 + alpha / a,
                a1 = -2.0 * c,
                a2 = 1.0 - alpha / a,
            )
        }
    }
}

/**
 * Nivelador/limitador suave compartilhado por captura e reprodução.
 *
 * - Envelope de pico com ataque rápido (segura transientes de consoantes) e release lento
 *   (evita "pumping" e respiração audível).
 * - Ganho desejado = nível-alvo / envelope, limitado a [maxGain] (≈ +12 dB na captura).
 * - Piso de ruído: abaixo de [noiseFloor] o ganho tende a 1, para não levantar chiado/silêncio.
 * - Suavização de ganho separada (ataque mais rápido que release) para não modular a voz.
 * - Soft-limiter com joelho suave e teto [ceiling] < 1,0 (abaixo de 0 dBFS): nunca estoura
 *   nem gera clipping duro, mesmo com entrada em fundo de escala.
 */
private class SoftLeveler(
    sampleRate: Int,
    private val targetLevel: Double,
    private val maxGain: Double,
    private val minGain: Double,
    private val noiseFloor: Double,
    attackMs: Double,
    releaseMs: Double,
    gainAttackMs: Double,
    gainReleaseMs: Double,
    /** Porta de ruído suave: abaixo deste envelope o sinal é atenuado até [gateFloor]. */
    private val gateThreshold: Double = 0.0,
    private val gateFloor: Double = 1.0,
) {
    private val envAttack: Double
    private val envRelease: Double
    private val gainAttack: Double
    private val gainRelease: Double

    private var envelope = 0.0
    private var gain = 1.0

    private val limiterThreshold = 0.88
    private val limiterCeiling = 0.97

    init {
        val sr = sampleRate.coerceAtLeast(1)
        envAttack = timeCoeff(attackMs, sr)
        envRelease = timeCoeff(releaseMs, sr)
        gainAttack = timeCoeff(gainAttackMs, sr)
        gainRelease = timeCoeff(gainReleaseMs, sr)
    }

    private fun timeCoeff(ms: Double, sr: Int): Double {
        val seconds = ms.coerceAtLeast(0.1) / 1000.0
        return 1.0 - exp(-1.0 / (seconds * sr.toDouble()))
    }

    fun process(input: Double): Double {
        val x = if (input.isFinite()) input else 0.0
        val level = abs(x)

        // Envelope de pico: sobe rápido, desce devagar.
        if (level > envelope) {
            envelope += envAttack * (level - envelope)
        } else {
            envelope += envRelease * (level - envelope)
        }
        if (!envelope.isFinite() || envelope < 0.0) envelope = 0.0

        val rawDesired = if (envelope > 1e-9) {
            (targetLevel / envelope).coerceIn(minGain, maxGain)
        } else {
            maxGain
        }
        // Transição suave no piso: em silêncio/ruído muito baixo o ganho fica em 1.
        val agcMix = ((envelope - noiseFloor) / noiseFloor).coerceIn(0.0, 1.0)
        val desired = 1.0 + (rawDesired - 1.0) * agcMix

        // Reduzir ganho é mais rápido que aumentar (evita bombear a voz).
        if (desired < gain) {
            gain += gainAttack * (desired - gain)
        } else {
            gain += gainRelease * (desired - gain)
        }
        if (!gain.isFinite()) gain = 1.0
        gain = gain.coerceIn(minGain, maxGain)

        // Porta de ruído suave (por envelope de entrada, antes do ganho): reduz chiado/ruído
        // de fundo sem cortar consoantes de fala normal.
        val gate = if (gateThreshold > 0.0 && gateFloor < 1.0) {
            val g = (envelope / gateThreshold).coerceIn(0.0, 1.0)
            // Curva quadrática: fecha mais forte sobre ruído baixo e abre rápido na voz.
            val shaped = g * g
            gateFloor + (1.0 - gateFloor) * shaped
        } else {
            1.0
        }
        return softLimit(x * gain * gate)
    }

    private fun softLimit(y: Double): Double {
        if (!y.isFinite()) return 0.0
        val mag = abs(y)
        if (mag <= limiterThreshold) return y
        val range = limiterCeiling - limiterThreshold
        val excess = mag - limiterThreshold
        // y = excesso / (excesso + range): derivada 1 no limiar e assíntota no teto.
        val limited = limiterThreshold + range * (excess / (excess + range))
        return if (y >= 0.0) limited else -limited
    }

    fun reset() {
        envelope = 0.0
        gain = 1.0
    }
}

/**
 * DSP de captura de voz (PCM16 mono 16 kHz), puro em Kotlin/JVM.
 *
 * Objetivo: voz encorpada, inteligível e sem timbre "de lata" antes do G.711 µ-law.
 * Cadeia:
 * 1. Passa-altas ~78 Hz: remove rumble/vento/manuseio sem tirar o corpo da voz.
 * 2. Low-shelf +2,8 dB em 220 Hz: devolve corpo/peito que microfones pequenos perdem.
 * 3. Peaking -1,5 dB em 480 Hz (Q≈1): tira o "caixa/caixinha" da ressonância média.
 * 4. Peaking +3,0 dB em 3 kHz (Q≈1): presença e inteligibilidade das consoantes.
 * 5. High-shelf +1,5 dB em 5,5 kHz: brilho/ar sutil, sem ficar sibilante.
 * 6. Nivelador/limitador suave: AGC com ganho máx. 4×, piso de ruído e soft-limiter < 0 dBFS.
 *
 * `process` é in-place e não aloca por quadro. `reset` deve ser chamado a cada turno de fala.
 */
class VoiceCaptureDsp(sampleRate: Int = 16000) {
    private val sr = if (sampleRate > 0) sampleRate else 16000
    private val filters = arrayOf(
        Biquad.highPass(sr.toDouble(), 78.0, 0.7071067811865476),
        Biquad.lowShelf(sr.toDouble(), 220.0, 2.8, 1.0),
        Biquad.peaking(sr.toDouble(), 480.0, -1.5, 1.0),
        Biquad.peaking(sr.toDouble(), 3000.0, 3.0, 1.0),
        Biquad.highShelf(sr.toDouble(), 5500.0, 0.5, 1.0),
        // Corta o topo (6,8–8 kHz), onde ficam chiado de microfone/codec, sem afetar voz.
        Biquad.lowPass(sr.toDouble(), 6800.0, 0.7071067811865476),
    )
    private val leveler = SoftLeveler(
        sampleRate = sr,
        targetLevel = 0.20,
        maxGain = 2.5, // ~+8 dB (evita amplificar ruído de microfone em celulares ruidosos)
        minGain = 0.1,
        noiseFloor = 0.004,
        attackMs = 5.0,
        releaseMs = 250.0,
        gainAttackMs = 8.0,
        gainReleaseMs = 180.0,
        gateThreshold = 0.012, // porta suave e mais gradual para não picotar fala baixa
        gateFloor = 0.22,
    )

    @Synchronized
    fun process(frame: ShortArray) {
        val n = frame.size
        var i = 0
        while (i < n) {
            var x = frame[i].toDouble() / 32768.0
            if (!x.isFinite()) x = 0.0
            var f = 0
            while (f < filters.size) {
                x = filters[f].process(x)
                f++
            }
            val y = leveler.process(x)
            frame[i] = clampToShort(y * 32768.0)
            i++
        }
    }

    @Synchronized
    fun reset() {
        var i = 0
        while (i < filters.size) {
            filters[i].reset()
            i++
        }
        leveler.reset()
    }
}

/**
 * DSP de reprodução de voz (PCM16 mono 16 kHz), puro em Kotlin/JVM.
 *
 * EQ complementar e mais suave que a captura, para compensar alto-falantes/fones diferentes
 * sem empilhar reforço demais:
 * 1. Low-shelf +1,8 dB em 200 Hz: corpo em aparelhos com som fino.
 * 2. Peaking -1,0 dB em 450 Hz (Q≈1): reduz o "caixa" remanescente.
 * 3. Peaking +2,0 dB em 2,8 kHz (Q≈1): clareza das consoantes.
 * 4. High-shelf +1,0 dB em 6 kHz: um pouco de brilho.
 * 5. Nivelador/limitador suave (ganho máx. 3×) para igualar volumes e nunca estourar.
 *
 * `process` é in-place e não aloca por quadro. `reset` deve ser chamado a cada novo turno.
 */
class VoicePlaybackDsp(sampleRate: Int = 16000) {
    private val sr = if (sampleRate > 0) sampleRate else 16000
    private val filters = arrayOf(
        Biquad.lowShelf(sr.toDouble(), 200.0, 1.8, 1.0),
        Biquad.peaking(sr.toDouble(), 450.0, -1.0, 1.0),
        Biquad.peaking(sr.toDouble(), 2800.0, 2.0, 1.0),
        Biquad.highShelf(sr.toDouble(), 5500.0, 0.5, 1.0),
        Biquad.lowPass(sr.toDouble(), 6800.0, 0.7071067811865476),
    )
    private val leveler = SoftLeveler(
        sampleRate = sr,
        targetLevel = 0.20,
        maxGain = 2.0,
        minGain = 0.1,
        noiseFloor = 0.004,
        attackMs = 8.0,
        releaseMs = 300.0,
        gainAttackMs = 10.0,
        gainReleaseMs = 220.0,
        gateThreshold = 0.010,
        gateFloor = 0.22,
    )

    @Synchronized
    fun process(frame: ShortArray) {
        val n = frame.size
        var i = 0
        while (i < n) {
            var x = frame[i].toDouble() / 32768.0
            if (!x.isFinite()) x = 0.0
            var f = 0
            while (f < filters.size) {
                x = filters[f].process(x)
                f++
            }
            val y = leveler.process(x)
            frame[i] = clampToShort(y * 32768.0)
            i++
        }
    }

    @Synchronized
    fun reset() {
        var i = 0
        while (i < filters.size) {
            filters[i].reset()
            i++
        }
        leveler.reset()
    }
}

/** Converte para Short com arredondamento e saturação segura (NaN/Infinity -> 0). */
private fun clampToShort(value: Double): Short {
    if (!value.isFinite()) return 0
    val rounded = round(value)
    return when {
        rounded >= Short.MAX_VALUE.toDouble() -> Short.MAX_VALUE
        rounded <= Short.MIN_VALUE.toDouble() -> Short.MIN_VALUE
        else -> rounded.toInt().toShort()
    }
}
