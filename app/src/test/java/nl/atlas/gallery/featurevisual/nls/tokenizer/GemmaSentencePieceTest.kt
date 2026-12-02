package nl.atlas.gallery.featurevisual.nls.tokenizer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URL

class GemmaSentencePieceTest {

    @Test
    fun asciiLowerMatchesTextTowerContract() {
        assertEquals("a red bicycle beside the canal", GemmaSentencePiece.asciiLower("A Red Bicycle Beside The Canal"))
        assertEquals("een kerk, ÉÉn café", GemmaSentencePiece.asciiLower("Een KERK, ÉÉN Café"))
        assertEquals("cafÉ, ijsvogel 👋", GemmaSentencePiece.asciiLower("CAFÉ, IJsvogel 👋"))
        assertEquals("ascii lower vs ÄÖÜÉÈÊËÇÑØÅŁŽ", GemmaSentencePiece.asciiLower("ASCII LOWER vs ÄÖÜÉÈÊËÇÑØÅŁŽ"))
        assertEquals("", GemmaSentencePiece.asciiLower(""))
    }

    @Test
    fun fromBytesRejectsWrongDigestAndSizeWithRawReason() {
        val bad = "not-a-tokenizer".toByteArray(Charsets.UTF_8)
        val expectedBadHash = GemmaSentencePiece.sha256Hex(bad)
        try {
            GemmaSentencePiece.fromBytes(bad)
            fail("Expected IllegalArgumentException for wrong digest/size")
        } catch (e: IllegalArgumentException) {
            val msg = e.message.orEmpty()
            assertTrue("Missing expected SHA-256 in error: $msg", msg.contains(GemmaSentencePiece.EXPECTED_SHA256))
            assertTrue("Missing actual SHA-256 in error: $msg", msg.contains(expectedBadHash))
            assertTrue("Missing actual byte size in error: $msg", msg.contains("${bad.size} bytes"))
        }
    }

    @Test
    fun fromFileRejectsMissingFileWithRawReason() {
        val missing = File(System.getProperty("java.io.tmpdir"), "nonexistent-gemma-${System.nanoTime()}.model")
        try {
            GemmaSentencePiece.fromFile(missing)
            fail("Expected IllegalArgumentException for missing file")
        } catch (e: IllegalArgumentException) {
            val msg = e.message.orEmpty()
            assertTrue("Missing path in error: $msg", msg.contains(missing.absolutePath))
        }
    }

    @Test
    fun parseModelProtoRejectsMalformedAndUnsupportedHeaders() {
        // 1. Truncated varint
        assertProtoRejected(byteArrayOf(0x80.toByte()), "Truncated protobuf varint")
        // 2. Wrong wire type on known field 1 (wire type 6 -> tag = (1 << 3) | 6 = 14)
        assertProtoRejected(byteArrayOf(14), "ModelProto.pieces expected wire type 2, got 6")
        // 2b. Invalid wire type on unknown field 15 (tag = (15 << 3) | 6 = 126)
        assertProtoRejected(byteArrayOf(126), "Unsupported protobuf wire type")
        // 3. Empty message -> missing trainer_spec
        assertProtoRejected(ByteArray(0), "missing required trainer_spec")
        // 4. TrainerSpec with model_type=1 (UNIGRAM) + empty NormalizerSpec -> rejected as unsupported model_type
        val unigramProto = concatBytes(
            lengthDelimitedField(2, varintField(3, 1)),
            lengthDelimitedField(3, ByteArray(0)),
        )
        assertProtoRejected(unigramProto, "model_type=1")
        // 5. TrainerSpec with BPE=2 but vocab_size=10 -> rejected as unexpected vocab size
        val wrongVocabProto = concatBytes(
            lengthDelimitedField(2, concatBytes(varintField(3, 2), varintField(4, 10))),
            lengthDelimitedField(3, ByteArray(0)),
        )
        assertProtoRejected(wrongVocabProto, "Unexpected vocab size")
    }

