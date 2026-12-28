package nl.atlas.gallery.featurespeech

import org.junit.Assert.*
import org.junit.Test

class WhisperDecodeTest {
    @Test fun byteLevelDecodeJoinsUtf8AcrossTokensAndSkipsSpecials() {
        // GPT-2 byte alphabet: space -> U+0120, UTF-8 c3 a9 -> Ã ©.
        val vocab = mapOf(0 to "Ġcaf", 1 to "Ã", 2 to "©", 3 to "<|endoftext|>")
        val decoder = WhisperByteDecoder(vocab, setOf(3))
        assertEquals(" café", decoder.decode(listOf(0, 1, 3, 2)))
        assertEquals("", decoder.decode(listOf(3)))
        try {
            decoder.decode(listOf(99))
            fail("unknown token accepted")
        } catch (_: IllegalArgumentException) {}
    }

    private fun greedy(limit: Int = 200) = WhisperGreedy(
        start = 1, english = 2, dutch = 3, transcribe = 4,
        noTimestamps = 5, end = 0, suppressed = setOf(7),
        beginSuppressed = setOf(6), maxSteps = limit
    )

    @Test fun forcedLanguageSuppressionAndCacheInput() {
        for (lang in SpeechLanguage.values()) {
            val calls = mutableListOf<Pair<List<Long>, Boolean>>()
            val out = greedy().decode(lang) { ids, cached ->
                calls += ids.toList() to cached
                when (calls.size) {
                    1 -> floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 99f, 100f, 5f, 5f)
                    2 -> floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 8f, 100f, 0f, 0f)
                    else -> floatArrayOf(9f, 0f, 0f, 0f, 0f, 0f, 0f, 100f, 0f, 0f)
                }
            }
            assertEquals(listOf(8, 6), out)
            assertEquals(listOf(
                listOf(1L, if (lang == SpeechLanguage.EN) 2L else 3L, 4L, 5L) to false,
                listOf(8L) to true, listOf(6L) to true
            ), calls)
        }
    }

    @Test fun eosOnFirstStepIsEmpty() {
        assertTrue(greedy().decode(SpeechLanguage.EN) { _, _ ->
            floatArrayOf(9f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }.isEmpty())
    }

    @Test fun exhaustedOrRepeatingDecodeIsExplicitFailure() {
        for (limit in listOf(2, 200)) {
            var steps = 0
            try {
                greedy(limit).decode(SpeechLanguage.EN) { _, _ ->
                    steps++
                    FloatArray(10).also { it[8] = 9f }
                }
                fail("unfinished decode accepted")
            } catch (_: IllegalStateException) {
                assertEquals(if (limit == 2) 2 else 12, steps)
            }
        }
    }

    @Test fun negativeInfinityCannotWinArgmaxWithoutAValidCandidate() {
        // A model that supplies only -Infinity logits has no usable token;
        // it must not silently choose token 0 / EOS as a fake success.
        try {
            greedy().decode(SpeechLanguage.EN) { _, _ ->
                FloatArray(10) { Float.NEGATIVE_INFINITY }
            }
            fail("negative-infinity-only logits accepted")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("no finite unsuppressed logit"))
        }
    }

    @Test fun invalidLogitsFailRatherThanReturnPartialText() {
        try {
            greedy().decode(SpeechLanguage.NL) { _, _ -> FloatArray(10) { Float.NaN } }
            fail("invalid logits accepted")
        } catch (_: IllegalStateException) {}
    }
}
