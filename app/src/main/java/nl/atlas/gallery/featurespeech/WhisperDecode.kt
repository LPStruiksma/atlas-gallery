package nl.atlas.gallery.featurespeech

import java.io.ByteArrayOutputStream

/** Decode only; Whisper generates token IDs and never needs BPE encoding. */
internal class WhisperByteDecoder(vocab: Map<Int, String>, specialIds: Set<Int>) {
    private val tokens = vocab.toMap()
    private val special = specialIds.toSet()
    private val inverse = buildMap<Char, Int> {
        // GPT-2 byte-to-Unicode mapping: printable Latin bytes map to themselves;
        // every remaining byte maps to successive characters starting at 256.
        var extra = 256
        for (byte in 0..255) {
            val code = if (byte in 33..126 || byte in 161..172 || byte in 174..255) byte else extra++
            put(code.toChar(), byte)
        }
    }

    fun decode(ids: List<Int>): String {
        val bytes = ByteArrayOutputStream()
        for (id in ids) {
            if (id in special) continue
            val token = requireNotNull(tokens[id]) { "Unknown Whisper token ID: $id" }
            for (char in token) {
                val byte = requireNotNull(inverse[char]) { "Invalid byte alphabet for token ID: $id" }
                bytes.write(byte)
            }
        }
        // Decode the entire stream at once: one UTF-8 character may span tokens.
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }
}

/** Stateless greedy controller. The adapter owns encoder/decoder tensors and KV cache. */
internal class WhisperGreedy(
    private val start: Int,
    private val english: Int,
    private val dutch: Int,
    private val transcribe: Int,
    private val noTimestamps: Int,
    private val end: Int,
    suppressed: Set<Int>,
    beginSuppressed: Set<Int>,
    private val maxSteps: Int = 200
) {
    private val suppress = suppressed.toSet()
    private val beginSuppress = beginSuppressed.toSet()

    init {
        require(maxSteps in 1..200)
        require(listOf(start, english, dutch, transcribe, noTimestamps, end).all { it >= 0 })
        require(suppress.all { it >= 0 } && beginSuppress.all { it >= 0 })
    }

    /**
     * First step receives full prompt and false; subsequent steps receive only
     * the previous token and true. Each call returns last-position logits.
     * Failure to reach EOS is explicit, never a successful partial window.
     */
    fun decode(language: SpeechLanguage, step: (LongArray, Boolean) -> FloatArray): List<Int> {
        var ids = longArrayOf(
            start.toLong(), (if (language == SpeechLanguage.EN) english else dutch).toLong(),
            transcribe.toLong(), noTimestamps.toLong()
        )
        val output = mutableListOf<Int>()
        repeat(maxSteps) { index ->
            val logits = step(ids, index != 0)
            check(end in logits.indices && ids.all { it >= 0 && it < logits.size.toLong() }) {
                "Whisper prompt or EOS outside model vocabulary"
            }
            check(suppress.all { it in logits.indices } && beginSuppress.all { it in logits.indices }) {
                "Whisper suppression ID outside model vocabulary"
            }
            var best = -1
            var score = Float.NEGATIVE_INFINITY
            for (id in logits.indices) {
                if (id in suppress || (index == 0 && id in beginSuppress)) continue
                val value = logits[id]
                check(!value.isNaN() && value != Float.POSITIVE_INFINITY) { "Invalid Whisper logit at token ID $id" }
                // -Infinity marks an impossible token, not a valid argmax candidate.
                // If every unsuppressed logit is impossible, fail rather than emit EOS.
                if (value == Float.NEGATIVE_INFINITY) continue
                if (value > score) {
                    score = value
                    best = id
                }
            }
            check(best >= 0) { "Whisper has no finite unsuppressed logit" }
            if (best == end) return output.toList()
            output += best
            // Same repeat signature as SPEECH-0; unlike that screening tool,
            // treat a runaway loop as an error instead of returning a clipped tail.
            if (output.size >= 12) {
                val offset = output.size - 12
                check((4 until 12).any { output[offset + it] != output[offset + it % 4] }) {
                    "Whisper greedy decoding repeated four tokens three times"
                }
            }
            ids = longArrayOf(best.toLong())
        }
        error("Whisper greedy decoding did not reach EOS in $maxSteps steps")
    }
}
