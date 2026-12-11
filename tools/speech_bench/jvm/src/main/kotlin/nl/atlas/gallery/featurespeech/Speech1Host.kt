package nl.atlas.gallery.featurespeech

import ai.onnxruntime.OrtException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.Path

// Exercise the real session-open failure paths on a temporary directory, using
// the same checked model JSON and encoder as the benchmark. No model copies.
private fun verifyModelFailures(model: File) {
    val temp = Files.createTempDirectory("speech1-invalid-model-").toFile()
    try {
        for (name in listOf("tokenizer.json", "generation_config.json", "preprocessor_config.json")) {
            Files.createSymbolicLink(temp.toPath().resolve(name), model.toPath().resolve(name).toAbsolutePath())
        }
        val onnx = File(temp, "onnx")
        check(onnx.mkdir())
        fun expectOrtFailure(label: String) {
            try {
                WhisperOrtDecoder.open(temp).use { error("Unexpected successful model open: $label") }
            } catch (expected: OrtException) {
                // Both failures must reach the native adapter. A missing JSON,
                // wrong path or other exception is not the expected test case.
                System.err.println("Expected model rejection ($label):")
                expected.printStackTrace(System.err)
            }
        }
        expectOrtFailure("missing encoder")
        Files.createSymbolicLink(
            onnx.toPath().resolve("encoder_model_quantized.onnx"),
            model.toPath().resolve("onnx/encoder_model_quantized.onnx").toAbsolutePath()
        )
        File(onnx, "decoder_model_merged_quantized.onnx").writeText("not an ONNX graph")
        // The valid encoder is already open when the corrupt decoder fails.
        expectOrtFailure("corrupt decoder after encoder open")
    } finally {
        // Do not traverse or delete any linked source artifact.
        Files.walk(temp.toPath()).use { paths ->
            paths.sorted(Comparator.reverseOrder<Path>()).forEach { Files.delete(it) }
        }
    }
}

// Invoke only through a scorer that captures stdout: these transient
// hypotheses are not a report and must not be printed into CI logs.
fun main(args: Array<String>) {
    require(args.size == 2) { "Usage: speech1-host MODEL_DIR FIXTURE_DIR" }
    val fixtures = File(args[1])
    val entries = JSONArray(File(fixtures, "fixtures.json").readText())
    require(entries.length() == 60) { "Expected 60 fixture entries" }
    fun pcm(entry: JSONObject): FloatArray {
        val name = entry.getString("pcm")
        require(Regex("(en|nl)-[0-9]{2}\\.f32le").matches(name)) { "Invalid fixture filename" }
        val bytes = File(fixtures, name).readBytes()
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            "%02x".format(it.toInt() and 255)
        }
        require(actual == entry.getString("pcm_sha256")) { "PCM hash mismatch: $name" }
        val count = entry.getInt("samples")
        require(count in 1..480000 && bytes.size == count * 4) { "Invalid PCM length: $name" }
        return FloatArray(count).also { audio ->
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(audio)
            // Enforce the production finite-PCM contract independently in the
            // host, even if a fixture digest matches a malformed local file.
            for ((index, sample) in audio.withIndex()) {
                require(sample.isFinite()) { "Non-finite PCM in $name at sample $index" }
            }
        }
    }
    fun language(entry: JSONObject): SpeechLanguage = when (entry.getString("lang")) {
        "en" -> SpeechLanguage.EN
        "nl" -> SpeechLanguage.NL
        else -> error("Unexpected language")
    }
    val model = File(args[0]).absoluteFile
    verifyModelFailures(model)
    // These use the actual factory; digital silence and empty input must not
    // require a model. Nonzero/noisy no-speech is not covered by this check.
    val local = localSpeechEngine(model)
    for (lang in SpeechLanguage.entries) {
        check(local.transcribe(emptySequence(), lang).isEmpty())
        check(local.transcribe(sequenceOf(FloatArray(480001)), lang).isEmpty())
    }
    val loadStart = System.nanoTime()
    val opened = WhisperOrtDecoder.open(model)
    opened.use { decoder ->
        val loadSeconds = (System.nanoTime() - loadStart) / 1e9
        // Warm both languages, then reuse the model for measured inference.
        // Borrowing is host-only: outer use owns actual native session closure.
        val engine = SpeechWindowEngine {
            object : SpeechWindowDecoder {
                override fun decode(pcm: FloatArray, language: SpeechLanguage) =
                    decoder.decode(pcm, language)
                override fun close() = Unit
            }
        }
        fun infer(entry: JSONObject, audio: FloatArray): String =
            engine.transcribe(sequenceOf(audio), language(entry)).joinToString(" ") { it.text }
        for (lang in SpeechLanguage.entries) {
            val first = (0 until entries.length()).map(entries::getJSONObject).first { language(it) == lang }
            val audio = pcm(first)
            val one = infer(first, audio)
            check(one == infer(first, audio)) { "Repeated decode differs for ${first.getString("id")}" }
        }
        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val audio = pcm(entry)
            val start = System.nanoTime()
            val hypothesis = infer(entry, audio)
            val elapsed = (System.nanoTime() - start) / 1e9
            println(JSONObject().put("kind", "clip").put("id", entry.getString("id"))
                .put("lang", entry.getString("lang")).put("samples", audio.size)
                .put("wall_s", elapsed).put("hypothesis", hypothesis).toString())
        }
        decoder.close()
        decoder.close() // idempotent native-session close contract
        val afterClose = runCatching { decoder.decode(FloatArray(1), SpeechLanguage.EN) }.exceptionOrNull()
        check(afterClose is IllegalStateException && afterClose.message == "Whisper decoder is closed") {
            "Closed decoder did not reject inference"
        }
        println(JSONObject().put("kind", "metadata").put("model_failure_smoke", "passed")
            .put("digital_silence_smoke", "passed").put("close_contract_smoke", "passed").put("model_load_s", loadSeconds)
            .put("java", System.getProperty("java.version"))
            .put("os", System.getProperty("os.name"))
            .put("arch", System.getProperty("os.arch")).toString())
    }
}
