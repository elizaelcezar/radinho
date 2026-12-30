package app.radinho.ptt

import app.radinho.ptt.audio.Biquad
import app.radinho.ptt.audio.VoiceCaptureDsp
import app.radinho.ptt.audio.VoicePlaybackDsp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDspTest {
    private val sampleRate = 16000

    private fun sine(freqHz: Double, amp: Double, count: Int): ShortArray =
        ShortArray(count) { i ->
            (sin(2.0 * PI * freqHz * i / sampleRate) * amp).roundToInt().toShort()
        }

    private fun rms(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double {
        var sum = 0.0
        val n = (to - from).coerceAtLeast(1)
        for (i in from until to) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / n)
    }

    private fun peak(samples: ShortArray): Int {
        var max = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > max) max = a
        }
        return max
    }

    /** Magnitude de um tom via Goertzel (janela com ciclos inteiros evita vazamento). */
    private fun toneMagnitude(
        samples: ShortArray,
        freqHz: Double,
        from: Int,
        to: Int,
    ): Double {
        val k = 2.0 * PI * freqHz / sampleRate
        val coeff = 2.0 * cos(k)
        var s1 = 0.0
        var s2 = 0.0
        for (i in from until to) {
            val s0 = samples[i].toDouble() + coeff * s1 - s2
            s2 = s1
            s1 = s0
        }
        val real = s1 - s2 * cos(k)
        val imag = s2 * sin(k)
        return sqrt(real * real + imag * imag) / (to - from).coerceAtLeast(1)
    }

    private fun filteredRms(
        filter: Biquad,
        freqHz: Double,
        amp: Double,
        total: Int = 8000,
    ): Double {
        val warmup = total / 2
        var sum = 0.0
        var count = 0
        for (i in 0 until total) {
            val x = sin(2.0 * PI * freqHz * i / sampleRate) * amp
            val y = filter.process(x)
            if (i >= warmup) {
                sum += y * y
                count++
            }
        }
        return sqrt(sum / count.coerceAtLeast(1))
    }

    @Test
    fun highPassAttenuates40HzComparedWith200Hz() {
        val hp = Biquad.highPass(sampleRate.toDouble(), 80.0)
        val rms40 = filteredRms(hp, 40.0, 10000.0)
        hp.reset()
        val rms200 = filteredRms(hp, 200.0, 10000.0)
        // Em 80 Hz/2ª ordem, 40 Hz fica bem abaixo de 200 Hz (teórico ~0,25; folga generosa).
        assertTrue(
            "HP deveria atenuar 40 Hz (rms=$rms40) frente a 200 Hz (rms=$rms200)",
            rms40 < rms200 * 0.5,
        )
    }

    @Test
    fun presenceBoostAt3kIncreasesRatioOver1kInCompositeSignal() {
        val n = sampleRate // 1 s
        val input = ShortArray(n) { i ->
            val t = i.toDouble() / sampleRate
            val v = sin(2.0 * PI * 1000.0 * t) * 2500.0 + sin(2.0 * PI * 3000.0 * t) * 2500.0
            v.roundToInt().toShort()
        }
        val output = input.copyOf()
        VoiceCaptureDsp(sampleRate).process(output)

        val from = n / 2
        val to = n
        val ratioIn = toneMagnitude(input, 3000.0, from, to) /
            toneMagnitude(input, 1000.0, from, to)
        val ratioOut = toneMagnitude(output, 3000.0, from, to) /
            toneMagnitude(output, 1000.0, from, to)
        // Presença +3 dB em 3 kHz eleva a relação 3k/1k (teórico ~1,4×; limiar com folga).
        assertTrue(
            "Relação 3k/1k deveria aumentar: antes=$ratioIn depois=$ratioOut",
            ratioOut > ratioIn * 1.2,
        )
    }

    @Test
    fun lowShelfAddsBodyAt200Hz() {
        val n = sampleRate
        val input = ShortArray(n) { i ->
            val t = i.toDouble() / sampleRate
            val v = sin(2.0 * PI * 200.0 * t) * 2500.0 + sin(2.0 * PI * 1000.0 * t) * 2500.0
            v.roundToInt().toShort()
        }
        val output = input.copyOf()
        VoiceCaptureDsp(sampleRate).process(output)

        val from = n / 2
        val to = n
        val ratioIn = toneMagnitude(input, 200.0, from, to) /
            toneMagnitude(input, 1000.0, from, to)
        val ratioOut = toneMagnitude(output, 200.0, from, to) /
            toneMagnitude(output, 1000.0, from, to)
        // Low-shelf +2,8 dB em 220 Hz dá corpo em 200 Hz (teórico ~1,17×; limiar folgado).
        assertTrue(
            "Relação 200 Hz/1 kHz deveria aumentar: antes=$ratioIn depois=$ratioOut",
            ratioOut > ratioIn * 1.1,
        )
    }

    @Test
    fun levelerBoostsQuietSignalAndContainsLoudSignalWithoutOverflow() {
        val n = sampleRate

        val quiet = sine(440.0, 800.0, n)
        val quietOut = quiet.copyOf()
        VoiceCaptureDsp(sampleRate).process(quietOut)
        val quietInRms = rms(quiet, n / 2)
        val quietOutRms = rms(quietOut, n / 2)
        assertTrue(
            "Sinal baixo deveria ser reforçado: entrada=$quietInRms saída=$quietOutRms",
            quietOutRms > quietInRms * 1.5,
        )
        assertTrue("Saída baixa não pode estourar: pico=${peak(quietOut)}", peak(quietOut) < 32767)

        val loud = sine(440.0, 30000.0, n)
        val loudOut = loud.copyOf()
        VoiceCaptureDsp(sampleRate).process(loudOut)
        val loudInRms = rms(loud, n / 2)
        val loudOutRms = rms(loudOut, n / 2)
        assertTrue(
            "Sinal alto deveria ser contido: entrada=$loudInRms saída=$loudOutRms",
            loudOutRms < loudInRms * 0.7,
        )
        assertTrue(
            "Sinal alto não pode saturar o Short: pico=${peak(loudOut)}",
            peak(loudOut) < 32000,
        )
    }

    @Test
    fun playbackLevelerAlsoCompensatesQuietAndLoudSignals() {
        val n = sampleRate
        val quiet = sine(440.0, 800.0, n)
        val quietOut = quiet.copyOf()
        VoicePlaybackDsp(sampleRate).process(quietOut)
        assertTrue(
            "Reprodução deveria reforçar sinal baixo",
            rms(quietOut, n / 2) > rms(quiet, n / 2) * 1.4,
        )

        val loud = sine(440.0, 30000.0, n)
        val loudOut = loud.copyOf()
        VoicePlaybackDsp(sampleRate).process(loudOut)
        assertTrue("Reprodução não pode estourar: pico=${peak(loudOut)}", peak(loudOut) < 32000)
    }

    @Test
    fun outputAlwaysStaysWithinShortRangeEvenWithExtremeInput() {
        val extreme = ShortArray(960) { i ->
            when {
                i < 320 -> Short.MAX_VALUE
                i < 640 -> Short.MIN_VALUE
                i % 2 == 0 -> Short.MAX_VALUE
                else -> Short.MIN_VALUE
            }
        }

        fun assertSafe(frame: ShortArray, label: String) {
            for (s in frame) {
                assertTrue(
                    "$label: amostra fora de faixa segura (overflow/clipping): $s",
                    abs(s.toInt()) < 32767,
                )
            }
        }

        val captureFrame = extreme.copyOf()
        VoiceCaptureDsp(sampleRate).process(captureFrame)
        assertSafe(captureFrame, "captura")

        val playbackFrame = extreme.copyOf()
        VoicePlaybackDsp(sampleRate).process(playbackFrame)
        assertSafe(playbackFrame, "reprodução")

        // Rajada mista (impulso + seno + silêncio) também não pode gerar valores extremos.
        val mixed = ShortArray(2000) { i ->
            when {
                i == 0 -> Short.MAX_VALUE
                i == 1 -> Short.MIN_VALUE
                i < 1000 -> (sin(2.0 * PI * 1000.0 * i / sampleRate) * 32767.0).roundToInt().toShort()
                else -> 0
            }
        }
        val out = mixed.copyOf()
        VoiceCaptureDsp(sampleRate).process(out)
        assertTrue("Saída mista fora de faixa: pico=${peak(out)}", peak(out) < 32767)
    }

    @Test
    fun resetClearsStateAndMatchesFreshInstance() {
        val dsp = VoiceCaptureDsp(sampleRate)
        val warmup = sine(440.0, 12000.0, 1600)
        dsp.process(warmup)

        dsp.reset()
        val silence = ShortArray(320)
        dsp.process(silence)
        for (s in silence) {
            assertTrue("Após reset, silêncio deveria sair zerado: $s", s.toInt() == 0)
        }

        val probe = sine(300.0, 5000.0, 1600)
        val afterReset = probe.copyOf()
        dsp.process(afterReset)
        val fresh = probe.copyOf()
        VoiceCaptureDsp(sampleRate).process(fresh)
        assertTrue("Reset deveria restaurar o estado inicial (captura)", afterReset.contentEquals(fresh))

        val player = VoicePlaybackDsp(sampleRate)
        player.process(sine(440.0, 12000.0, 1600))
        player.reset()
        val silenceOut = ShortArray(320)
        player.process(silenceOut)
        for (s in silenceOut) {
            assertTrue("Após reset, silêncio deveria sair zerado na reprodução: $s", s.toInt() == 0)
        }
        val playbackProbe = sine(300.0, 5000.0, 1600)
        val playbackAfterReset = playbackProbe.copyOf()
        player.process(playbackAfterReset)
        val playbackFresh = playbackProbe.copyOf()
        VoicePlaybackDsp(sampleRate).process(playbackFresh)
        assertTrue(
            "Reset deveria restaurar o estado inicial (reprodução)",
            playbackAfterReset.contentEquals(playbackFresh),
        )
    }
}
