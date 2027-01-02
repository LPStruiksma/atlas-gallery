package nl.atlas.gallery

import android.os.Looper
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2247: a page waits for the report of its own edit, but a group that another screen named is
 * gone: its page still closes. #2577: and the page stays open whenever that report comes, also
 * between two frames. Synthetic rows only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonPageTargetGoneTest {
    @get:Rule val compose = createComposeRule()

    private val memory = object : PeopleOptInMemory {
        var optIn: PeopleOptIn? = null
        var published: PublishedFaceScope? = null
        override fun load() = optIn
        override fun save(value: PeopleOptIn?) { optIn = value }
        override fun loadVisual() = false
        override fun saveVisual(enabled: Boolean) = Unit
        override fun loadPublished() = published
        override fun savePublished(value: PublishedFaceScope?) { published = value }
        override fun loadPublishedVisual(): PublishedVisualScope? = null
        override fun savePublishedVisual(value: PublishedVisualScope?) = Unit
    }
    private val store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { true },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = memory,
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })

    private var request by mutableStateOf<NativePersonAlbumRequest?>(null)
    private var followed = false

    /** Keeps what it is given until the test runs it, one turn at a time and on the test's own thread. */
    private class Turns : CoroutineDispatcher() {
        private val waiting = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { waiting += block }
        fun next(what: String) = checkNotNull(waiting.poll()) { "$what has not come" }.run()
    }

    /** An edit has three turns: it starts, it writes, it reports. No thread can run ahead of the test. */
    private val turns = Turns()
    private val writes = Turns()
    private val edits = UserEditScope(dispatcher = turns, io = writes)

    @After fun cleanup() {
        request = null
        compose.waitForIdle()
        awaitStoreReaders()
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    private fun photo(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id",
        volumeName = "external_primary", isVideo = false, id = id,
        providerVersion = "synthetic-provider", generationModified = 10 + id,
        sizeBytes = 1_000L + id, modifiedAtSeconds = 1_700_000_000L + id, editorRevision = 0L,
        widthPixels = 480, heightPixels = 480, orientationDegrees = 0)

    /** People on, three photos of each synthetic face, scanned and grouped, not named; the page of the first. */
    private fun openUnnamedPage(faces: Int = 1): String {
        host.start("gallery-1", (1L..3L * faces).map(::photo))
        val epoch = requireNotNull(store.activeEpoch())
        var photo = 0
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            val face = photo++ / 3
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == face) 1f else 0f }),
                SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        val group = requireNotNull(host.reviewState(epoch)).clusters.unknownClusters
            .also { assertEquals(faces, it.size) }.first()
        request = NativePersonAlbumRequest(PersonPageTarget.Unnamed(group.id), "")
        val people = PeopleHomeSummary(epoch, "synthetic", emptyMap(), emptyList())
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                CompositionLocalProvider(LocalUserEdits provides edits) {
                    request?.let { opened ->
                        NativePersonAlbumRoute(host, "gallery-1", opened, people, emptyList(),
                            rememberLazyGridState(), 1L, onBack = { request = null },
                            onOpen = { _, _ -> }, onRetarget = { followed = true; request = it })
                    }
                }
            }
        }
        wait("the unnamed page") { shows(hasText("Add name")) }
        return epoch
    }

    private fun shows(matcher: androidx.compose.ui.test.SemanticsMatcher) =
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun wait(what: String, done: () -> Boolean) = compose.waitUntil(what, 20_000) {
        compose.waitForIdle()
        done()
    }

    @Test fun aGroupNamedElsewhereStillClosesThePage() {
        val epoch = openUnnamedPage()
        val review = requireNotNull(host.reviewState(epoch))
        val group = review.clusters.unknownClusters.single()
        assertTrue(host.review(PeopleClusterReviewCommand(review, PeopleReviewAction.NameCluster(
            group.id, PersonKey("native-" + group.id.anchor.localHex), "Ada"))))
        wait("the page closes") { request == null }
    }

    /** The cursor of a focused field never rests, so the clock is moved by hand. */
    private fun frames(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "still waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(1)
        }
    }

    private fun there(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(false).isNotEmpty()

    /** Names the open page's group and returns when the write is done; its report still waits. */
    private fun name(words: String) {
        compose.mainClock.autoAdvance = false
        // The header is drawn anew when the photos come in, and a click under way then opens nothing.
        frames("the whole page") { there("atlas-person-album-count") }
        compose.onNodeWithTag("atlas-person-name").performClick()
        frames("the field") { there("atlas-person-name-field") }
        compose.onNodeWithTag("atlas-person-name-field").performTextInput(words)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("atlas-person-name-field").performImeAction()
        // The clock stands still meanwhile: a report "after 20 ms" counts from the write.
        compose.runOnUiThread { turns.next("the edit"); writes.next("its write") }
    }

    private fun report() = compose.runOnUiThread { turns.next("the report") }

    /** Opens the page of a group from no page at all, so that nothing of the page before is still there. */
    private fun open(group: PersonPageTarget) {
        request = null
        frames("no page") { !there("atlas-person-name") }
        request = NativePersonAlbumRequest(group, "")
        followed = false
    }

    /**
     * #2577: the report moves the page to the person the group became. When the page is to be
     * drawn anyway, it can see the report a frame before the host, which holds the request, has
     * it follow: its old group was gone, nothing was under way, and it closed.
     */
    @Test fun thePageStaysOpenWheneverItsOwnNamingReports() {
        val moments = (0..36 step 3).toList()
        val epoch = openUnnamedPage(faces = moments.size)
        val closed = moments.filter { moment ->
            val group = requireNotNull(host.reviewState(epoch)).clusters.unknownClusters.first()
            open(PersonPageTarget.Unnamed(group.id))
            name("Ada $moment")
            repeat(moment) {
                compose.mainClock.advanceTimeBy(1, ignoreFrameDuration = true)
                Snapshot.sendApplyNotifications()
                Thread.sleep(2)
            }
            report()
            assertTrue("the report after $moment ms names the person", followed)
            repeat(40) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(2) }
            request?.person == null
        }
        assertEquals("the page closed when the report came after these ms", emptyList<Int>(), closed)
    }

    /** What the page left itself is remembered, and never keeps a page open whose person did leave. */
    @Test fun afterItsOwnNamingAndAfterUndoThePageStillClosesWhenItsTargetLeaves() {
        val epoch = openUnnamedPage(faces = 2)
        fun review() = requireNotNull(host.reviewState(epoch))
        fun elsewhere(action: PeopleReviewAction) =
            assertTrue(host.review(PeopleClusterReviewCommand(review(), action)))
        val unnamed = requireNotNull(request)
        name("Ada")
        report()
        frames("the page of Ada") { request?.person != null && there("atlas-person-undo") }
        compose.onNodeWithTag("atlas-person-undo").performClick()
        frames("the group again") { request?.target == unnamed.target }
        repeat(20) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(2) }
        assertEquals("Undo keeps the page", unnamed.target, request?.target)
        val group = review().clusters.unknownClusters.first { PersonPageTarget.Unnamed(it.id) == unnamed.target }
        elsewhere(PeopleReviewAction.NameCluster(group.id, PersonKey("synthetic-ada"), "Ada"))
        frames("the page of the group closes") { request == null }

        val other = review().clusters.unknownClusters.single()
        open(PersonPageTarget.Unnamed(other.id))
        name("Bo")
        report()
        frames("the page of Bo") { request?.person != null }
        elsewhere(PeopleReviewAction.MergePeople(requireNotNull(request?.person), PersonKey("synthetic-ada")))
        frames("the page of Bo closes") { request == null }
    }
}
