package nl.atlas.gallery.featurespeech

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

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
        return FloatArray(count).also {
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
        }
    }
    fun language(entry: JSONObject): SpeechLanguage = when (entry.getString("lang")) {
        "en" -> SpeechLanguage.EN
        "nl" -> SpeechLanguage.NL
        else -> error("Unexpected language")
    }
    val loadStart = System.nanoTime()
    WhisperOrtDecoder.open(File(args[0])).use { decoder ->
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
        println(JSONObject().put("kind", "metadata").put("model_load_s", loadSeconds)
            .put("java", System.getProperty("java.version"))
            .put("os", System.getProperty("os.name"))
            .put("arch", System.getProperty("os.arch")).toString())
    }
}
