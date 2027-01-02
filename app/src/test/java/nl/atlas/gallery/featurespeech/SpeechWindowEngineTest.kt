package nl.atlas.gallery.featurespeech

import org.junit.Assert.*
import org.junit.Test

class SpeechWindowEngineTest {
    private class Decoder(
        private val answer: (FloatArray, SpeechLanguage) -> String
    ) : SpeechWindowDecoder {
        var closed = false
        override fun decode(pcm: FloatArray, language: SpeechLanguage): String {
            check(!closed)
            return answer(pcm, language)
        }
        override fun close() { closed = true }
    }

    @Test fun emptyAndDigitalSilenceReturnNoSegments() {
        val engine = SpeechWindowEngine { error("silence should not open model") }
        assertTrue(engine.transcribe(emptySequence(), SpeechLanguage.EN).isEmpty())
        assertTrue(engine.transcribe(sequenceOf(FloatArray(480001)), SpeechLanguage.NL).isEmpty())
    }

    @Test fun arbitraryChunksAndTailHaveOrderedCoarseBounds() {
        val received = mutableListOf<Int>()
        val decoder = Decoder { pcm, lang ->
            assertEquals(SpeechLanguage.NL, lang)
            received += pcm.size
            if (pcm.size == 480000) "first" else "tail"
        }
        val engine = SpeechWindowEngine { decoder }
        val result = engine.transcribe(
            sequenceOf(FloatArray(123) { .5f }, FloatArray(480000) { -.5f }, floatArrayOf(.2f)),
            SpeechLanguage.NL
        )
        assertEquals(listOf(480000, 124), received)
        assertEquals(listOf(SpeechSegment(0, 30000, "first"), SpeechSegment(30000, 30008, "tail")), result)
        assertTrue(decoder.closed)
    }

    @Test fun silentMiddleAndKnownOffsetPreserveTimeline() {
        val decoder = Decoder { _, _ -> " word " }
        val engine = SpeechWindowEngine { decoder }
        val result = engine.transcribe(
            sequenceOf(FloatArray(480000), FloatArray(480000) { .1f }, FloatArray(480000), floatArrayOf(.5f)),
            SpeechLanguage.EN
        )
        assertEquals(listOf(SpeechSegment(30000, 60000, "word"), SpeechSegment(90000, 90001, "word")), result)
        assertTrue(decoder.closed)
    }

    @Test fun nonFiniteInputFailsAndClosesEvenAfterFirstWindow() {
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val current = Decoder { _, _ -> "first" }
            val e = SpeechWindowEngine { current }
            try {
                e.transcribe(sequenceOf(FloatArray(480000) { .1f }, floatArrayOf(invalid)), SpeechLanguage.EN)
                fail("nonfinite PCM accepted")
            } catch (_: IllegalArgumentException) {
                assertTrue(current.closed)
            }
        }
    }

    @Test fun decodeFailureIsNotPartialSuccessAndCloses() {
        var calls = 0
        val decoder = Decoder { _, _ ->
            if (++calls == 1) "first" else throw IllegalStateException("decode failed")
        }
        try {
            SpeechWindowEngine { decoder }.transcribe(
                sequenceOf(FloatArray(480001) { .1f }), SpeechLanguage.EN
            )
            fail("partial success")
        } catch (e: IllegalStateException) {
            assertEquals("decode failed", e.message)
            assertTrue(decoder.closed)
        }
    }

    @Test fun sourceFailureClosesAndPreservesOriginalError() {
        val decoder = Decoder { _, _ -> "first" }
        val frames = sequence {
            yield(FloatArray(480000) { .1f })
            throw IllegalStateException("PCM source failed")
        }
        try {
            SpeechWindowEngine { decoder }.transcribe(frames, SpeechLanguage.EN)
            fail("source failure swallowed")
        } catch (e: IllegalStateException) {
            assertEquals("PCM source failed", e.message)
            assertTrue(decoder.closed)
        }
    }

    @Test fun failedClosePropagatesAfterSuccessfulDecode() {
        val original = IllegalStateException("native close failed")
        val decoder = object : SpeechWindowDecoder {
            override fun decode(pcm: FloatArray, language: SpeechLanguage) = "heard"
            override fun close(): Unit = throw original
        }
        try {
            SpeechWindowEngine { decoder }.transcribe(
                sequenceOf(floatArrayOf(.1f)), SpeechLanguage.EN
            )
            fail("close failure swallowed")
        } catch (error: IllegalStateException) {
            assertSame(original, error)
        }
    }

    @Test fun decodeFailureKeepsCloseFailureSuppressed() {
        val original = IllegalStateException("native decode failed")
        val closeError = IllegalStateException("native close failed")
        val decoder = object : SpeechWindowDecoder {
            override fun decode(pcm: FloatArray, language: SpeechLanguage): String = throw original
            override fun close(): Unit = throw closeError
        }
        try {
            SpeechWindowEngine { decoder }.transcribe(
                sequenceOf(floatArrayOf(.1f)), SpeechLanguage.EN
            )
            fail("decode failure swallowed")
        } catch (error: IllegalStateException) {
            assertSame(original, error)
            assertEquals(1, error.suppressed.size)
            assertSame(closeError, error.suppressed[0])
        }
    }

    @Test fun modelOpenFailurePropagates() {
        for (message in listOf("missing model", "corrupt graph")) {
            try {
                SpeechWindowEngine { throw IllegalStateException(message) }
                    .transcribe(sequenceOf(floatArrayOf(.1f)), SpeechLanguage.EN)
                fail("model failure swallowed")
            } catch (e: IllegalStateException) {
                assertEquals(message, e.message)
            }
        }
    }

    @Test fun repeatedCallsUseFreshDecoderAndDropBlankText() {
        val opened = mutableListOf<Decoder>()
        val engine = SpeechWindowEngine {
            Decoder { pcm, _ -> if (pcm.size == 480000) " " else "ok" }.also { opened += it }
        }
        fun run() = engine.transcribe(sequenceOf(FloatArray(480001) { .1f }), SpeechLanguage.EN)
        assertEquals(listOf(SpeechSegment(30000, 30001, "ok")), run())
        assertEquals(listOf(SpeechSegment(30000, 30001, "ok")), run())
        assertEquals(2, opened.size)
        assertTrue(opened.all { it.closed })
    }
}
