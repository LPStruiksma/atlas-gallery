package nl.atlas.gallery.featurespeech

enum class SpeechLanguage { EN, NL }

/** Coarse disjoint window bounds in milliseconds, not speech-token alignment. */
data class SpeechSegment(val startMs: Long, val endMs: Long, val text: String)

/** A caller-owned model session for one transcription; close releases all native resources. */
internal interface SpeechWindowDecoder : AutoCloseable {
    fun decode(pcm: FloatArray, language: SpeechLanguage): String
}

/**
 * Unwired, synchronous 16 kHz mono PCM engine. Input chunks can be arbitrarily
 * sized and empty; samples must be finite. The input sequence is consumed once.
 * Only one window is buffered; output is returned only after the whole sequence
 * and decoder close succeed. Digital-zero windows need no model. This is not VAD.
 */
internal class SpeechWindowEngine(private val openDecoder: () -> SpeechWindowDecoder) {
    companion object {
        const val SAMPLE_RATE = 16000
        const val WINDOW_SAMPLES = 30 * SAMPLE_RATE
    }

    fun transcribe(frames: Sequence<FloatArray>, language: SpeechLanguage): List<SpeechSegment> {
        val window = FloatArray(WINDOW_SAMPLES)
        val output = mutableListOf<SpeechSegment>()
        var size = 0
        var startSample = 0L
        var audible = false
        var decoder: SpeechWindowDecoder? = null
        var failure: Throwable? = null

        fun flush() {
            if (size == 0) return
            val endSample = Math.addExact(startSample, size.toLong())
            if (audible) {
                val session = decoder ?: openDecoder().also { decoder = it }
                // Do not share the reusable buffer with the native decoder.
                val text = session.decode(window.copyOf(size), language).trim()
                if (text.isNotEmpty()) {
                    val endMs = endSample / 16 + if (endSample % 16 == 0L) 0 else 1
                    output.add(SpeechSegment(startSample / 16, endMs, text))
                }
            }
            startSample = endSample
            size = 0
            audible = false
        }

        try {
            for (frame in frames) {
                for (sample in frame) {
                    require(sample.isFinite()) { "Non-finite PCM at sample ${startSample + size}" }
                    window[size++] = sample
                    if (sample != 0f) audible = true
                    if (size == WINDOW_SAMPLES) flush()
                }
            }
            flush()
            return output.toList()
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            try {
                decoder?.close()
            } catch (closeError: Throwable) {
                val original = failure
                if (original == null) throw closeError
                if (original !== closeError) original.addSuppressed(closeError)
            }
        }
    }
}
