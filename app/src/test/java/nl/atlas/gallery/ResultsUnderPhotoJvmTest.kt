package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featuresearch.face.FaceReference
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.FaceSearchSession
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.face.FaceSearchStep
import nl.atlas.gallery.featuresearch.face.QueryFace
import nl.atlas.gallery.featuresearch.face.QueryFaceCapture
import nl.atlas.gallery.featuresearch.face.QueryFaceSource
import nl.atlas.gallery.featuresearch.visual.FindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.FakeVideo
import nl.atlas.gallery.testkit.FakeVideos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SORT-1R (#177): what the real MainActivity keeps of Hidden and of Find similar while a photo of
 * theirs is open, and over a rotation: the scroll place, and the moment each video starts at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ResultsUnderPhotoJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** The second half of the pictures is hidden before the app starts. */
    private val hide = object : ExternalResource() {
        override fun before() = check(HiddenMediaStore(RuntimeEnvironment.getApplication())
            .hide((SHOWN + 1..2 * SHOWN).map { "external_primary/$it" })) { "nothing was hidden" }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(FakeMediaLibrary(List(2 * SHOWN) { step ->
        FakePicture("IMG_177_%03d.png".format(step + 1), "Pictures/ATLAS-Sort-177/", NOW - step * 1_000L)
    })).around(FakeVideos(List(2) { step ->
        FakeVideo(CLIP + step, "CLIP_177_$step.mp4", "Movies/ATLAS-Sort-177/", NOW - 500_000L - step * 1_000L, 60_000L)
    })).around(hide).around(compose)

    private val model get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    // ---------------------------------------------------------------- Hidden

    @Test fun hiddenKeepsItsPlaceBehindAPhotoAndOverARotationUntilItCloses() {
        openHidden()
        val top = hiddenTiles()
        compose.onNodeWithTag("atlas-hidden-grid").performScrollToIndex(45)
        waitFor("further down in Hidden") { hiddenPlace() > 0 }
        val place = hiddenPlace()

        openHiddenPhoto()
        back()
        waitFor("Hidden again") { hiddenTiles().isNotEmpty() }
        assertEquals("Back from a photo", place, hiddenPlace())

        openHiddenPhoto()
        rotate()
        waitFor("the hidden photo after the rotation") { exists(hasTestTag("atlas-viewer")) }
        back()
        waitFor("Hidden again") { hiddenTiles().isNotEmpty() }
        assertEquals("Back after a rotation", place, hiddenPlace())

        back()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        assertNull("nothing about Hidden stays in memory", model.rotation.hiddenGrid)
        openHidden()
        assertEquals("a new visit starts at the top", 0f, hiddenPlace())
        assertEquals(top, hiddenTiles())
    }

    /**
     * Hidden is sorted only when the app gives it a viewer that takes its order, so this looks at the
     * real page and not at how MainActivity writes that down.
     */
    @Test fun hiddenIsSortedInTheAppAndTheViewerPagesInThatOrder() {
        openHidden()
        assertEquals("newest first", (SHOWN + 5).toLong(), openedHiddenPhoto((SHOWN + 1..2 * SHOWN).toList()))
        back()
        waitFor("the order line") { exists(hasTestTag("atlas-photos-sort")) && !exists(hasTestTag("atlas-viewer")) }
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        waitFor("the order menu") { exists(hasTestTag("atlas-media-sort-size")) }
        compose.onNodeWithTag("atlas-media-sort-size").performClick()
        waitFor("the largest first") {
            !exists(hasTestTag("atlas-photos-sort-menu")) && hiddenTiles().size > 4 && compose
                .onNodeWithTag("atlas-photos-sort").fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription].single() == "Sort: Size, largest first"
        }
        frames(20)
        assertEquals("largest first", (2 * SHOWN - 4).toLong(), openedHiddenPhoto((2 * SHOWN downTo SHOWN + 1).toList()))
    }

    /** Opens the fifth photo; the viewer pages through [expected]. */
    private fun openedHiddenPhoto(expected: List<Int>): Long? {
        openHiddenPhoto()
        val viewer = checkNotNull(model.rotation.viewer)
        assertEquals("the viewer's order", expected, viewer.items.map { it.id.toInt() })
        return viewer.items.firstOrNull { it.uri == viewer.focusedUri }?.id
    }

    private fun openHidden() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        if (!exists(hasTestTag("atlas-collections-landing"))) compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        // The albums and types come in above this row while the app still reads, and push it off the screen
        // again: found and opened in one go.
        val row = hasTestTag("atlas-albums-hidden-row")
        waitFor("the Hidden row") {
            runCatching { compose.onNodeWithTag("atlas-collections-list").performScrollToNode(row) }
            val open = compose.onAllNodes(row).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsActions.OnClick)?.action
            open != null && compose.runOnUiThread(open)
        }
        waitFor("Hidden") { hiddenTiles().size > 3 }
    }

    private fun openHiddenPhoto() {
        compose.onAllNodes(HIDDEN_TILE)[4].performTouchInput { click() }
        waitFor("the hidden photo") { exists(hasTestTag("atlas-viewer")) }
    }

    /** A hidden tile says no name: only where it is. */
    private fun hiddenTiles() = compose.onAllNodes(HIDDEN_TILE).fetchSemanticsNodes().map { it.boundsInRoot }

    /** Where the drawn grid is, as TalkBack hears it. */
    private fun hiddenPlace() = compose.onNodeWithTag("atlas-hidden-grid").fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()

    // ---------------------------------------------------------------- Find similar

    @Test fun similarPhotosKeepTheirPlaceBehindAPhotoAndOverARotation() {
        findSimilar()
        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(30)
        waitFor("further down in the results") { hits().first() > 0 }
        val place = hits()

        openHit(place[4])
        back()
        waitFor("the results again") { hits().isNotEmpty() }
        assertEquals("Back from a photo", place, hits())

        openHit(place[4])
        val session = checkNotNull(model.rotation.results).similar
        val before = session.resultsGrid
        rotate()
        waitFor("the photo after the rotation") { exists(hasTestTag("atlas-viewer")) }
        assertNotSame("the old Activity's layout goes with it", before, session.resultsGrid)
        back()
        waitFor("the results again") { hits().isNotEmpty() }
        assertEquals("Back after a rotation", place, hits())
    }

    @Test fun aVideoFoundThroughAFilterStartsAtItsMomentAlsoAfterARotation() {
        findSimilar()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the search field") { exists(hasTestTag(FIELD)) }
        compose.onNodeWithTag(FIELD).performTextInput("CLIP")
        waitFor("the two clips") { hits() == listOf(0, 1) }
        openHit(0)

        val open = checkNotNull(model.rotation.viewer)
        assertEquals("the narrowed list is open", 2, open.items.size)
        val moments = open.items.associate { it.uri to moment(it) }
        frames(30)
        rotate() // the page writes down where its player stands
        waitFor("the video after the rotation") { exists(hasTestTag("atlas-viewer")) }
        assertEquals("the player stood at the best moment", moments.getValue(open.focusedUri),
            model.rotation.playback.positions.find(open.focusedUri))
        assertEquals("and the other clip still knows its own", moments, model.rotation.viewer?.startPositions)

        back()
        waitFor("the results again") { hits().isNotEmpty() }
        assertNull("the closed viewer keeps nothing", model.rotation.viewer)
    }

    /** Inside a screen a search by face finds videos too (#181), each at a moment of its own. */
    @Test fun aVideoFoundByItsFaceStartsWhereThatFaceIs() {
        waitFor("Pictures") { exists(TILE) }
        val app = model
        val kept = checkNotNull(app.rotation.results)
        val clips = app.publishedInventory.value.items.filter { it.isVideo }
        val session = FaceSearchSession(FaceInClips(clips), { uris -> clips.associateBy { it.uri }.filterKeys { it in uris } })
        compose.runOnUiThread {
            app.rotation.results = RetainedSearch(kept.host, kept.facePort, session, kept.similar)
        }
        rotate() // the new Activity takes the session that is there
        waitFor("Pictures") { exists(TILE) }
        runBlocking {
            session.search(FaceReference.Picked(QueryFace(FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f },
                SFaceModel.EMBEDDER_VERSION, UnknownFaceBox(0.2f, 0.2f, 0.4f, 0.5f))), inside = clips)
        }
        compose.runOnUiThread { NavFlags(app).faceStep.value = FaceSearchStep.Results }
        waitFor("the two clips") { exists(hasTestTag("atlas-face-result-1")) }
        val second = (session.state.value as FaceSearchState.Results).records[1]
        compose.onNodeWithTag("atlas-face-result-1").performClick()
        waitFor("the clip in the viewer") { exists(hasTestTag("atlas-viewer")) }

        val open = checkNotNull(model.rotation.viewer)
        assertEquals(second.uri, open.focusedUri)
        assertEquals("each clip at the moment its face is in", clips.associate { it.uri to moment(it) }, open.startPositions)
    }

    /** One face, the same in every clip. */
    private class FaceInClips(private val clips: List<MediaRecord>) : FaceSearchPort {
        private fun media(n: Int) = IndexedMedia("atlas-face-media-v1:%064x".format(n), "rev$n")
        override fun liveEpoch() = "epoch-1"
        override fun scopeCurrent(epoch: String) = epoch == "epoch-1"
        override fun corpus(epoch: String) = FaceSearchCorpus.Builder(SFaceModel.EMBEDDER_VERSION).apply {
            clips.forEachIndexed { n, clip ->
                add(NativeFaceObservationId("%032x".format(n)), media(n), IndexedFaceBox(0.1f, 0.1f, 0.3f, 0.4f), null,
                    FloatArray(SFaceModel.DIMENSION).also { it[0] = 0.9f - n * 0.1f; it[n + 1] = sqrt(1f - it[0] * it[0]) },
                    moment(clip))
            }
        }.build(ClusterReviewFacts.NONE, clustersPublished = true)
        override fun mediaKey(record: MediaRecord) = media(clips.indexOfFirst { it.uri == record.uri }).key
        override fun authorizedUri(epoch: String, media: IndexedMedia) = clips[media.revision.removePrefix("rev").toInt()].uri
        override fun personName(epoch: String, person: PersonKey): String? = null
        override fun queryCapture(epoch: String): QueryFaceCapture? = null
        override fun querySource(epoch: String, photo: MediaRecord): QueryFaceSource? = null
        override fun indexedFaceCount(epoch: String, photo: MediaRecord) = 1
    }

    /** From the first photo in Pictures, with an index of our own in place of the scanned one. */
    private fun findSimilar() {
        waitFor("Pictures") { exists(TILE) }
        val app = model // the session asks from its own thread, where the test rule has no Activity
        val kept = checkNotNull(app.rotation.results)
        val rows = {
            HiddenMedia.visible(app.publishedInventory.value.items, app.hiddenLive.keys.value.orEmpty()).associateBy { it.uri }
        }
        compose.runOnUiThread {
            app.rotation.results = RetainedSearch(kept.host, kept.facePort, kept.face,
                FindSimilarSession(Likeness { rows().values.toList() }, { uris -> rows().filterKeys { it in uris } }))
        }
        rotate() // the new Activity takes the session that is there
        waitFor("Pictures") { exists(TILE) }
        compose.onAllNodes(TILE)[0].performTouchInput { click() }
        waitFor("the photo") { exists(hasTestTag("atlas-viewer-more")) }
        compose.onNodeWithTag("atlas-viewer-more").performClick()
        waitFor("its menu") { exists(hasTestTag("atlas-viewer-find-similar")) }
        compose.onNodeWithTag("atlas-viewer-find-similar").performClick()
        waitFor("the similar photos") { hits().firstOrNull() == 0 }
    }

    private fun openHit(index: Int) {
        compose.onNodeWithTag("atlas-visual-hit-$index").performClick()
        waitFor("result $index in the viewer") { exists(hasTestTag("atlas-viewer")) }
    }

    private fun hits(): List<Int> = compose.onAllNodes(HIT, useUnmergedTree = true).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { it.config[SemanticsProperties.TestTag].removePrefix("atlas-visual-hit-").toInt() }

    /** Every item of the library is a clear match; the higher its number, the better. */
    private class Likeness(private val library: () -> List<MediaRecord>) : FindSimilarPort {
        override val modelVersion = "siglip-test:1"
        private fun media(n: Int, row: MediaRecord) = VisualMedia("atlas-face-media-v1:%064x".format(n), "rev$n",
            if (row.isVideo) moment(row) else null)
        override fun liveScope() = "scope-1"
        override fun scopeCurrent(scope: String) = scope == "scope-1"
        override fun source(scope: String) = object : VisualVectorSource {
            override val modelVersion = "siglip-test:1"
            override fun page(after: VisualVectorCursor?, limit: Int) = library().mapIndexed { n, row -> n to media(n, row) }
                .filter { (_, media) -> after == null || media.key > after.mediaKey }.take(limit).map { (n, media) ->
                    val c = 0.80f + n * 0.001f
                    VisualIndexedVector(media, modelVersion,
                        FloatArray(256).also { it[0] = c; it[n + 1] = sqrt(1f - c * c) },
                        VisualVectorCursor("e1", modelVersion, media.key, media.frameMs))
                }
            override fun lookup(media: VisualMedia): FloatArray? = null
        }
        override fun media(scope: String, record: MediaRecord): VisualMedia? = null
        override fun authorizedUri(scope: String, media: VisualMedia) =
            library()[media.revision.removePrefix("rev").toInt()].uri
        override fun embed(reference: FindSimilarReference) = FloatArray(256).also { it[0] = 1f }
        override fun referencePose(reference: FindSimilarReference): FloatArray? = null
        override fun candidatePose(media: VisualMedia, uri: String): FloatArray? = null
    }

    // ---------------------------------------------------------------- the phone

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun rotate() {
        val before = model
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertTrue("the ViewModel outlives the Activity", before === model)
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; on screen ${tags()}")
            frames(5)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun tags() = compose.onAllNodes(SemanticsMatcher("any tag") { SemanticsProperties.TestTag in it.config })
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }.distinct()

    private companion object {
        const val SHOWN = 60
        const val NOW = 1_790_000_000_000L
        const val CLIP = 5_000L
        const val FIELD = "atlas-scoped-search-field"

        /** Where each clip matches best. */
        fun moment(clip: MediaRecord) = 4_000L + (clip.id - CLIP) * 3_000L

        fun tagged(name: String, pattern: Regex) = SemanticsMatcher(name) { node ->
            pattern.matches(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
        }
        val TILE = tagged("a picture", Regex("atlas-timeline-media-.*"))
        val HIT = tagged("a similar photo", Regex("atlas-visual-hit-\\d+"))
        val HIDDEN_TILE = hasTestTag("atlas-hidden-tile")
    }
}
