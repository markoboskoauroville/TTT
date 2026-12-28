package dev.patrickgold.florisboard.dictate.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 16 kHz is made fast AND with the same sound as the first formula, which worked out sine and cosine again for every tap
 * of every sample (110 s of sound took over 100 s on the test phone). No phone, no door:
 *   ./gradlew :app:testDebugUnitTest --tests '*MaResampleTest'
 */
class MaResampleTest {
    private val folder: File = File.createTempFile("resample", "").also { it.delete(); it.mkdirs() }

    @AfterTest fun clean() { folder.deleteRecursively() }

    @Test fun `48 kHz, one and a half seconds, the same as the old formula`() = same(1.5, 48_000)

    @Test fun `44100 Hz, one and a half seconds, the same as the old formula`() = same(1.5, 44_100)

    @Test fun `48 kHz, 110 seconds, the same as the old formula`() = same(110.0, 48_000)

    @Test fun `110 seconds at 48 kHz, three times, each under a fifth of the old formula's time`() {
        val input = sound(110.0, 48_000)
        val src = wav(input, 48_000)
        val before = System.nanoTime()
        oldFormula(input, 48_000, 16_000)
        val old = (System.nanoTime() - before) / 1e9
        val took = List(3) {
            val start = System.nanoTime()
            assertNotNull(MaResample.toTargetRate(src))
            (System.nanoTime() - start) / 1e9
        }
        println("TIME 110 s at 48 kHz, today's code: " + took.joinToString { "%.2f s".format(it) } + "; the old formula: %.2f s".format(old))
        assertTrue(took.max() < old / TIMES_FASTER, "the slowest took %.2f s, a fifth of the old formula's time is %.2f s".format(took.max(), old / TIMES_FASTER))
        assertTrue(took.max() < LIMIT_S, "the slowest took %.2f s, the limit is %.1f s".format(took.max(), LIMIT_S))
    }

    private fun same(seconds: Double, rate: Int) {
        val input = sound(seconds, rate)
        val out = assertNotNull(MaResample.toTargetRate(wav(input, rate))).readBytes()
        val head = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16_000, head.getInt(24))
        val today = ShortArray((out.size - 44) / 2) { head.getShort(44 + 2 * it) }
        val start = System.nanoTime()
        val old = oldFormula(input, rate, 16_000)
        println("TIME %.1f s at %d Hz, the old formula: %.2f s".format(seconds, rate, (System.nanoTime() - start) / 1e9))
        assertEquals(old.size, today.size, "samples")
        val wrong = old.indices.filter { old[it] != today[it] }
        assertTrue(wrong.isEmpty(), "${wrong.size} of ${old.size} samples differ, the first at ${wrong.firstOrNull()}")
    }

    /** A tone that moves, noise over the whole band and stretches of silence, the same on every run; loud enough to be cut at the top. */
    private fun sound(seconds: Double, rate: Int): ShortArray {
        val chance = Random(28122026)
        return ShortArray((seconds * rate).toInt()) { i ->
            val t = i.toDouble() / rate
            val v = 14_000 * sin(2 * PI * (200 + 40 * sin(3 * t)) * t) + 9_000 * chance.nextGaussian()
            if (t % 1.0 > 0.9) 0 else v.coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
    }

    private fun wav(pcm: ShortArray, rate: Int): File {
        val b = ByteBuffer.allocate(44 + 2 * pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + 2 * pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(rate).putInt(2 * rate).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(2 * pcm.size)
        pcm.forEach { b.putShort(it) }
        return File(folder, "talk_$rate.wav").apply { writeBytes(b.array()) }
    }

    /** MaResample.resample, sinc and hann as they were in d4dea62, before 4ca13fd: word for word. Not to be made faster. */
    private fun oldFormula(input: ShortArray, from: Int, to: Int): ShortArray {
        val ratio = to.toDouble() / from.toDouble()
        val cutoff = if (ratio < 1.0) 0.5 * ratio else 0.5
        val outLen = (input.size * ratio).toInt()
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val center = i / ratio
            val nearest = center.toInt()
            var acc = 0.0
            var norm = 0.0
            val first = maxOf(0, nearest - HALF_TAPS)
            val last = min(input.size - 1, nearest + HALF_TAPS)
            for (j in first..last) {
                val t = center - j
                val w = hann(t)
                if (w == 0.0) continue
                val h = sinc(2.0 * cutoff * t) * 2.0 * cutoff * w
                acc += input[j] * h
                norm += h
            }
            val v = if (abs(norm) > 1e-9) acc / norm else 0.0
            out[i] = v.coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
        return out
    }

    private fun sinc(x: Double): Double =
        if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)

    private fun hann(t: Double): Double {
        val a = abs(t)
        if (a > HALF_TAPS) return 0.0
        return 0.5 * (1.0 + cos(PI * a / HALF_TAPS))
    }

    private companion object {
        const val HALF_TAPS = 32
        const val TIMES_FASTER = 5     // against the old formula on the same machine, so it holds on any (S, 28.12.2026)
        const val LIMIT_S = 5.0        // the wall beside it
    }
}