    @Test
    fun goldensJsonHasAtLeast200VerifiedCasesAndValidContract() {
        val doc = loadGoldensDocument()
        assertEquals("verified", doc.status)
        assertEquals(GemmaSentencePiece.EXPECTED_SHA256, doc.tokenizerSha256)
        assertEquals(GemmaSentencePiece.EXPECTED_BOS_ID, doc.bosId)
        assertEquals(GemmaSentencePiece.EXPECTED_EOS_ID, doc.eosId)
        assertEquals(GemmaSentencePiece.EXPECTED_PAD_ID, doc.padId)
        assertTrue(
            "Expected at least 200 golden cases, found ${doc.cases.size}",
            doc.cases.size >= 200,
        )
        val names = HashSet<String>(doc.cases.size * 2)
        for (c in doc.cases) {
            assertTrue("Duplicate golden case name: ${c.name}", names.add(c.name))
            assertEquals("${c.name}: expected 64 IDs", 64, c.tokenIds.size)
            assertEquals(
                "${c.name}: normalized_text mismatch",
                GemmaSentencePiece.asciiLower(c.text),
                c.normalizedText,
            )
        }
    }

    @Test
    fun allGoldenCasesMatchSentencePieceTokenForToken() {
        val doc = loadGoldensDocument()
        val modelFile = obtainPinnedModelOrSkip()

        val loadStartNs = System.nanoTime()
        val tokenizer = GemmaSentencePiece.fromFile(modelFile)
        val loadMs = (System.nanoTime() - loadStartNs) / 1_000_000.0

        assertEquals(GemmaSentencePiece.EXPECTED_VOCAB_SIZE, tokenizer.vocabSize)
        assertEquals(GemmaSentencePiece.EXPECTED_PAD_ID, tokenizer.padId)
        assertEquals(GemmaSentencePiece.EXPECTED_EOS_ID, tokenizer.eosId)
        assertEquals(GemmaSentencePiece.EXPECTED_BOS_ID, tokenizer.bosId)
        assertEquals(GemmaSentencePiece.EXPECTED_UNK_ID, tokenizer.unkId)

        val mismatches = mutableListOf<String>()
        for (c in doc.cases) {
            val actual = tokenizer.encodeForTextTower(c.text)
            if (!actual.contentEquals(c.tokenIds)) {
                val firstDiff = (0 until minOf(actual.size, c.tokenIds.size))
                    .firstOrNull { actual[it] != c.tokenIds[it] } ?: -1
                mismatches += buildString {
                    append("Case '${c.name}' mismatch at index $firstDiff\n")
                    append("  text: ${c.text}\n")
                    append("  expected: ${c.tokenIds.joinToString(", ", "[", "]")}\n")
                    append("  actual:   ${actual.joinToString(", ", "[", "]")}")
                }
            }
        }
        if (mismatches.isNotEmpty()) {
            fail(
                "Token-for-token parity failed on ${mismatches.size}/${doc.cases.size} cases:\n" +
                    mismatches.joinToString("\n\n")
            )
        }

        // Verify empty and truncation invariants explicitly.
        val emptyIds = tokenizer.encodeForTextTower("")
        assertEquals(GemmaSentencePiece.EXPECTED_EOS_ID, emptyIds[0])
        for (i in 1 until 64) {
            assertEquals(GemmaSentencePiece.EXPECTED_PAD_ID, emptyIds[i])
        }

        // Measure single-query 64-token encoding latency on the JVM.
        val benchQuery = doc.cases.first { it.name == "truncate_sticky_eos" }.text
        // Warmup
        repeat(200) {
            val ids = tokenizer.encodeForTextTower(benchQuery)
            assertEquals(64, ids.size)
        }
        val iterations = 1_000
        val samplesNs = LongArray(iterations)
        for (i in 0 until iterations) {
            val t0 = System.nanoTime()
            val ids = tokenizer.encodeForTextTower(benchQuery)
            val t1 = System.nanoTime()
            if (ids[63] != GemmaSentencePiece.EXPECTED_EOS_ID) {
                fail("Unexpected EOS position during benchmark")
            }
            samplesNs[i] = t1 - t0
        }
        samplesNs.sort()
        val medianUs = samplesNs[iterations / 2] / 1_000.0
        val p95Us = samplesNs[(iterations * 95) / 100] / 1_000.0
        val meanUs = samplesNs.average() / 1_000.0

        // Also verify a short realistic query (NLS-0 EN/NL).
        val shortQuery = "A woman in a red dress sitting down."
        repeat(200) { tokenizer.encodeForTextTower(shortQuery) }
        val shortSamplesNs = LongArray(iterations)
        for (i in 0 until iterations) {
            val t0 = System.nanoTime()
            val ids = tokenizer.encodeForTextTower(shortQuery)
            val t1 = System.nanoTime()
            assertArrayEquals(
                doc.cases.first { it.name == "nls0_red_dress_sitting_en" }.tokenIds,
                ids,
            )
            shortSamplesNs[i] = t1 - t0
        }
        shortSamplesNs.sort()
        val shortMedianUs = shortSamplesNs[iterations / 2] / 1_000.0

        println(
            "GemmaSentencePiece JVM parity PASSED: ${doc.cases.size}/${doc.cases.size} cases matched; " +
                "load=${"%.1f".format(loadMs)}ms; " +
                "64-token query median=${"%.1f".format(medianUs)}us p95=${"%.1f".format(p95Us)}us mean=${"%.1f".format(meanUs)}us; " +
                "short NLS-0 query median=${"%.1f".format(shortMedianUs)}us"
        )
    }

