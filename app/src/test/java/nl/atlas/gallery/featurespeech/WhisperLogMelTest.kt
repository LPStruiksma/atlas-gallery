package nl.atlas.gallery.featurespeech

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class WhisperLogMelTest {
    private val filters = Array(80) { band -> FloatArray(201) { bin -> if (bin == band * 2) 1f else 0f } }

    @Test fun zeroWindowHasWhisperFloor() {
        val mel = WhisperLogMel(filters).compute(FloatArray(10))
        assertEquals(80 * 3000, mel.size)
        assertTrue(mel.all { abs(it - (-1.5f)) < 1e-6 })
    }

    @Test fun firstFrameMatchesIndependentDirectDftWithReflectPadding() {
        val pcm = FloatArray(1000) { i -> (sin(i * .037) + .2 * cos(i * .23)).toFloat() }
        val actual = WhisperLogMel(filters).compute(pcm)
        // The entire output shares one dynamic-range clamp. Derive its peak
        // independently using a sparse signal's first few nonzero frames.
        val expected = Array(80) { DoubleArray(8) }
        var peak = -10.0
        for (frame in 0 until 8) {
            for (band in 0 until 80) {
                val k = band * 2
                var re = 0.0
                var im = 0.0
                for (n in 0 until 400) {
                    val raw = frame * 160 + n - 200
                    val index = if (raw < 0) -raw else raw
                    val sample = pcm.getOrElse(index) { 0f } * (.5 - .5 * cos(2 * PI * n / 400))
                    re += sample * cos(2 * PI * k * n / 400)
                    im -= sample * sin(2 * PI * k * n / 400)
                }
                val log = log10(max(1e-10, re * re + im * im))
                expected[band][frame] = log
                peak = max(peak, log)
            }
        }
        for (band in 0 until 80) {
            for (frame in 0 until 8) {
                val value = ((max(expected[band][frame], peak - 8) + 4) / 4).toFloat()
                assertEquals("band=$band frame=$frame", value, actual[band * 3000 + frame], 2e-5f)
            }
        }
        assertEquals(((max(-10.0, peak - 8) + 4) / 4).toFloat(), actual[2999], 2e-5f)
    }

    @Test fun rejectsOversizeAndInvalidFilterShape() {
        try {
            WhisperLogMel(Array(79) { FloatArray(201) })
            fail("bad filter shape")
        } catch (_: IllegalArgumentException) { }
        try {
            WhisperLogMel(filters).compute(FloatArray(480001))
            fail("oversize window")
        } catch (_: IllegalArgumentException) { }
    }
}
