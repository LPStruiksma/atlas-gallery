package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.SortScreensRule.Companion.photo
import nl.atlas.gallery.SortScreensRule.Companion.ranked
import nl.atlas.gallery.SortScreensRule.Companion.uri
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featuresearch.face.FaceSearchHit
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.FaceSearchResultsScreen
import nl.atlas.gallery.featuresearch.face.FaceSearchRoute
import nl.atlas.gallery.featuresearch.face.FaceSearchSession
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.face.FaceSearchStep
import nl.atlas.gallery.featuresearch.face.QueryFace
import nl.atlas.gallery.featuresearch.face.QueryFaceCapture
import nl.atlas.gallery.featuresearch.face.QueryFaceSource
import nl.atlas.gallery.featuresearch.visual.FindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarRoute
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featuresearch.visual.FindSimilarStep
import nl.atlas.gallery.featurevisual.pose.PoseDescriptor
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SORT-1R (#177): the two results screens on their production routes and sessions, with
 * synthetic vectors. Relevance is the default, a chosen order drives the grid and the viewer's
 * list alike, it outlives the viewer, and the next search opens on Relevance again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ResultsSortJvmTest {
    private val compose = createComposeRule()
    private val screen = SortScreensRule(compose)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(screen).around(compose)

    private val opened = ArrayList<Pair<List<MediaRecord>, MediaRecord>>()
    private var viewer by mutableStateOf(false)

    private fun openedIds() = opened.last().first.map { it.id.toInt() }

    // ---------------------------------------------------------------- face search

    /** Photos 1 to 9 are the same person, 10 to 12 possible matches; within each, best first. */
    private val sure = ranked(1..9)
    private val possible = ranked(10..12)

    private fun faces(sure: List<Int> = this.sure, possible: List<Int> = this.possible) =
        FaceSearchState.Results("epoch-1", (sure.map { it to FaceMatchTier.SAME_PERSON } +
            possible.map { it to FaceMatchTier.PROBABLE }).mapIndexed { rank, (id, tier) ->
            FaceSearchHit(photo(id), tier, 0.9f - rank * 0.01f, listOf(IndexedFaceBox(0.1f, 0.1f, 0.3f, 0.4f)))
        }, person = null, personName = null, truncated = false)

    /** The photo numbers on screen, read from what TalkBack hears: "Same person: IMG_03.jpg". */
    private fun faceTiles() = screen.tiles("a face result") { config ->
        config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.firstOrNull()
            ?.let { Regex("(?:Same person|Possible match): IMG_(\\d+)\\.jpg").matchEntire(it) }
            ?.groupValues?.get(1)?.toInt()
    }

    /** [expected] from the top of the page to its end; more than fits on one screen. */
    private fun awaitFaces(expected: List<Int>) {
        fun part(want: (Int) -> List<Int>) =
            screen.await(expected) { faceTiles().let { seen -> if (seen.size > 2 && seen == want(seen.size)) expected else seen } }
        part(expected::take)
        toRow("atlas-face-results-grid", expected.size)
        part(expected::takeLast)
        toRow("atlas-face-results-grid", 0)
        part(expected::take)
    }

    /** A tile that is wholly on screen: the first rows can lie under the headline, the last one can be cut off. */
    private fun List<Int>.inTheMiddle() = this[size / 2]

    /** Puts the line [index] of a grid of results at the top; 0 also brings the headline and the order line back. */
    private fun toRow(grid: String, index: Int) {
        compose.waitUntil(10_000L) { screen.has(grid) } // silent while an order is worked out
        compose.onNodeWithTag(grid).performScrollToIndex(index)
        compose.waitForIdle()
    }

    private fun showFaces(state: FaceSearchState.Results) = screen.show {
        FaceSearchResultsScreen(state, onOpen = { items, record -> opened += items to record },
            onOpenAlbum = { _, _ -> }, onOpenPeople = {}, onBack = {})
    }

    @Test fun faceResultsOpenOnRelevanceWithTheRankedListItself() {
        val state = faces()
        showFaces(state)
        awaitFaces(sure + possible)
        screen.assertLine("Relevance")
        assertTrue("Relevance has no direction to tap", !screen.has("atlas-photos-sort-direction"))
        compose.onNodeWithText("12 photos").assertIsDisplayed()
        compose.onNodeWithContentDescription("Same person, 9 results").assertIsDisplayed()
        compose.onNodeWithTag("atlas-face-result-2").performClick()
        assertSame("the viewer gets the session's own list, as before", state.records, opened.single().first)
        assertEquals(sure[2].toLong(), opened.single().second.id)

        compose.onNodeWithTag("atlas-photos-sort").performClick()
        compose.onNodeWithTag("atlas-media-sort-relevance").assertIsSelected()
    }

    @Test fun faceResultsSortWithinEachGroupAndTheViewerFollows() {
        showFaces(faces())
        awaitFaces(sure + possible)
        screen.pick("date_created")
        val newest = (1..12).toList()
        awaitFaces(newest)
        screen.assertLine("Date taken, newest first")
        compose.onNodeWithText("12 photos").assertIsDisplayed()
        compose.onNodeWithTag("atlas-face-results-sure-header").assertContentDescriptionEquals("Same person, 9 results")
        val eleven = hasContentDescription("Possible match: IMG_11.jpg")
        compose.onNodeWithTag("atlas-face-results-grid").performScrollToNode(eleven)
        compose.onNodeWithTag("atlas-face-results-possible-header").assertContentDescriptionEquals("Possible matches, 3 results")
        compose.onNode(eleven).performClick()
        assertEquals(newest, openedIds())
        assertEquals(11L, opened.last().second.id)

        toRow("atlas-face-results-grid", 0)
        screen.flip()
        val oldest = (9 downTo 1) + (12 downTo 10)
        awaitFaces(oldest)
        compose.onNodeWithTag("atlas-face-result-0").performClick()
        assertEquals(oldest, openedIds())
        assertEquals(9L, opened.last().second.id)

        screen.pick("relevance")
        awaitFaces(sure + possible)
    }

    private val query = FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f }

    /** [count] indexed photos of one person. */
    private fun faceSession(count: Int = 8): FaceSearchSession {
        val corpus = FaceSearchCorpus.Builder(SFaceModel.EMBEDDER_VERSION).apply {
            for (n in 1..count) add(NativeFaceObservationId("%032x".format(n)),
                IndexedMedia("atlas-face-media-v1:%064x".format(n), "rev$n"), IndexedFaceBox(0.1f, 0.1f, 0.3f, 0.4f),
                null, FloatArray(SFaceModel.DIMENSION).also {
                    val c = 0.95f - ranked(1..count).indexOf(n) * (0.3f / count)
                    it[0] = c
                    it[n] = sqrt(1f - c * c)
                })
        }.build(ClusterReviewFacts.NONE, clustersPublished = true)
        val port = object : FaceSearchPort {
            override fun liveEpoch() = "epoch-1"
            override fun scopeCurrent(epoch: String) = epoch == "epoch-1"
            override fun corpus(epoch: String) = corpus
            override fun authorizedUri(epoch: String, media: IndexedMedia) =
                uri(media.revision.removePrefix("rev").toInt())
            override fun personName(epoch: String, person: PersonKey): String? = null
            override fun queryCapture(epoch: String): QueryFaceCapture? = null
            override fun querySource(epoch: String, photo: MediaRecord): QueryFaceSource? = null
            override fun indexedFaceCount(epoch: String, photo: MediaRecord) = 1
        }
        val library = (1..count).associate { uri(it) to photo(it) }
        return FaceSearchSession(port, records = { uris -> library.filterKeys { it in uris } })
    }

    private fun FaceSearchSession.find() = runBlocking {
        search(QueryFace(query, SFaceModel.EMBEDDER_VERSION, UnknownFaceBox(0.2f, 0.2f, 0.4f, 0.5f)))
    }

    private fun showFaceRoute(session: FaceSearchSession) = screen.show {
        if (!viewer) FaceSearchRoute(session.port(), 0L, session, FaceSearchStep.Results, emptyList(),
            onStep = {}, onOpen = { items, record -> opened += items to record; viewer = true },
            onOpenAlbum = { _, _ -> }, onOpenPeople = {}, onClose = {})
    }

    @Test fun faceResultsFilteredAndSortedOpenInThatOrder() {
        val session = faceSession(count = 14)
        session.find()
        showFaceRoute(session)
        screen.await(ranked(1..14), ::faceTiles)
        screen.filter("IMG_1")
        screen.await(ranked(10..14), ::faceTiles)
        screen.pick("size")
        val largest = (10..14).sortedByDescending { photo(it).sizeBytes }
        assertNotEquals("the sizes run in an order of their own", ranked(10..14), largest)
        screen.await(largest, ::faceTiles)
        compose.onNodeWithTag("atlas-face-result-1").performClick()
        compose.waitUntil(10_000L) { viewer }
        assertEquals("the viewer pages through the narrowed list in its order", largest, openedIds())
        assertEquals(largest[1].toLong(), opened.single().second.id)
    }

    @Test fun aFilterOnFaceResultsShowsItsListFromTheTop() {
        val session = faceSession(count = 120)
        session.find()
        showFaceRoute(session)
        fun onScreen() = screen.tagged("atlas-face-result-")
        compose.waitUntil(10_000L) { onScreen().firstOrNull() == 0 }
        val rows = ranked(1..120).filter { "$it".startsWith("1") && it >= 10 } // 31 of them: more than a screen
        compose.onNodeWithTag("atlas-face-results-grid").performScrollToIndex(100)
        compose.waitUntil(10_000L) { 0 !in onScreen() }
        screen.filter("IMG_1")
        compose.waitUntil(10_000L) { faceTiles().isNotEmpty() && faceTiles().all { it in rows } }
        assertEquals("the best match of the narrowed list comes first", rows.first(), faceTiles().first())
    }

    /** The narrowed list and the place in it belong together: one without the other is another photo. */
    @Test fun faceResultsKeepTheirFilterBehindTheViewerAndOnRotation() {
        val session = faceSession(count = 120)
        session.find()
        showFaceRoute(session)
        compose.waitUntil(10_000L) { faceTiles().isNotEmpty() }
        screen.filter("IMG_1")
        val rows = ranked(1..120).filter { "$it".startsWith("1") && it >= 10 }
        compose.waitUntil(10_000L) { faceTiles().firstOrNull() == rows.first() }
        compose.onNodeWithTag("atlas-face-results-grid").performScrollToIndex(28)
        compose.waitUntil(10_000L) { rows.first() !in faceTiles() }
        val place = faceTiles()

        compose.onNodeWithTag("atlas-face-result-${rows.indexOf(place.inTheMiddle())}").performClick()
        compose.waitUntil(10_000L) { viewer }
        assertEquals(rows, openedIds())
        compose.runOnIdle { viewer = false }
        screen.await(place, ::faceTiles)
        screen.rotate()
        screen.await(place, ::faceTiles)

        compose.runOnIdle { viewer = true }
        session.find()
        compose.runOnIdle { viewer = false }
        compose.waitUntil(10_000L) { faceTiles().take(9) == ranked(1..120).take(9) }
    }

    /** A word without matches must not make the open search jump. */
    @Test fun theSearchOnFaceResultsStaysWhereItIsWhileTyping() {
        showFaces(faces())
        compose.waitUntil(10_000L) { faceTiles().isNotEmpty() }
        fun field() = compose.onNodeWithTag("atlas-scoped-search-field").fetchSemanticsNode().positionInRoot
        screen.filter("IMG")
        val place = field()
        screen.filter("xyz")
        compose.waitUntil(10_000L) { faceTiles().isEmpty() }
        assertEquals("while it looks", place, field())
        // Looking is work on another thread: until it is done the page says that it searches.
        compose.waitUntil(10_000L) { screen.has("atlas-face-results-none") }
        compose.onNodeWithText("No results in this search").assertExists()
        assertEquals(place, field())
        assertTrue("the order line stays too", screen.has("atlas-photos-sort"))
    }

    @Test fun faceResultsWaitForTheirKeptOrder() {
        screen.prefs.edit().putString("face_results.search", "one search").putString("face_results.key", "SIZE").commit()
        val state = faces()
        screen.assertLoadsQuietlyUntilSorted("atlas-face-results-grid") {
            FaceSearchResultsScreen(state, onOpen = { _, _ -> }, onOpenAlbum = { _, _ -> }, onOpenPeople = {},
                onBack = {}, searchId = "one search")
        }
        screen.assertLine("Size, largest first")
    }

    @Test fun theFaceOrderOutlivesTheViewerAndEndsWithItsSearch() {
        val session = faceSession()
        session.find()
        showFaceRoute(session)
        screen.await(ranked(1..8), ::faceTiles)
        screen.pick("date_created")
        screen.await((1..8).toList(), ::faceTiles)
        compose.onNodeWithTag("atlas-face-result-3").performClick()
        compose.waitUntil(10_000L) { viewer }
        assertEquals((1..8).toList(), openedIds())

        compose.runOnIdle { viewer = false }
        screen.await((1..8).toList(), ::faceTiles)
        screen.assertLine("Date taken, newest first")

        compose.runOnIdle { viewer = true }
        session.find()
        compose.runOnIdle { viewer = false }
        screen.await(ranked(1..8), ::faceTiles)
        screen.assertLine("Relevance")
    }

    @Test fun faceResultsKeepTheirPlaceBehindTheViewerAndOnRotation() {
        val session = faceSession(count = 40)
        session.find()
        showFaceRoute(session)
        compose.waitUntil(10_000L) { faceTiles().isNotEmpty() }
        screen.pick("date_created")
        compose.waitUntil(10_000L) { faceTiles().take(3) == listOf(1, 2, 3) }
        compose.onNodeWithTag("atlas-face-results-grid").performScrollToIndex(22)
        compose.waitUntil(10_000L) { 1 !in faceTiles() }
        val place = faceTiles()

        compose.onNodeWithTag("atlas-face-result-${place.inTheMiddle() - 1}").performClick()
        compose.waitUntil(10_000L) { viewer }
        compose.runOnIdle { viewer = false }
        screen.await(place, ::faceTiles)
        screen.rotate()
        screen.await(place, ::faceTiles)

        toRow("atlas-face-results-grid", 0)
        screen.pick("size")
        val largest = (1..40).maxBy { photo(it).sizeBytes }
        compose.waitUntil(10_000L) { faceTiles().firstOrNull() == largest } // a new order starts at the top
    }

    /**
     * What a rotation does since #1944: the session outlives the Activity, and the new Activity gets
     * a new grid state at the old place before its first frame ([GalleryViewModel.adoptNavHost]).
     */
    @Test fun aRotationKeepsTheFaceOrderOfTheKeptSearchAndOnlyOfThat() {
        val session = faceSession(count = 40)
        session.find()
        var activities = 0
        screen.show {
            remember { if (activities++ > 0) session.rehostResultsGrid() }
            FaceSearchRoute(session.port(), 0L, session, FaceSearchStep.Results, emptyList(), onStep = {},
                onOpen = { items, record -> opened += items to record }, onOpenAlbum = { _, _ -> },
                onOpenPeople = {}, onClose = {})
        }
        compose.waitUntil(10_000L) { faceTiles().isNotEmpty() }
        screen.pick("date_created")
        compose.waitUntil(10_000L) { faceTiles().take(3) == listOf(1, 2, 3) }
        compose.onNodeWithTag("atlas-face-results-grid").performScrollToIndex(22)
        compose.waitUntil(10_000L) { 1 !in faceTiles() }
        val place = faceTiles()

        val before = session.resultsGrid
        screen.rotate()
        assertEquals("a second Activity", 2, activities)
        assertNotSame(before, session.resultsGrid)
        screen.await(place, ::faceTiles)
        compose.onNodeWithTag("atlas-face-result-${place.inTheMiddle() - 1}").performClick()
        compose.waitUntil(10_000L) { opened.isNotEmpty() }
        toRow("atlas-face-results-grid", 0)
        screen.assertLine("Date taken, newest first")
        assertEquals("the viewer pages in that order", (1..40).toList(), openedIds())

        // The next search opens on Relevance, also when the phone turns before anyone looks at it.
        session.find()
        screen.rotate()
        compose.waitUntil(10_000L) { faceTiles().take(9) == ranked(1..40).take(9) }
        screen.assertLine("Relevance")
    }

    /** The route only asks its port for the live epoch here. */
    private fun FaceSearchSession.port(): FaceSearchPort = object : FaceSearchPort {
        override fun liveEpoch() = "epoch-1"
        override fun scopeCurrent(epoch: String) = epoch == "epoch-1"
        override fun corpus(epoch: String): FaceSearchCorpus? = null
        override fun authorizedUri(epoch: String, media: IndexedMedia): String? = null
        override fun personName(epoch: String, person: PersonKey): String? = null
        override fun queryCapture(epoch: String): QueryFaceCapture? = null
        override fun querySource(epoch: String, photo: MediaRecord): QueryFaceSource? = null
        override fun indexedFaceCount(epoch: String, photo: MediaRecord) = 0
    }

    // ---------------------------------------------------------------- Find similar

    private val model = "siglip-test:1"
    private fun isVideo(n: Int) = n == 6
    private val posed = 19
    private fun media(n: Int, frame: Long? = null) =
        VisualMedia("atlas-face-media-v1:%064x".format(n), "rev$n", frame)
    private fun number(media: VisualMedia) = media.key.takeLast(64).toInt(16)

    private inner class Similar(private val ids: IntRange) : FindSimilarPort {
        /** Set to hold the pose re-rank, as a slow phone does. */
        var poseGate: CountDownLatch? = null
        /** Photo 19, the fourth best, alone has the reference's pose, so emphasis puts it first. */
        var posedLikeReference: (Int) -> Boolean = { it == posed }
        private val rows = ids.map { n ->
            val c = 0.94f - ranked(ids).indexOf(n) * (0.18f / ids.count())
            media(n, if (isVideo(n)) 4_000L else null) to FloatArray(128).also { it[0] = c; it[n] = sqrt(1f - c * c) }
        }.sortedBy { it.first.key }
        override val modelVersion = model
        override fun liveScope() = "scope-1"
        override fun scopeCurrent(scope: String) = scope == "scope-1"
        override fun source(scope: String) = object : VisualVectorSource {
            override val modelVersion = model
            override fun page(after: VisualVectorCursor?, limit: Int) =
                rows.filter { after == null || it.first.key > after.mediaKey }.take(limit).map { (m, v) ->
                    VisualIndexedVector(m, model, v, VisualVectorCursor("e1", model, m.key, m.frameMs))
                }
            override fun lookup(media: VisualMedia): FloatArray? = null
        }
        override fun media(scope: String, record: MediaRecord): VisualMedia? = null
        override fun authorizedUri(scope: String, media: VisualMedia) = number(media).let { uri(it, isVideo(it)) }
        override fun embed(reference: FindSimilarReference) = FloatArray(128).also { it[0] = 1f }
        private val body = FloatArray(PoseDescriptor.SIZE) { if (it % 3 == 0) 1f else 0f }
        override fun referencePose(reference: FindSimilarReference) = body
        override fun candidatePose(media: VisualMedia, uri: String): FloatArray {
            poseGate?.let { check(it.await(20, TimeUnit.SECONDS)) { "the pose gate stayed shut" } }
            return if (posedLikeReference(number(media))) body else FloatArray(PoseDescriptor.SIZE)
        }
    }

    private lateinit var port: Similar
    private lateinit var similar: FindSimilarSession

    /** What the host is told about the videos in the list it opens. */
    private var startsAt = emptyMap<String, Long>()
    private var activities = 0

    private fun showSimilar(ids: IntRange = 1..14) {
        searchSimilar(ids)
        screen.show { SimilarRoute() }
    }

    @Composable private fun SimilarRoute() {
        // As [GalleryViewModel.adoptNavHost]: a new Activity takes over the place before its first frame.
        remember { if (activities++ > 0) similar.rehostResultsGrid() }
        if (!viewer) FindSimilarRoute(similar, 0L, FindSimilarStep.Results, emptyList(), onStep = {},
            onOpen = { items, record, starts -> opened += items to record; startsAt = starts; viewer = true },
            onOpenSettings = {}, onClose = {}, thumbnail = { null })
    }

    private fun searchSimilar(ids: IntRange) {
        port = Similar(ids)
        val library = ids.associate { uri(it, isVideo(it)) to photo(it, isVideo(it)) }
        similar = FindSimilarSession(port, records = { uris -> library.filterKeys { it in uris } },
            worker = Dispatchers.IO)
        findSimilar()
    }

    private fun findSimilar(reference: Int = 40) = runBlocking {
        similar.search(FindSimilarReference(photo(reference)))
    }

    private fun results() = similar.state.value as FindSimilarState.Results

    /** Opens the tile at [index] and comes back: which photo it was. */
    private fun openTile(index: Int): Int {
        val before = opened.size
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-$index") }
        compose.onNodeWithTag("atlas-visual-hit-$index").performClick()
        compose.waitUntil(10_000L) { opened.size == before + 1 }
        compose.runOnIdle { viewer = false }
        return opened.last().second.id.toInt()
    }

    @Test fun similarPhotosOpenOnRelevanceWithTheRankedListItself() {
        showSimilar()
        val records = results().records
        assertEquals(ranked(1..14), records.map { it.id.toInt() })
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        screen.assertLine("Relevance")
        assertTrue(!screen.has("atlas-photos-sort-direction"))
        assertEquals(ranked(1..14)[3], openTile(3))
        assertSame("the viewer gets the session's own list, as before", records, opened.last().first)
    }

    @Test fun similarPhotosSortedByDateOpenInThatOrderAndKeepAVideosMoment() {
        showSimilar()
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        screen.pick("date_created")
        screen.assertLine("Date taken, newest first")
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-5-video") } // video 6 is the sixth newest
        for (index in listOf(0, 5, 7)) {
            assertEquals("tile $index", index + 1, openTile(index))
            assertEquals((1..14).toList(), openedIds())
            assertEquals("the session's own rows", (1..14).map { id -> results().records.single { it.id.toInt() == id } },
                opened.last().first)
            assertEquals(mapOf(uri(6, true) to 4_000L), startsAt)
            screen.assertLine("Date taken, newest first")
        }
        // Relevance is still the ranking, not the order last opened.
        screen.pick("relevance")
        compose.waitUntil(10_000L) { !screen.has("atlas-visual-hit-5-video") }
        assertEquals(ranked(1..14)[0], openTile(0))
        assertEquals(ranked(1..14), openedIds())
    }

    /**
     * The photos come back from the viewer while every worker that could sort them is busy, and the order line
     * is used before they are ready. It has not moved, a finger on it still opens the menu, and a menu that is
     * open stays open.
     */
    private fun assertOrderLineWorksWhileSorting(firstTile: String) {
        compose.waitUntil(10_000L) { screen.has(firstTile) }
        screen.pick("date_created")
        compose.waitForIdle()
        fun line() = compose.onNodeWithTag("atlas-photos-sort").fetchSemanticsNode().boundsInRoot
        val rest = line()
        whileSorting(firstTile) {
            assertEquals("while the photos are sorted", rest, line())
            compose.onNodeWithTag("atlas-photos-sort").performTouchInput { down(center) }
        }
        assertEquals("once they are", rest, line())
        compose.onNodeWithTag("atlas-photos-sort").performTouchInput { up() }
        assertTrue("the tap opens the menu", screen.has("atlas-media-sort-relevance"))
        screen.choose("date_created")
        whileSorting(firstTile) { screen.openMenu() }
        assertTrue("the open menu stays", screen.has("atlas-media-sort-relevance"))
    }

    /** Goes to the viewer and back, does [act] before the photos have their order, and waits until they have. */
    @OptIn(DelicateCoroutinesApi::class)
    private fun whileSorting(firstTile: String, act: () -> Unit) {
        compose.runOnIdle { viewer = true }
        compose.waitForIdle()
        val workers = maxOf(2, Runtime.getRuntime().availableProcessors())
        val busy = CountDownLatch(workers)
        val sorted = CountDownLatch(1)
        repeat(workers) { GlobalScope.launch(Dispatchers.Default) { busy.countDown(); sorted.await() } }
        try {
            assertTrue("every worker is busy", busy.await(20, TimeUnit.SECONDS))
            compose.runOnIdle { viewer = false }
            compose.waitForIdle()
            assertTrue("still being sorted", !screen.has(firstTile))
            act()
        } finally {
            sorted.countDown()
        }
        compose.waitUntil(10_000L) { screen.has(firstTile) }
    }

    @Test fun theOrderLineWorksWhileSimilarPhotosAreSorted() {
        showSimilar()
        assertOrderLineWorksWhileSorting("atlas-visual-hit-0")
    }

    @Test fun theOrderLineWorksWhileFaceResultsAreSorted() {
        val session = faceSession(count = 14)
        session.find()
        showFaceRoute(session)
        assertOrderLineWorksWhileSorting("atlas-face-result-0")
    }

    @Test fun aRotationKeepsTheSimilarOrderOfTheKeptSearchAndOnlyOfThat() {
        showSimilar(1..38)
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        screen.pick("date_created")
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-5-video") }
        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(21)
        fun onScreen() = screen.tagged("atlas-visual-hit-")
        val place = onScreen()
        assertTrue("scrolled away from the top: $place", place.first() > 0)

        val before = similar.resultsGrid
        screen.rotate()
        assertEquals("a second Activity", 2, activities)
        assertNotSame(before, similar.resultsGrid)
        screen.await(place, ::onScreen)
        assertEquals(place.inTheMiddle() + 1, openTile(place.inTheMiddle()))
        toRow("atlas-visual-search-grid", 0)
        screen.assertLine("Date taken, newest first")
        assertEquals((1..38).toList(), openedIds())
        assertEquals("a video still starts at its moment", mapOf(uri(6, true) to 4_000L), startsAt)

        findSimilar(reference = 39)
        screen.rotate()
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        screen.assertLine("Relevance")
        assertEquals(ranked(1..38)[0], openTile(0))
    }

    @Test fun similarPhotosKeepTheirPlaceBehindTheViewer() {
        showSimilar(1..60)
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        fun onScreen() = screen.tagged("atlas-visual-hit-")
        for (key in listOf(null, "date_created")) {
            if (key != null) {
                toRow("atlas-visual-search-grid", 0)
                screen.pick(key)
                compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-5-video") }
                assertEquals("a new order starts at the top", 0, onScreen().first())
            }
            compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(30)
            compose.waitUntil(10_000L) { onScreen().first() > 0 }
            val place = onScreen()
            openTile(place.inTheMiddle())
            screen.await(place, ::onScreen)
        }
        // Another search starts at the top.
        compose.runOnIdle { viewer = true }
        findSimilar(reference = 61)
        compose.runOnIdle { viewer = false }
        compose.waitUntil(10_000L) { onScreen().firstOrNull() == 0 }
    }

    @Test fun similarPhotosFilteredAndSortedOpenInThatOrderWithAVideosMoment() {
        showSimilar()
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        screen.filter("IMG_0")
        compose.waitUntil(10_000L) { screen.tagged("atlas-visual-hit-").let { it.isNotEmpty() && it.last() < 9 } }
        screen.pick("size")
        val largest = (1..9).sortedByDescending { photo(it).sizeBytes }
        assertNotEquals("the sizes run in an order of their own", ranked(1..9), largest)
        val video = "atlas-visual-hit-${largest.indexOf(6)}"
        compose.waitUntil(10_000L) { screen.has("atlas-visual-search-grid") }
        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToNode(hasTestTag(video))
        compose.waitUntil(10_000L) { screen.has("$video-video") }
        assertEquals("the tapped tile", 6, openTile(largest.indexOf(6)))
        assertEquals("the viewer pages through the narrowed list in its order", largest, openedIds())
        assertEquals("the video starts at its best moment", 4_000L, startsAt[uri(6, true)])
    }

    @Test fun aFilterOnSimilarPhotosShowsItsListFromTheTop() {
        showSimilar(1..120)
        fun onScreen() = screen.tagged("atlas-visual-hit-")
        compose.waitUntil(10_000L) { onScreen().firstOrNull() == 0 }
        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(100)
        compose.waitUntil(10_000L) { onScreen().first() > 60 }
        screen.filter("IMG_1") // 10 to 19 and 100 to 120: more than a screen
        compose.waitUntil(10_000L) { onScreen().isNotEmpty() && onScreen().all { it < 31 } }
        assertEquals("the narrowed list opens at its best match", 0, onScreen().first())

        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(28)
        compose.waitUntil(10_000L) { onScreen().first() > 0 }
        compose.onNodeWithTag("atlas-search-close").performClick()
        compose.waitUntil(10_000L) { onScreen().firstOrNull() == 0 } // and so does the whole list again
    }

    @Test fun similarPhotosKeepTheirFilterBehindTheViewerAndOnRotation() {
        showSimilar(1..120)
        fun onScreen() = screen.tagged("atlas-visual-hit-")
        compose.waitUntil(10_000L) { onScreen().firstOrNull() == 0 }
        screen.filter("IMG_1")
        val rows = ranked(1..120).filter { "$it".startsWith("1") && it >= 10 }
        compose.waitUntil(10_000L) { onScreen().isNotEmpty() && onScreen().last() < rows.size && !screen.has("atlas-visual-hit-${rows.size}") }
        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(28)
        compose.waitUntil(10_000L) { onScreen().first() > 0 }
        val place = onScreen()
        assertEquals("the tapped tile", rows[place.inTheMiddle()], openTile(place.inTheMiddle()))
        assertEquals(rows, openedIds())
        screen.await(place, ::onScreen)
        assertEquals("the same list after Back", rows[place.inTheMiddle()], openTile(place.inTheMiddle()))
        screen.rotate()
        screen.await(place, ::onScreen)
        assertEquals("and after a rotation", rows[place.inTheMiddle()], openTile(place.inTheMiddle()))

        compose.runOnIdle { viewer = true }
        findSimilar(reference = 121)
        compose.runOnIdle { viewer = false }
        compose.waitUntil(10_000L) { onScreen().firstOrNull() == 0 }
        assertEquals("another search starts whole", ranked(1..120)[0], openTile(0))
        assertEquals(ranked(1..120), openedIds())
    }

    @Test fun emphasisingPoseShowsTheNewBestMatch() {
        showSimilar(1..38)
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        val best = ranked(1..38).first()
        port.posedLikeReference = { it != best } // the best match so far drops well below the first screen's top row
        compose.onNodeWithTag("atlas-visual-search-pose-toggle").performClick()
        compose.waitUntil(20_000L) { results().shown.hits.indexOfFirst { number(it.media) == best } > 5 }
        compose.waitUntil(10_000L) { screen.tagged("atlas-visual-hit-").firstOrNull() == 0 }
        assertEquals(results().records.first().id.toInt(), openTile(0))
    }

    @Test fun similarPhotosWaitForTheirKeptOrder() {
        searchSimilar(1..14)
        screen.prefs.edit().putString("find_similar.search", similar.searchId).putString("find_similar.key", "SIZE").commit()
        screen.assertLoadsQuietlyUntilSorted("atlas-visual-search-grid") { SimilarRoute() }
        screen.assertLine("Size, largest first")
    }

    @Test fun aNewReferenceOpensOnRelevanceAgain() {
        showSimilar()
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        screen.pick("size")
        screen.assertLine("Size, largest first")
        compose.runOnIdle { viewer = true }
        findSimilar(reference = 39)
        compose.runOnIdle { viewer = false }
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        screen.assertLine("Relevance")
        assertEquals(ranked(1..14)[0], openTile(0))
    }

    @Test fun aLatePoseRankingNeverMovesASortedGrid() {
        showSimilar(1..38)
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-0") }
        port.poseGate = CountDownLatch(1)
        compose.onNodeWithTag("atlas-visual-search-pose-toggle").performClick()
        compose.waitUntil(10_000L) { screen.has("atlas-visual-search-pose-running") }
        screen.pick("date_created")
        compose.waitUntil(10_000L) { screen.has("atlas-visual-hit-5-video") }
        assertTrue("pose emphasis belongs to Relevance", !screen.has("atlas-visual-search-pose-toggle") &&
            !screen.has("atlas-visual-search-pose-running"))
        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(21)
        fun onScreen() = screen.tagged("atlas-visual-hit-")
        val place = onScreen()
        assertTrue("scrolled away from the top: $place", place.first() > 0)

        port.poseGate!!.countDown()
        compose.waitUntil(20_000L) { results().shown.hits.first().media.let(::number) == posed }
        compose.waitForIdle()
        assertEquals("the late ranking left the grid where it was", place, onScreen())
        assertEquals(place.inTheMiddle() + 1, openTile(place.inTheMiddle()))
        assertEquals((1..38).toList(), openedIds())

        toRow("atlas-visual-search-grid", 0)
        screen.pick("relevance")
        compose.waitUntil(10_000L) { screen.has("atlas-visual-search-pose-toggle") }
        assertEquals("Relevance shows the pose ranking", posed, openTile(0))
        assertNotEquals((1..38).toList(), openedIds())
    }

    // -------------------------------------------------- the search of both results screens

    /** Opens the first photo and comes back, which folds the search: the list the viewer got. */
    private fun listOpenedFrom(tile: String): List<Int> {
        val before = opened.size
        compose.waitUntil(10_000L) { screen.has("$tile-0") }
        compose.onNodeWithTag("$tile-0").performClick()
        compose.waitUntil(10_000L) { opened.size == before + 1 }
        compose.runOnIdle { viewer = false }
        return openedIds()
    }

    private fun pickInSearch(suggestion: String, chip: String) {
        compose.waitUntil(10_000L) { screen.has(suggestion) }
        compose.onNodeWithTag(suggestion).performClick()
        compose.waitForIdle()
        assertTrue("the filter's chip appears", screen.has(chip))
    }

    /** The Date row changes the filters and then the words: both must stay. */
    private fun aDateBesideAWordBecomesAFilter(tile: String) {
        val thirties = ranked(30..39)
        val inNovember = thirties.filter { id ->
            Calendar.getInstance().apply { timeInMillis = photo(id).takenAtMillis }.get(Calendar.MONTH) == Calendar.NOVEMBER
        }
        assertTrue("some of them are of November, not all", inNovember.size in 1 until thirties.size)
        screen.filter("IMG_3 november 2025")
        pickInSearch("atlas-scoped-date-suggestion", "atlas-scoped-date-chip")
        compose.onNodeWithTag("atlas-scoped-search-field").assertTextContains("IMG_3")
        assertEquals("the date and the other word narrow together", inNovember, listOpenedFrom(tile))
    }

    /** Close empties the field and then drops the filters: neither may bring the other back. */
    private fun closeClearsTheWordAndTheFilter(tile: String) {
        screen.filter("Camera")
        pickInSearch("atlas-scoped-suggestion", "atlas-scoped-chip")
        screen.filter("IMG_3")
        compose.waitUntil(10_000L) { screen.has("$tile-9") && !screen.has("$tile-10") }
        compose.onNodeWithTag("atlas-search-close").performClick()
        assertEquals("the whole list is back", ranked(1..39), listOpenedFrom(tile))
        assertFoldedSearch("Search this screen", active = false)
    }

    /** Back and a rotation keep the filter: the search is open again and shows it, also without words (#1174). */
    private fun aSearchThatFiltersComesBackOpen(tile: String) {
        compose.waitUntil(10_000L) { screen.has("$tile-0") }
        assertFoldedSearch("Search this screen", active = false)
        screen.filter("Camera")
        pickInSearch("atlas-scoped-suggestion", "atlas-scoped-chip")
        fun filters(words: String) {
            compose.waitForIdle()
            assertTrue("the search shows its filter", screen.has("atlas-search-expanded") && screen.has("atlas-scoped-chip"))
            if (words.isNotEmpty()) compose.onNodeWithTag("atlas-scoped-search-field").assertTextContains(words)
        }
        listOpenedFrom(tile)
        filters("")
        screen.rotate()
        filters("")
        screen.filter("IMG_3")
        listOpenedFrom(tile)
        filters("IMG_3")
    }

    private fun assertFoldedSearch(label: String, active: Boolean) {
        compose.waitForIdle()
        assertTrue("the search is folded", !screen.has("atlas-search-expanded"))
        compose.onNodeWithTag("atlas-search-expand").assertContentDescriptionEquals(label)
        assertEquals("drawn as active: $label", active, screen.drawsInAccent("atlas-search-expand"))
    }

    private fun showManyFaces() = faceSession(count = 39).let { it.find(); showFaceRoute(it) }

    @Test fun aDateInTheSearchOnFaceResultsBecomesAFilter() {
        showManyFaces()
        aDateBesideAWordBecomesAFilter("atlas-face-result")
    }

    @Test fun aDateInTheSearchOnSimilarPhotosBecomesAFilter() {
        showSimilar(1..39)
        aDateBesideAWordBecomesAFilter("atlas-visual-hit")
    }

    @Test fun closingTheSearchOnFaceResultsClearsItsWordAndItsFilter() {
        showManyFaces()
        closeClearsTheWordAndTheFilter("atlas-face-result")
    }

    @Test fun closingTheSearchOnSimilarPhotosClearsItsWordAndItsFilter() {
        showSimilar(1..39)
        closeClearsTheWordAndTheFilter("atlas-visual-hit")
    }

    @Test fun theSearchOnFaceResultsComesBackOpenWithItsFilter() {
        showManyFaces()
        aSearchThatFiltersComesBackOpen("atlas-face-result")
    }

    @Test fun theSearchOnSimilarPhotosComesBackOpenWithItsFilter() {
        showSimilar(1..39)
        aSearchThatFiltersComesBackOpen("atlas-visual-hit")
    }
}
