package nl.atlas.gallery.featurespeech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Local Whisper small merged-cache graph adapter, using the SPEECH-0 graph
 * contract. No network, Android dependencies or model installation here.
 */
internal class WhisperOrtDecoder private constructor(
    private val env: OrtEnvironment,
    private val encoder: OrtSession,
    private val decoder: OrtSession,
    private val mel: WhisperLogMel,
    private val tokenizer: WhisperByteDecoder,
    private val greedy: WhisperGreedy,
    private val pastNames: List<String>,
    private val emptyShape: LongArray
) : SpeechWindowDecoder {
    companion object {
        fun open(directory: File, threads: Int = 4): WhisperOrtDecoder {
            require(threads > 0)
            fun json(name: String) = JSONObject(File(directory, name).readText(Charsets.UTF_8))
            val tok = json("tokenizer.json")
            val vocabulary = tok.getJSONObject("model").getJSONObject("vocab")
            val ids = mutableMapOf<String, Int>()
            vocabulary.keys().forEach { key -> ids[key] = vocabulary.getInt(key) }
            val special = mutableSetOf<Int>()
            val added = tok.getJSONArray("added_tokens")
            for (i in 0 until added.length()) {
                val entry = added.getJSONObject(i)
                val id = entry.getInt("id")
                ids[entry.getString("content")] = id
                if (entry.getBoolean("special")) special += id
            }
            fun id(key: String) = requireNotNull(ids[key]) { "Missing Whisper control token: $key" }
            val generation = json("generation_config.json")
            fun suppression(key: String): Set<Int> {
                val array = generation.getJSONArray(key)
                return (0 until array.length()).map { array.getInt(it) }.toSet()
            }
            val greedy = WhisperGreedy(
                id("<|startoftranscript|>"), id("<|en|>"), id("<|nl|>"), id("<|transcribe|>"),
                id("<|notimestamps|>"), id("<|endoftext|>"),
                suppression("suppress_tokens"), suppression("begin_suppress_tokens")
            )
            val filters = json("preprocessor_config.json").getJSONArray("mel_filters")
            val mel = WhisperLogMel(Array(filters.length()) { band ->
                val row = filters.getJSONArray(band)
                FloatArray(row.length()) { row.getDouble(it).toFloat() }
            })
            val tokenizer = WhisperByteDecoder(ids.entries.associate { it.value to it.key }, special)
            val env = OrtEnvironment.getEnvironment()
            var enc: OrtSession? = null
            var dec: OrtSession? = null
            try {
                OrtSession.SessionOptions().use { options ->
                    options.setIntraOpNumThreads(threads)
                    val openedEncoder = env.createSession(
                        File(directory, "onnx/encoder_model_quantized.onnx").absolutePath, options
                    ).also { enc = it }
                    val openedDecoder = env.createSession(
                        File(directory, "onnx/decoder_model_merged_quantized.onnx").absolutePath, options
                    ).also { dec = it }
                    val names = openedDecoder.inputNames.filter { it.startsWith("past_key_values.") }
                    require(names.isNotEmpty()) { "Whisper merged decoder has no KV inputs" }
                    val first = (openedDecoder.inputInfo.getValue(names.first()).info as TensorInfo).shape
                    require(first.size == 4 && first[1] > 0 && first[3] > 0) { "Invalid Whisper KV shape" }
                    for (name in names) {
                        val shape = (openedDecoder.inputInfo.getValue(name).info as TensorInfo).shape
                        require(shape.size == 4 && shape[1] == first[1] && shape[3] == first[3]) {
                            "Incompatible Whisper KV input: $name"
                        }
                    }
                    return WhisperOrtDecoder(
                        env, openedEncoder, openedDecoder, mel, tokenizer, greedy, names,
                        longArrayOf(1, first[1], 0, first[3])
                    )
                }
            } catch (error: Throwable) {
                closeAll(error, dec, enc)
                throw error
            }
        }

        /** Attempt every close; never replace the original inference failure. */
        private fun closeAll(original: Throwable?, vararg resources: AutoCloseable?) {
            var failure = original
            for (resource in resources) {
                try {
                    resource?.close()
                } catch (error: Throwable) {
                    if (failure == null) failure = error
                    else if (failure !== error) failure.addSuppressed(error)
                }
            }
            if (original == null && failure != null) throw failure
        }
    }

    private var closed = false

    override fun decode(pcm: FloatArray, language: SpeechLanguage): String {
        check(!closed) { "Whisper decoder is closed" }
        val features = mel.compute(pcm)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(features), longArrayOf(1, 80, 3000)).use { input ->
            encoder.run(mapOf("input_features" to input)).use { encoded ->
                val hidden = encoded.get(0) as OnnxTensor
                OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(0)), emptyShape).use { empty ->
                    return decodeCached(hidden, empty, language)
                }
            }
        }
    }

    private fun decodeCached(hidden: OnnxTensor, empty: OnnxTensor, language: SpeechLanguage): String {
        // First result owns cross-attention KV for the entire window. Latest
        // result owns self-attention KV; no cache is carried across windows.
        var first: OrtSession.Result? = null
        var latest: OrtSession.Result? = null
        var failure: Throwable? = null
        try {
            val tokens = greedy.decode(language) { ids, cached ->
                val feed = mutableMapOf<String, OnnxTensor>("encoder_hidden_states" to hidden)
                for (name in pastNames) {
                    feed[name] = if (!cached) empty else {
                        val owner = if (".encoder." in name) first else latest
                        val outputName = name.replace("past_key_values.", "present.")
                        requireNotNull(owner).get(outputName).orElseThrow {
                            IllegalStateException("Missing Whisper KV output: $outputName")
                        } as OnnxTensor
                    }
                }
                OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())).use { input ->
                    OnnxTensor.createTensor(env, booleanArrayOf(cached)).use { branch ->
                        feed["input_ids"] = input
                        feed["use_cache_branch"] = branch
                        val previous = latest
                        val result = decoder.run(feed)
                        // Keep the new result owned if closing the superseded
                        // self-attention result throws. The outer finally closes it.
                        if (!cached) first = result
                        latest = result
                        if (previous != null && previous !== first) previous.close()
                        val logits = result.get("logits").orElseThrow {
                            IllegalStateException("Missing Whisper logits output")
                        } as OnnxTensor
                        val shape = (logits.info as TensorInfo).shape
                        check(shape.size == 3 && shape[0] == 1L && shape[1] == ids.size.toLong()
                            && shape[2] in 1..Int.MAX_VALUE.toLong()) { "Unexpected Whisper logits shape" }
                        val vocabSize = shape[2].toInt()
                        val buffer = logits.floatBuffer
                        check(buffer.remaining() == ids.size * vocabSize) { "Unexpected Whisper logits size" }
                        buffer.position(buffer.limit() - vocabSize)
                        FloatArray(vocabSize).also { buffer.get(it) }
                    }
                }
            }
            return tokenizer.decode(tokens)
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            closeAll(failure, latest, first.takeIf { it !== latest })
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        closeAll(null, decoder, encoder)
        // OrtEnvironment is process-global and is not owned by this decoder.
    }
}

/** Factory for callers of the unwired window contract; model is opened lazily. */
internal fun localSpeechEngine(modelDirectory: File, threads: Int = 4): SpeechWindowEngine =
    SpeechWindowEngine { WhisperOrtDecoder.open(modelDirectory, threads) }
