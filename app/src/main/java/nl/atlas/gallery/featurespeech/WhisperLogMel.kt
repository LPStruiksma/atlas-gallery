package nl.atlas.gallery.featurespeech

import kotlin.math.*

/** Whisper small's 80x3000 feature tensor, flattened band-major. */
internal class WhisperLogMel(filters: Array<FloatArray>) {
    private val mel: Array<FloatArray>

    init {
        require(filters.size == 80 && filters.all { row ->
            row.size == 201 && row.all { it.isFinite() && it >= 0f }
        }) { "Expected finite nonnegative 80x201 mel filters" }
        mel = Array(80) { filters[it].copyOf() }
    }

    private val hann = DoubleArray(400) { .5 - .5 * cos(2 * PI * it / 400) }
    // Factor the 400-point DFT into 20x20. First transform across r
    // for n=20*r+s, then combine with the k*s phase.
    private val innerCos = Array(20) { q -> DoubleArray(20) { r -> cos(2 * PI * q * r / 20) } }
    private val innerSin = Array(20) { q -> DoubleArray(20) { r -> -sin(2 * PI * q * r / 20) } }
    private val outerCos = Array(201) { k -> DoubleArray(20) { s -> cos(2 * PI * k * s / 400) } }
    private val outerSin = Array(201) { k -> DoubleArray(20) { s -> -sin(2 * PI * k * s / 400) } }

    fun compute(pcm: FloatArray): FloatArray {
        require(pcm.size <= SpeechWindowEngine.WINDOW_SAMPLES && pcm.all { it.isFinite() })
        val result = FloatArray(80 * 3000)
        val frame = DoubleArray(400)
        val real = Array(20) { DoubleArray(20) }
        val imag = Array(20) { DoubleArray(20) }
        val power = DoubleArray(201)
        var peak = -10.0
        for (t in 0 until 3000) {
            var nonzero = false
            for (n in frame.indices) {
                val raw = t * 160 + n - 200
                val index = when {
                    raw < 0 -> -raw
                    raw >= 480000 -> 2 * 479999 - raw
                    else -> raw
                }
                val sample = pcm.getOrElse(index) { 0f } * hann[n]
                frame[n] = sample
                if (sample != 0.0) nonzero = true
            }
            if (!nonzero) {
                for (band in 0 until 80) result[band * 3000 + t] = -10f
                continue
            }
            for (q in 0 until 20) {
                for (s in 0 until 20) {
                    var re = 0.0
                    var im = 0.0
                    for (r in 0 until 20) {
                        val sample = frame[20 * r + s]
                        re += sample * innerCos[q][r]
                        im += sample * innerSin[q][r]
                    }
                    real[q][s] = re
                    imag[q][s] = im
                }
            }
            for (k in 0..200) {
                val q = k % 20
                var re = 0.0
                var im = 0.0
                for (s in 0 until 20) {
                    val c = outerCos[k][s]
                    val si = outerSin[k][s]
                    re += real[q][s] * c - imag[q][s] * si
                    im += real[q][s] * si + imag[q][s] * c
                }
                power[k] = re * re + im * im
            }
            for (band in 0 until 80) {
                var energy = 0.0
                for (k in 0..200) energy += mel[band][k] * power[k]
                val log = log10(max(1e-10, energy))
                result[band * 3000 + t] = log.toFloat()
                peak = max(peak, log)
            }
        }
        for (i in result.indices) result[i] = ((max(result[i].toDouble(), peak - 8.0) + 4.0) / 4.0).toFloat()
        return result
    }
}
