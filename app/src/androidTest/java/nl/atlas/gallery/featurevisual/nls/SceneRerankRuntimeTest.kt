package nl.atlas.gallery.featurevisual.nls

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import kotlin.math.sqrt
import nl.atlas.gallery.featurevisual.nls.rerank.SceneCountNegationRerank
import nl.atlas.gallery.featurevisual.search.SceneObservedCounts
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic observations exercise ranking only. Detector coverage and retrieval quality remain open in #247. */
@RunWith(AndroidJUnit4::class)
class SceneRerankRuntimeTest {
    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private val dutch = Locale.forLanguageTag("nl")
    private val encoded = mutableListOf<String>()
    private val encoder = SceneTextEncoder { text, _ ->
        encoded += text
        FloatArray(768).also { it[if (text == "mensen") 1 else 0] = 1f }
    }

    private fun row(key: String, cosine: Float, negative: Float = 0f, frame: Long? = null): VisualIndexedVector {
        val vector = FloatArray(768).also {
            it[0] = cosine
            it[1] = negative
            it[2] = sqrt(1f - cosine * cosine - negative * negative)
        }
        return VisualIndexedVector(VisualMedia(key, "r7", frame), version, vector,
            VisualVectorCursor("grant-1", version, key, frame))
    }

    private inner class Index(private val rows: List<VisualIndexedVector>) : VisualVectorSource {
        override val modelVersion = version
        var epoch = "grant-1"
        val lookups = mutableListOf<VisualMedia>()
        override fun isCurrent() = epoch == "grant-1"
        override fun page(after: VisualVectorCursor?, limit: Int) =
            rows.filter { after == null || it.media.key > after.mediaKey ||
                (it.media.key == after.mediaKey && (it.media.frameMs ?: -1L) > (after.frameMs ?: -1L)) }
                .take(limit)

        override fun lookup(media: VisualMedia): FloatArray {
            lookups += media
            return rows.single { it.media == media }.vector
        }
    }

    private fun VisualQueryEngine.plain() =
        (searchScene("church", Locale.ENGLISH, encoder) as SceneSearchResult.Ranked).hits

    private fun expected(query: String, plain: List<SceneHit>, counts: Map<VisualMedia, SceneObservedCounts>,
                         negatives: Map<VisualMedia, Float> = emptyMap()): List<SceneHit> {
        val candidates = plain.mapIndexed { i, hit ->
            val count = counts[hit.media]
            SceneCountNegationRerank.Candidate(i.toString(), hit.cosine, count?.faceCount,
                count?.personCount, negatives[hit.media])
        }
        // Compare whole original hits, including exact cosine, revision and frame.
        return SceneCountNegationRerank.rerank(SceneCountNegationRerank.parse(query), candidates)
            .map { plain[it.id.toInt()] }
    }

    @Test fun englishChurchDoorwayPromotesPairAndPreservesBothVideoMoments() {
        val rows = listOf(row("door-one", .8f), row("door-pair", .75f),
            row("video", .6f, frame = 2_000L), row("video", .3f, frame = 42_000L))
        val engine = VisualQueryEngine(Index(rows))
        val query = "a man and a woman at a church doorway"
        val plain = engine.plain()
        assertEquals(rows.map { it.media }, plain.map { it.media })
        val counts = mapOf(rows[0].media to SceneObservedCounts(faceCount = 1),
            rows[1].media to SceneObservedCounts(faceCount = 1, personCount = 2))
        val ranked = engine.searchScene(query, Locale.ENGLISH, encoder,
            observedCounts = { counts[it] ?: SceneObservedCounts() }) as SceneSearchResult.Ranked
        assertEquals(expected(query, plain, counts), ranked.hits)
        assertEquals("door-pair", ranked.hits.first().media.key)

        // Count alone cannot distinguish the roles of two people.
        val sameCount = engine.searchScene(query, Locale.ENGLISH, encoder,
            observedCounts = { SceneObservedCounts(personCount = 2) }) as SceneSearchResult.Ranked
        assertEquals(plain, sameCount.hits)
    }

    @Test fun dutchNegationContrastsMomentsAndDistinguishesUnknownFromObservedZero() {
        val rows = listOf(row("a", .70f, .5f), row("video", .69f, -.5f, 2_000L),
            row("video", .68f, -.5f, 42_000L), row("z", .3f))
        val index = Index(rows)
        val engine = VisualQueryEngine(index)
        val query = "kerk zonder mensen"
        val plain = engine.plain()
        val negatives = rows.associate { it.media to it.vector[1] }
        encoded.clear()
        val unknown = engine.searchScene(query, dutch, encoder) as SceneSearchResult.Ranked
        assertEquals(listOf(query, "mensen"), encoded)
        assertEquals(plain.map { it.media }, index.lookups)
        assertEquals(expected(query, plain, emptyMap(), negatives), unknown.hits)
        assertEquals(VisualMedia("video", "r7", 2_000L), unknown.hits.first().media)

        val zero = mapOf(rows[2].media to SceneObservedCounts(personCount = 0))
        val observed = engine.searchScene(query, dutch, encoder,
            observedCounts = { zero[it] ?: SceneObservedCounts() }) as SceneSearchResult.Ranked
        assertEquals(expected(query, plain, zero, negatives), observed.hits)
        assertEquals(VisualMedia("video", "r7", 42_000L), observed.hits.first().media)
    }

    @Test fun onlySemanticTopHundredReadEvidenceBeforeDisplayLimit() {
        // Best cosine comes last in cursor order. The fifth hit can win a single display slot.
        val rows = (0..104).map { row(it.toString().padStart(3, '0'), .2f + it * .005f) }
        val index = Index(rows)
        val head = rows.asReversed().take(100).map { it.media }
        val reads = mutableListOf<VisualMedia>()
        val ranked = VisualQueryEngine(index).searchScene("kerk zonder mensen", dutch, encoder,
            observedCounts = {
                reads += it
                if (it == head[4]) SceneObservedCounts(personCount = 0) else SceneObservedCounts()
            }, limit = 1) as SceneSearchResult.Ranked
        assertEquals(105, ranked.scanned)
        assertEquals(head, reads)
        assertEquals(head, index.lookups)
        assertEquals(head[4], ranked.hits.single().media)
    }

    @Test fun revocationOrStaleEpochDuringObservationDiscardsAllHits() {
        val index = Index(listOf(row("a", .8f), row("b", .7f)))
        var granted = true
        val engine = VisualQueryEngine(index) { granted }
        fun search(invalidate: () -> Unit) = engine.searchScene("two people", Locale.ENGLISH, encoder,
            observedCounts = {
                if (it.key == "b") invalidate()
                SceneObservedCounts(faceCount = 2)
            })
        assertEquals(SceneSearchResult.Stopped("REVOKED"), search { granted = false })
        granted = true
        assertEquals(SceneSearchResult.Stopped("STALE"), search { index.epoch = "grant-2" })
    }
}
