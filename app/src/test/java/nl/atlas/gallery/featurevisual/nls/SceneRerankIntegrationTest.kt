package nl.atlas.gallery.featurevisual.nls

import java.util.Locale
import kotlin.math.sqrt
import nl.atlas.gallery.featurevisual.nls.rerank.SceneCountNegationRerank
import nl.atlas.gallery.featurevisual.search.SceneObservedCounts
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.*
import org.junit.Test

class SceneRerankIntegrationTest {
    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private fun axis(i: Int) = FloatArray(768).also { it[i] = 1f }
    private fun row(key: String, cosine: Float, frame: Long? = null, negative: Float = 0f): VisualIndexedVector {
        val vector = FloatArray(768).also {
            it[0] = cosine
            it[1] = negative
            it[2] = sqrt(1f - cosine * cosine - negative * negative)
        }
        return VisualIndexedVector(VisualMedia(key, "revision", frame), version, vector,
            VisualVectorCursor("epoch", version, key, frame))
    }
    private class Source(override val modelVersion: String, val rows: List<VisualIndexedVector>) : VisualVectorSource {
        var current = true
        var pages = 0
        val lookups = mutableListOf<VisualMedia>()
        override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> {
            pages++
            return rows.filter { after == null || it.media.key > after.mediaKey ||
                (it.media.key == after.mediaKey && (it.media.frameMs ?: -1L) > (after.frameMs ?: -1L)) }.take(limit)
        }
        override fun isCurrent() = current
        override fun lookup(media: VisualMedia): FloatArray? {
            lookups += media
            return rows.firstOrNull { it.media == media }?.vector
        }
    }
    private val encoder = SceneTextEncoder { _, _ -> axis(0) }

    @Test fun countCruxUsesFrozenScorerAndPreservesVideoMomentAndCosine() {
        val source = Source(version, listOf(row("door-one", .8f), row("door-pair", .7f),
            row("video", .6f, 1000), row("video", .5f, 9000)))
        val engine = VisualQueryEngine(source)
        val query = "a man and a woman at a church doorway"
        val plain = engine.searchScene(query, Locale.ENGLISH, encoder) as SceneSearchResult.Ranked
        val counts = mapOf("door-one" to 1, "door-pair" to 2)
        val actual = engine.searchScene(query, Locale.ENGLISH, encoder,
            observedCounts = { media -> SceneObservedCounts(faceCount = counts[media.key]) }) as SceneSearchResult.Ranked
        val expected = SceneCountNegationRerank.rerank(SceneCountNegationRerank.parse(query),
            plain.hits.mapIndexed { i, hit -> SceneCountNegationRerank.Candidate(i.toString(), hit.cosine,
                faceCount = counts[hit.media.key]) })
        assertEquals(expected.map { plain.hits[it.id.toInt()] }, actual.hits)
        assertEquals("door-pair", actual.hits.first().media.key)
        assertEquals(plain.hits.toSet(), actual.hits.toSet())
        assertTrue(actual.hits.any { it.media == VisualMedia("video", "revision", 9000) })
        // Gender/spatial relations are not observed by a count detector.
        val sameCount = engine.searchScene(query, Locale.ENGLISH, encoder,
            observedCounts = { SceneObservedCounts(faceCount = 2) }) as SceneSearchResult.Ranked
        assertEquals(plain.hits, sameCount.hits)
    }

    @Test fun dutchNegationUsesOnlyHeadVectorsAndOptionalObservedZero() {
        val source = Source(version, listOf(row("a", .7f, negative = .6f),
            row("b", .69f, negative = -.6f), row("c", .5f, negative = .1f)))
        val seen = mutableListOf<String>()
        val encoder = SceneTextEncoder { text, _ -> seen += text; if (text == "mensen") axis(1) else axis(0) }
        val actual = VisualQueryEngine(source).searchScene("kerk zonder mensen", Locale.forLanguageTag("nl"), encoder,
            observedCounts = { if (it.key == "b") SceneObservedCounts(personCount = 0) else SceneObservedCounts() }) as SceneSearchResult.Ranked
        assertEquals(listOf("kerk zonder mensen", "mensen"), seen)
        assertEquals("b", actual.hits.first().media.key)
        assertEquals(3, source.lookups.size)
        assertEquals(1, source.pages)
        assertEquals(3, actual.scanned)
        val semantic = VisualQueryEngine(Source(version, source.rows)).searchScene("church", Locale.ENGLISH,
            this.encoder) as SceneSearchResult.Ranked
        val expected = SceneCountNegationRerank.rerank(SceneCountNegationRerank.parse("kerk zonder mensen"),
            semantic.hits.mapIndexed { i, hit -> SceneCountNegationRerank.Candidate(
                i.toString(), hit.cosine, personCount = if (hit.media.key == "b") 0 else null,
                negatedClauseCosine = source.rows.first { it.media == hit.media }.vector[1]) })
        assertEquals(expected.map { semantic.hits[it.id.toInt()] }, actual.hits)
    }

    @Test fun absentNegativeVectorsKeepCosineAndNoMoreThanHundredLookups() {
        val rows = (0..104).map { row("%03d".format(Locale.ROOT, it), .8f - it * .005f) }
        val source = object : VisualVectorSource {
            override val modelVersion = version
            val delegate = Source(version, rows)
            val reads = mutableListOf<VisualMedia>()
            override fun page(after: VisualVectorCursor?, limit: Int) = delegate.page(after, limit)
            override fun lookup(media: VisualMedia): FloatArray? {
                reads += media
                return null
            }
        }
        val engine = VisualQueryEngine(source)
        val plain = engine.searchScene("church", Locale.ENGLISH, encoder, limit = 5)
        val actual = engine.searchScene("church without people", Locale.ENGLISH, encoder, limit = 5)
        assertEquals(plain, actual)
        assertEquals(100, source.reads.size)
        assertEquals("099", source.reads.last().key)
    }

    @Test fun boundedHeadBeforeLimitAndMissingEvidenceFallback() {
        val source = Source(version, (0..104).map { row("%03d".format(Locale.ROOT, it), .8f - it * .005f) })
        val engine = VisualQueryEngine(source)
        val calls = mutableListOf<VisualMedia>()
        val plain = engine.searchScene("two people", Locale.ENGLISH, encoder, limit = 4) as SceneSearchResult.Ranked
        val actual = engine.searchScene("two people", Locale.ENGLISH, encoder,
            observedCounts = { calls += it; SceneObservedCounts() }, limit = 4) as SceneSearchResult.Ranked
        assertEquals(plain, actual)
        assertEquals(100, calls.size)
        assertEquals("099", calls.last().key)
        assertTrue(source.lookups.isEmpty())
    }

    @Test fun evidenceReadRevocationAndStaleEpochDiscardAllHits() {
        val source = Source(version, listOf(row("a", .8f), row("b", .7f)))
        var granted = true
        val engine = VisualQueryEngine(source) { granted }
        assertEquals(SceneSearchResult.Stopped("REVOKED"), engine.searchScene("two people", Locale.ENGLISH, encoder,
            observedCounts = { granted = false; SceneObservedCounts(faceCount = 2) }))
        granted = true
        assertEquals(SceneSearchResult.Stopped("STALE"), engine.searchScene("two people", Locale.ENGLISH, encoder,
            observedCounts = { source.current = false; SceneObservedCounts(faceCount = 2) }))
    }
}
