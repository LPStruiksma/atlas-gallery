package nl.atlas.gallery

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.ReviewDisplay
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #2580: how long the host keeps the review of People in memory (100 MB on a large library). Synthetic rows only. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReviewLetGoTest {
    private val store = FaceIndexStore(RuntimeEnvironment.getApplication(), copyPartRows = 2)
    @get:Rule val compose = createComposeRule()

    private val time = TestScope()
    private var clock = { time.currentTime }
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { true },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = PeopleOptInMemory.NONE,
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        },
        clockElapsedMs = { clock() })

    @After fun cleanup() {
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

    /** People on, with a face in each of [count] photos, scanned and grouped. */
    private fun library(count: Int): String {
        host.start("gallery-1", (1L..count).map(::photo))
        val epoch = requireNotNull(store.activeEpoch())
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f }), SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        return epoch
    }

    /** What a page of People asks for. Not inlined: nothing of it stays on the stack of the test. */
    private fun read(epoch: String): Int = host.reviewState(epoch)!!.clusters.faceCount

    /** A review nobody holds any more is gone after a collection. */
    private fun collected(epoch: String): Boolean {
        repeat(50) {
            System.gc()
            if (host.liveReview(epoch) == null) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun minutes(count: Int) { time.advanceTimeBy(count * 60_000L); time.runCurrent() }

    @Test fun theReviewGoesFiveMinutesAfterItsLastUse() {
        val epoch = library(7)
        time.backgroundScope.launch { host.letGoOfUnusedReview() }
        assertEquals(7, read(epoch))
        minutes(4)
        assertEquals("kept for who comes back", 7, host.reviewFacesHeld())
        assertNotNull(host.liveReview(epoch))
        minutes(4)
        assertEquals("the last use counts", 7, host.reviewFacesHeld())
        minutes(1)
        assertEquals(0, host.reviewFacesHeld())
        assertEquals("what a crash record says", 0, PeopleHeld.faces)
        assertEquals(1L, host.readStats.snapshot().reviewsLetGo)
        assertTrue("out of memory", collected(epoch))
        // The next page reads it again, and again it is kept for a while.
        assertEquals(7, read(epoch))
        assertEquals(2L, host.readStats.snapshot().reviewsRead)
        minutes(4)
        assertEquals(7, host.reviewFacesHeld())
        minutes(2)
        assertEquals(0, host.reviewFacesHeld())
        assertEquals(2L, host.readStats.snapshot().reviewsLetGo)
    }

    @Test fun aPageThatStillShowsItGoesOnAsItWas() {
        val epoch = library(7)
        time.backgroundScope.launch { host.letGoOfUnusedReview() }
        val shown = host.reviewState(epoch)!!
        minutes(30)
        assertEquals("the host holds none", 0, host.reviewFacesHeld())
        System.gc()
        assertSame("the page's own", shown, host.liveReview(epoch))
        assertSame("also for the next page", shown, host.reviewState(epoch))
        assertEquals("nothing read again", 1L, host.readStats.snapshot().reviewsRead)
        // What is answered on that page is stored.
        val group = shown.clusters.unknownClusters.first().id
        val answer = host.reviewWithResult(PeopleClusterReviewCommand(shown,
            PeopleReviewAction.NameCluster(group, PersonKey("someone"), "Someone")))
        assertTrue("$answer", answer is PeopleReviewOutcome.Accepted)
        assertEquals("Someone", host.liveReview(epoch)!!.names[PersonKey("someone")])
        minutes(6)
        assertEquals("and goes as well", 0, host.reviewFacesHeld())
    }

    @Test fun peopleOffLeavesNothingToFind() {
        val epoch = library(3)
        time.backgroundScope.launch { host.letGoOfUnusedReview() }
        val shown = host.reviewState(epoch)!!
        minutes(6)
        assertSame(shown, host.liveReview(epoch))
        host.revoke()
        assertNull(host.liveReview(epoch))
    }

    @Test fun theAppLetsGoOfIt() {
        clock = { compose.mainClock.currentTime }
        val epoch = library(5)
        var open by mutableStateOf(true)
        compose.setContent { if (open) rememberPeopleDiscovery(host, "gallery-1", emptyList()) }
        assertEquals(5, read(epoch))
        compose.mainClock.advanceTimeBy(4 * 60_000L)
        assertEquals(5, host.reviewFacesHeld())
        compose.mainClock.advanceTimeBy(2 * 60_000L)
        assertEquals(0, host.reviewFacesHeld())
        assertTrue("out of memory", collected(epoch))
        // A page that is still there would read on while its library closes.
        compose.runOnIdle { open = false }
        compose.waitForIdle()
    }

    /** The page of unknown faces keeps what it showed for when it opens again; that held the whole review. */
    @Test fun theClosedPageOfUnknownFacesHoldsNoReview() {
        val epoch = library(5)
        val display = ReviewDisplay { true }
        fun show() {
            val page = host.reviewPage("gallery-1")!!
            display.page = page.queue to page.clusters
        }
        show()
        assertNotNull("the host still has it", display.page?.second)
        time.backgroundScope.launch { host.letGoOfUnusedReview() }
        minutes(6)
        assertTrue("out of memory", collected(epoch))
        assertNull(display.page)
    }
}
