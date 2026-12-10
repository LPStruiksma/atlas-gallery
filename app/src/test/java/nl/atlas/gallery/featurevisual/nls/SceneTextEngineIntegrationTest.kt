package nl.atlas.gallery.featurevisual.nls

import java.util.Locale
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.*
import org.junit.Test

class SceneTextEngineIntegrationTest {
    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private fun vector(axis: Int) = FloatArray(768).also { it[axis] = 1f }
    private fun row(key: String, axis: Int, frame: Long? = null, epoch: String = "e1") =
        VisualIndexedVector(VisualMedia(key, "r1", frame), version, vector(axis),
            VisualVectorCursor(epoch, version, key, frame))

    private class Source(
        override val modelVersion: String,
        val rows: List<VisualIndexedVector>
    ) : VisualVectorSource {
        var current = true
        var pages = 0
        var onPage: () -> Unit = {}
        override fun isCurrent() = current
        override fun lookup(media: VisualMedia): FloatArray? = error("No image reference lookup")
        override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> {
            pages++
            onPage()
            return rows.filter {
                after == null || it.media.key > after.mediaKey ||
                    (it.media.key == after.mediaKey && (it.media.frameMs ?: -1L) > (after.frameMs ?: -1L))
            }.take(limit)
        }
    }

    @Test fun englishAndDutchReuseIndexWithoutImageSimilaritySuppression() {
        val source = Source(version, listOf(row("photo", 1), row("video", 0, 1000), row("video", 1, 9000)))
        val seen = mutableListOf<String>()
        val encoder = SceneTextEncoder { text, _ -> seen += text; vector(0) }
        val engine = VisualQueryEngine(source)
        val en = engine.searchScene("  two people kissing beside a canal ", Locale.ENGLISH, encoder)
            as SceneSearchResult.Ranked
        val nl = engine.searchScene("twee mensen zoenen naast de gracht", Locale.forLanguageTag("nl"), encoder)
            as SceneSearchResult.Ranked
        assertEquals(listOf("two people kissing beside a canal", "twee mensen kussen naast de gracht"), seen)
        assertEquals(en, nl)
        assertEquals(3, en.scanned)
        assertEquals(VisualMedia("video", "r1", 1000), en.hits.first().media)
        assertEquals(1f, en.hits.first().cosine, 0f)
        assertEquals(3, en.hits.size) // no image floor or near-duplicate exclusion
    }

    @Test fun rejectsEmptyAndWrongModelBeforeInferenceOrPaging() {
        val source = Source(version, emptyList())
        val encoder = SceneTextEncoder { _, _ -> error("must not encode") }
        assertTrue(VisualQueryEngine(source).searchScene(" ", Locale.ENGLISH, encoder) is SceneSearchResult.Rejected)
        assertEquals(0, source.pages)
        val incompatible = Source("other", emptyList())
        assertEquals(SceneSearchResult.Stopped("MODEL_MISMATCH"),
            VisualQueryEngine(incompatible).searchScene("tree", Locale.ENGLISH, encoder))
        assertEquals(0, incompatible.pages)
    }

    @Test fun revocationDuringEncodingCannotReadIndex() {
        val source = Source(version, listOf(row("photo", 0)))
        var granted = true
        val engine = VisualQueryEngine(source) { granted }
        assertEquals(SceneSearchResult.Stopped("REVOKED"),
            engine.searchScene("tree", Locale.ENGLISH, SceneTextEncoder { _, _ -> granted = false; vector(0) }))
        assertEquals(0, source.pages)
    }

    @Test fun staleSecondPageAndCancellationDiscardPartialRanking() {
        val rows = (0..512).map { row("%04d".format(it), 0) }
        val source = Source(version, rows)
        source.onPage = { if (source.pages == 2) source.current = false }
        val encoder = SceneTextEncoder { _, _ -> vector(0) }
        assertEquals(SceneSearchResult.Stopped("STALE"),
            VisualQueryEngine(source).searchScene("tree", Locale.ENGLISH, encoder))
        val cancelled = Source(version, rows)
        assertEquals(SceneSearchResult.Stopped("CANCELLED"),
            VisualQueryEngine(cancelled).searchScene("tree", Locale.ENGLISH, encoder,
                isCancelled = { cancelled.pages == 2 }))
        assertEquals(2, cancelled.pages)
    }

    @Test fun epochMixingAndRevocationDuringScanDiscardHits() {
        val mixed = Source(version, listOf(row("a", 0), row("b", 0, epoch = "e2")))
        val encoder = SceneTextEncoder { _, _ -> vector(0) }
        assertEquals(SceneSearchResult.Stopped("STALE"),
            VisualQueryEngine(mixed).searchScene("tree", Locale.ENGLISH, encoder))
        val source = Source(version, listOf(row("a", 0)))
        assertEquals(SceneSearchResult.Stopped("REVOKED"),
            VisualQueryEngine(source) { source.pages == 0 }.searchScene("tree", Locale.ENGLISH, encoder))
    }
}
