package nl.atlas.gallery.featuresearch.scene

import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneSearchSessionTest {
    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION

    /** Axis 0 = "child on shoulders", axis 1 = "shoulders on child" (reversed relation). */
    private fun vector(a: Float, b: Float) = FloatArray(768).also {
        it[0] = a; it[1] = b; it[2] = sqrt(1f - a * a - b * b)
    }

    private fun row(key: String, a: Float, b: Float, frame: Long? = null) =
        VisualIndexedVector(VisualMedia(key, "r", frame), version, vector(a, b),
            VisualVectorCursor("epoch", version, key, frame))

    private class Source(override val modelVersion: String, val rows: List<VisualIndexedVector>) : VisualVectorSource {
        var current = true
        override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> =
            rows.sortedWith(compareBy({ it.media.key }, { it.media.frameMs ?: -1L }))
                .filter { after == null || it.media.key > after.mediaKey ||
                    (it.media.key == after.mediaKey && (it.media.frameMs ?: -1L) > (after.frameMs ?: -1L)) }
                .take(limit)
        override fun isCurrent() = current
        override fun lookup(media: VisualMedia) = rows.firstOrNull { it.media == media }?.vector
    }

    private fun record(key: String, video: Boolean = false) = MediaRecord(key.hashCode().toLong() and 0xffff,
        "content://m/$key", "$key.jpg", "DCIM/", 1L, 1L, isVideo = video)

    private class Port(val src: Source?, var encoderAxis: Int = 0) : SceneSearchPort {
        var scope: String? = "s1"
        var tokenizer = true
        var revokeDuringEncode = false
        override fun liveScope() = scope
        override fun scopeCurrent(scope: String) = scope == this.scope
        override fun source(scope: String) = if (scopeCurrent(scope)) src else null
        override fun mediaKey(record: MediaRecord) = record.name.removeSuffix(".jpg")
        override fun authorizedUri(scope: String, media: VisualMedia) =
            if (scopeCurrent(scope)) "content://m/${media.key}" else null
        override fun tokenizerReady() = tokenizer
        override val encoder = SceneTextEncoder { _, _ ->
            if (revokeDuringEncode) scope = null
            FloatArray(768).also { it[encoderAxis] = 1f }
        }
    }

    private val rows = listOf(row("shoulders", .9f, .1f), row("reversed", .1f, .9f),
        row("beach", .5f, .2f), row("clip", .3f, .1f, 2_000), row("clip", .8f, .1f, 42_000))
    private val library = listOf(record("shoulders"), record("reversed"), record("beach"), record("clip", video = true))

    private fun run(port: Port, query: String = "child on shoulders", allowed: List<MediaRecord> = library): SceneSearchState =
        runBlocking {
            val session = SceneSearchSession(port, Dispatchers.Unconfined)
            session.search(query, Locale.ENGLISH, allowed)
            session.state.value
        }

    @Test fun ranksScenesBestFirstAndOpensVideoAtItsBestMoment() {
        val state = run(Port(Source(version, rows))) as SceneSearchState.Results
        assertEquals(listOf("shoulders", "clip", "beach", "reversed"), state.tiles.map { it.record.name.removeSuffix(".jpg") })
        assertEquals(mapOf("content://m/clip" to 42_000L), state.startPositions)
    }

    @Test fun reversedRelationChangesTheAnswer() {
        val state = run(Port(Source(version, rows), encoderAxis = 1)) as SceneSearchState.Results
        assertEquals("reversed", state.tiles.first().record.name.removeSuffix(".jpg"))
    }

    @Test fun ranksOnlyInsideTheChipFilteredSet() {
        val state = run(Port(Source(version, rows)), allowed = listOf(record("beach"), record("reversed")))
            as SceneSearchState.Results
        assertEquals(listOf("beach", "reversed"), state.tiles.map { it.record.name.removeSuffix(".jpg") })
        assertEquals(2, state.scanned)
    }

    @Test fun missingLanguageFileAsksForSetupAndNeverEncodes() {
        val port = Port(Source(version, rows)).apply { tokenizer = false }
        assertEquals(SceneSearchState.Unavailable("child on shoulders", SceneSearchProblem.NEEDS_LANGUAGE_FILE), run(port))
    }

    @Test fun indexOffAndEmptyIndexAreTypedProblems() {
        assertEquals(SceneSearchProblem.INDEX_OFF,
            (run(Port(Source(version, rows)).apply { scope = null }) as SceneSearchState.Unavailable).problem)
        assertEquals(SceneSearchProblem.INDEX_OFF, (run(Port(null)) as SceneSearchState.Unavailable).problem)
        assertEquals(SceneSearchProblem.INDEX_NOT_READY,
            (run(Port(Source(version, emptyList()))) as SceneSearchState.Unavailable).problem)
    }

    @Test fun modelMismatchIsTyped() {
        assertEquals(SceneSearchProblem.MODEL_MISMATCH,
            (run(Port(Source("other-model", rows))) as SceneSearchState.Unavailable).problem)
    }

    @Test fun permissionRevokedMidQueryPublishesNothing() {
        val state = run(Port(Source(version, rows)).apply { revokeDuringEncode = true })
        assertTrue(state.toString(), state is SceneSearchState.Stopped && state.reason == "REVOKED")
    }

    @Test fun blankAndOverlongQueriesAreRejectedWithTheirReason() {
        assertTrue(run(Port(Source(version, rows)), query = "   ") is SceneSearchState.Rejected)
        assertTrue(run(Port(Source(version, rows)), query = "x".repeat(5000)) is SceneSearchState.Rejected)
    }

    @Test fun encoderFailureKeepsTheOriginalThrowable() {
        val boom = IllegalStateException("Text embedding missing")
        val port = object : SceneSearchPort by Port(Source(version, rows)) {
            override val encoder = SceneTextEncoder { _, _ -> throw boom }
        }
        val state = runBlocking {
            SceneSearchSession(port, Dispatchers.Unconfined).also {
                it.search("child on shoulders", Locale.ENGLISH, library)
            }.state.value
        }
        assertTrue(state is SceneSearchState.Failed && state.cause === boom)
    }

    @Test fun initializerErrorShowsAsFailureNotEndlessSearching() {
        // On Android a bad regex in a static initializer surfaced as
        // ExceptionInInitializerError and left "Looking for…" on screen (#2083).
        val broken = ExceptionInInitializerError(IllegalArgumentException("synthetic bad pattern"))
        val port = object : SceneSearchPort by Port(Source(version, rows)) {
            override val encoder = SceneTextEncoder { _, _ -> throw broken }
        }
        val state = runBlocking {
            SceneSearchSession(port, Dispatchers.Unconfined).also {
                it.search("child on shoulders", Locale.ENGLISH, library)
            }.state.value
        }
        assertTrue(state is SceneSearchState.Failed && state.cause === broken)
    }

    /** #2266: "Looking for" came and went above the photos at each change of the library, and moved them. */
    @Test fun theSameQuestionToANewerLibraryKeepsTheAnswerOnScreenUntilTheNextOne() = runBlocking {
        val port = Port(Source(version, rows)).apply { tokenizer = false }
        val onScreen = mutableListOf<SceneSearchState>()
        lateinit var session: SceneSearchSession
        session = SceneSearchSession(object : SceneSearchPort by port {
            override fun tokenizerReady() = port.tokenizerReady().also { onScreen += session.state.value }
        }, Dispatchers.Unconfined)
        val words = "child on shoulders"
        val noFile = SceneSearchState.Unavailable(words, SceneSearchProblem.NEEDS_LANGUAGE_FILE)
        session.search(words, Locale.ENGLISH, library)
        session.search(words, Locale.ENGLISH, library, keepShown = true)
        assertEquals("looked for once, then asked quietly", listOf(SceneSearchState.Searching(words), noFile), onScreen)
        port.tokenizer = true
        session.search(words, Locale.ENGLISH, library, keepShown = true)
        assertTrue("a new answer replaces it", session.state.value is SceneSearchState.Results)
        onScreen.clear()
        session.search("dog on the beach", Locale.ENGLISH, library, keepShown = true)
        assertEquals("other words", listOf<SceneSearchState>(SceneSearchState.Searching("dog on the beach")), onScreen)
    }

    @Test fun revalidateDropsResultsWhenTheScopeGoes() = runBlocking {
        val port = Port(Source(version, rows))
        val session = SceneSearchSession(port, Dispatchers.Unconfined)
        session.search("child on shoulders", Locale.ENGLISH, library)
        assertTrue(session.revalidate())
        port.scope = "s2"
        assertTrue(!session.revalidate())
        assertTrue(session.state.value is SceneSearchState.Stopped)
    }

    @Test fun lexicalComesFirstAndSceneAddsOnlyNewItems() {
        val a = record("a"); val b = record("b"); val c = record("c")
        assertEquals(listOf(a, b, c), mergeSceneResults(listOf(a, b),
            listOf(SceneTile(b, null, .5f), SceneTile(c, null, .4f))))
        assertEquals(listOf(a), mergeSceneResults(listOf(a), emptyList()))
    }

    /** #2322: loading the text model ahead, only where the search that may follow would use it. */
    @Test fun theModelIsLoadedAheadOnlyWhereASearchCouldUseIt() {
        fun loads(src: Source? = Source(version, rows), change: Port.() -> Unit = {}): Int {
            var loads = 0
            val port = object : SceneSearchPort by Port(src).apply(change) {
                override val encoder = object : SceneTextEncoder {
                    override fun encode(normalized: String, isCancelled: () -> Boolean) = error("nobody searched")
                    override fun prepare(isCancelled: () -> Boolean) { loads++ }
                }
            }
            val session = SceneSearchSession(port, Dispatchers.Unconfined)
            runBlocking { session.prepare() }
            assertEquals(SceneSearchState.Idle, session.state.value)
            return loads
        }
        assertEquals(1, loads())
        assertEquals("no photo access, or People is off", 0, loads { scope = null })
        assertEquals("the index is off", 0, loads(src = null))
        assertEquals("no language file", 0, loads { tokenizer = false })
    }

    @Test fun aModelThatDoesNotLoadIsTheSearchsToTell() {
        val port = object : SceneSearchPort by Port(Source(version, rows)) {
            override val encoder = object : SceneTextEncoder {
                override fun encode(normalized: String, isCancelled: () -> Boolean) = throw java.io.IOException("No space left")
                override fun prepare(isCancelled: () -> Boolean) = throw java.io.IOException("No space left")
            }
        }
        val session = SceneSearchSession(port, Dispatchers.Unconfined)
        runBlocking { session.prepare() }
        assertEquals(SceneSearchState.Idle, session.state.value)
        runBlocking { session.search("child on shoulders", Locale.ENGLISH, library) }
        assertEquals("No space left", (session.state.value as SceneSearchState.Failed).cause.message)
    }
}