    private fun assertProtoRejected(bytes: ByteArray, expectedSubstring: String) {
        try {
            GemmaSentencePiece.parseModelProto(bytes)
            fail("Expected IllegalArgumentException containing '$expectedSubstring'")
        } catch (e: IllegalArgumentException) {
            val msg = e.message.orEmpty()
            assertTrue(
                "Expected error containing '$expectedSubstring', got: $msg",
                msg.contains(expectedSubstring),
            )
        }
    }

    private fun obtainPinnedModelOrSkip(): File {
        val repoRoot = findRepoRoot()
        val buildTmpDir = File(repoRoot, "app/build/tmp/gemma-tokenizer")
        val targetDir = if (buildTmpDir.exists() || buildTmpDir.mkdirs()) {
            buildTmpDir
        } else {
            File(System.getProperty("java.io.tmpdir"), "atlas-gemma-tokenizer").apply { mkdirs() }
        }
        val targetFile = File(targetDir, "${GemmaSentencePiece.EXPECTED_SHA256}.model")

        if (targetFile.isFile && targetFile.length() == GemmaSentencePiece.EXPECTED_BYTE_SIZE) {
            val cachedHash = GemmaSentencePiece.sha256Hex(targetFile.readBytes())
            if (cachedHash == GemmaSentencePiece.EXPECTED_SHA256) {
                return targetFile
            }
        }

        val partFile = File(targetDir, "${GemmaSentencePiece.EXPECTED_SHA256}.model.part.${System.nanoTime()}")
        try {
            val downloaded = downloadWithRedirects(GemmaSentencePiece.MODEL_URL)
            val actualHash = GemmaSentencePiece.sha256Hex(downloaded)
            if (downloaded.size.toLong() != GemmaSentencePiece.EXPECTED_BYTE_SIZE ||
                actualHash != GemmaSentencePiece.EXPECTED_SHA256
            ) {
                throw IllegalStateException(
                    "Downloaded ${GemmaSentencePiece.MODEL_URL} but digest/size did not match pin: " +
                        "expected ${GemmaSentencePiece.EXPECTED_BYTE_SIZE} bytes / ${GemmaSentencePiece.EXPECTED_SHA256}, " +
                        "got ${downloaded.size} bytes / $actualHash"
                )
            }
            partFile.writeBytes(downloaded)
            if (!partFile.renameTo(targetFile)) {
                targetFile.writeBytes(downloaded)
                partFile.delete()
            }
            return targetFile
        } catch (t: Throwable) {
            partFile.delete()
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            val reason = "SKIPPED: could not obtain pinned Gemma tokenizer from ${GemmaSentencePiece.MODEL_URL} " +
                "into ${targetFile.absolutePath}.\nRaw error:\n$sw"
            // Gradle may omit the assumption message from its skipped-test event.
            // Emit the same complete reason through the test's standard output.
            println(reason)
            Assume.assumeTrue(reason, false)
            throw AssertionError("Unreachable")
        }
    }

