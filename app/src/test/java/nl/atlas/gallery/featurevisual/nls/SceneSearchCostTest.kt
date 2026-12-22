package nl.atlas.gallery.featurevisual.nls

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import nl.atlas.gallery.featurevisual.onnx.SiglipModelFile
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF-SEARCH-1 (#2155): the fixed costs every scene query paid on the owner's
 * phone (0.37.10). Grant checks run per page, not per vector row; a verified
 * text model is not re-hashed per query; revocation still discards everything.
 */
class SceneSearchCostTest {
    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private fun vector(axis: Int) = FloatArray(768).also { it[axis % 768] = 1f }
    private fun row(i: Int) = "%06d".format(i).let { key ->
        VisualIndexedVector(VisualMedia(key, "r1", null), version, vector(i), VisualVectorCursor("e1", version, key, null))
    }

    private class Source(override val modelVersion: String, val rows: List<VisualIndexedVector>) : VisualVectorSource {
        var pages = 0
        override fun isCurrent() = true
        override fun lookup(media: VisualMedia): FloatArray? = rows.firstOrNull { it.media == media }?.vector
        override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> {
            pages++
            val start = if (after == null) 0 else rows.indexOfFirst { it.media.key == after.mediaKey } + 1
            return rows.subList(start, minOf(rows.size, start + limit))
        }
    }

    private val encoder = SceneTextEncoder { _, _ -> vector(3) }

    @Test fun grantIsCheckedPerPageNotPerRow() {
        val rows = (0 until 5_000).map(::row)
        val source = Source(version, rows)
        var checks = 0
        val result = VisualQueryEngine(source) { checks++; true }
            .searchScene("man standing", Locale.ENGLISH, encoder)
        result as SceneSearchResult.Ranked
        assertEquals(5_000, result.scanned)
        // Before: 2-3 checks per row (10,000+). Now: two per page plus the stage boundaries.
        assertTrue("grant checks $checks for ${source.pages} pages", checks <= 2 * source.pages + 6)
    }

    @Test fun negatedQueryStaysBoundedToo() {
        val source = Source(version, (0 until 3_000).map(::row))
        var checks = 0
        val result = VisualQueryEngine(source) { checks++; true }
            .searchScene("man standing without a hat", Locale.ENGLISH, encoder)
        assertTrue(result is SceneSearchResult.Ranked)
        // The negated clause adds a second text and a rerank of the top 100: a few
        // more stage checks, never one per hit or per index row.
        assertTrue("grant checks $checks for ${source.pages} pages", checks <= 2 * source.pages + 12)
    }

    @Test fun revocationMidScanStillPublishesNothing() {
        val rows = (0 until 2_000).map(::row)
        val source = Source(version, rows)
        val result = VisualQueryEngine(source) { source.pages < 2 }
            .searchScene("man standing", Locale.ENGLISH, encoder)
        assertEquals(SceneSearchResult.Stopped("REVOKED"), result)
    }

    @Test fun phasesAreReportedAsNumbersOnly() {
        val seen = mutableListOf<Pair<String, Double>>()
        ScenePhaseTimings.sink = { key, ms -> seen += key to ms }
        try {
            VisualQueryEngine(Source(version, (0 until 600).map(::row)))
                .searchScene("man standing", Locale.ENGLISH, encoder)
        } finally {
            ScenePhaseTimings.sink = null
        }
        assertEquals(listOf(ScenePhaseTimings.SCAN), seen.map { it.first })
        assertTrue(seen.all { it.second >= 0.0 && it.first in ScenePhaseTimings.KEYS })
    }

    @Test fun verifiedModelIsHashedOncePerProcessUntilItChanges() {
        val whole = ByteArray(200_000) { (it * 7).toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(whole).joinToString("") { "%02x".format(it) }
        val dir: File = Files.createTempDirectory("scene-model").toFile()
        fun open() = SiglipModelFile.materialize(dir, listOf({ ByteArrayInputStream(whole) }),
            sha256 = sha, sizeBytes = whole.size.toLong(), fileName = "t.onnx", reuseVerifiedInProcess = true)
        val file = open() // writes and verifies while joining
        val before = SiglipModelFile.hashesRun
        repeat(5) { open() }
        assertEquals("no re-hash for an unchanged verified file", before, SiglipModelFile.hashesRun)

        // Same size, new contents and a new modification time: verified again and replaced.
        file.writeBytes(whole.copyOf().also { it[9] = (it[9] + 1).toByte() })
        file.setLastModified(file.lastModified() + 5_000)
        val replaced = open()
        assertEquals(before + 1, SiglipModelFile.hashesRun)
        assertTrue(replaced.readBytes().contentEquals(whole))
    }

    @Test fun defaultCallersStillVerifyEveryOpen() {
        val whole = ByteArray(50_000) { (it * 3).toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(whole).joinToString("") { "%02x".format(it) }
        val dir: File = Files.createTempDirectory("image-model").toFile()
        fun open() = SiglipModelFile.materialize(dir, listOf({ ByteArrayInputStream(whole) }),
            sha256 = sha, sizeBytes = whole.size.toLong(), fileName = "i.onnx")
        open()
        val before = SiglipModelFile.hashesRun
        repeat(3) { open() }
        assertEquals(before + 3, SiglipModelFile.hashesRun)
    }
}