    private fun downloadWithRedirects(startUrl: String, maxRedirects: Int = 5): ByteArray {
        var currentUrl = startUrl
        repeat(maxRedirects + 1) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("HTTP $code redirect without Location header from $currentUrl")
                    currentUrl = URL(URL(currentUrl), location).toString()
                } else if (code == HttpURLConnection.HTTP_OK) {
                    return conn.inputStream.use { it.readBytes() }
                } else {
                    val errorBody = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                    throw IllegalStateException(
                        "HTTP $code ${conn.responseMessage} fetching $currentUrl\n$errorBody"
                    )
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects (>$maxRedirects) fetching $startUrl")
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "tools/visual_search_bench/data/nls1_tokenizer_goldens.json").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        throw IllegalStateException(
            "Could not locate tools/visual_search_bench/data/nls1_tokenizer_goldens.json " +
                "from user.dir=${System.getProperty("user.dir")}"
        )
    }

    private fun loadGoldensDocument(): GoldensDocument {
        val file = File(findRepoRoot(), "tools/visual_search_bench/data/nls1_tokenizer_goldens.json")
        val root = MiniJsonParser(file.readText(Charsets.UTF_8)).parseObject()
        val tokenizerObj = root.requireObject("tokenizer")
        val rawCases = root.requireArray("cases")
        val cases = rawCases.map { item ->
            @Suppress("UNCHECKED_CAST")
            val obj = item as Map<String, Any?>
            val ids = obj.requireArray("token_ids").map { (it as Number).toInt() }.toIntArray()
            GoldenCase(
                name = obj.requireString("name"),
                text = obj.requireString("text"),
                normalizedText = obj.requireString("normalized_text"),
                tokenIds = ids,
            )
        }
        return GoldensDocument(
            status = root.requireString("status"),
            tokenizerSha256 = tokenizerObj.requireString("sha256"),
            bosId = (tokenizerObj["bos_id"] as Number).toInt(),
            eosId = (tokenizerObj["eos_id"] as Number).toInt(),
            padId = (tokenizerObj["pad_id"] as Number).toInt(),
            cases = cases,
        )
    }

    private data class GoldenCase(
        val name: String,
        val text: String,
        val normalizedText: String,
        val tokenIds: IntArray,
    )

    private data class GoldensDocument(
        val status: String,
        val tokenizerSha256: String,
        val bosId: Int,
        val eosId: Int,
        val padId: Int,
        val cases: List<GoldenCase>,
    )

    private class MiniJsonParser(private val src: String) {
        private var pos = 0

        fun parseObject(): Map<String, Any?> {
            skipWs()
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                skipWs()
                map[key] = parseValue()
                skipWs()
                when (val c = peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at pos $pos, got '$c'")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                skipWs()
                list.add(parseValue())
                skipWs()
                when (val c = peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at pos $pos, got '$c'")
                }
            }
        }

        private fun parseValue(): Any? {
            skipWs()
            return when (val c = peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> {
                    expectLiteral("true")
                    true
                }
                'f' -> {
                    expectLiteral("false")
                    false
                }
                'n' -> {
                    expectLiteral("null")
                    null
                }
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected JSON char '$c' at pos $pos")
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape at end")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc' at pos ${pos - 1}")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun expect(ch: Char) {
            if (pos >= src.length || src[pos] != ch) {
                throw IllegalArgumentException("Expected '$ch' at pos $pos")
            }
            pos++
        }

        private fun expectLiteral(lit: String) {
            if (!src.startsWith(lit, pos)) {
                throw IllegalArgumentException("Expected '$lit' at pos $pos")
            }
            pos += lit.length
        }

        private fun peek(): Char {
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON at pos $pos")
            return src[pos]
        }

        private fun skipWs() {
            while (pos < src.length && (src[pos] == ' ' || src[pos] == '\n' || src[pos] == '\r' || src[pos] == '\t')) {
                pos++
            }
        }
    }

    private fun Map<String, Any?>.requireString(key: String): String =
        this[key] as? String ?: throw IllegalArgumentException("Missing string key '$key'")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.requireObject(key: String): Map<String, Any?> =
        this[key] as? Map<String, Any?> ?: throw IllegalArgumentException("Missing object key '$key'")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.requireArray(key: String): List<Any?> =
        this[key] as? List<Any?> ?: throw IllegalArgumentException("Missing array key '$key'")

    private fun varintField(fieldNumber: Int, value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, (fieldNumber.toLong() shl 3) or 0L)
        writeVarint(out, value)
        return out.toByteArray()
    }

    private fun lengthDelimitedField(fieldNumber: Int, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, (fieldNumber.toLong() shl 3) or 2L)
        writeVarint(out, payload.size.toLong())
        out.write(payload)
        return out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
    }

    private fun concatBytes(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (c in chunks) out.write(c)
        return out.toByteArray()
    }
}
