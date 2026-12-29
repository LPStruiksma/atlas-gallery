package nl.atlas.gallery

import android.app.Application
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * #2350: the main thread tells People which photos are hidden, for every library it publishes.
 * All three recorded "not responding" exits of 0.40 to 0.41 waited there for a People read of
 * 12 to 15 seconds. The reads here are held open for as long as the test wants. Invented faces only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeopleHiddenWaitTest {
    /** The host method to stop in, while it holds what it holds during its read; null stops nowhere. */
    @Volatile private var stopIn: String? = null
    /** [currentHome] looks at the clock right before its read; the review state only at the permission. */
    private val currentHome = "currentHome"
    private val currentReview = "currentReview"
    private val reading = CountDownLatch(1)
    private val go = CountDownLatch(1)

    private fun stopHere(method: String) {
        if (stopIn != method || Throwable().stackTrace.none { it.methodName == method }) return
        stopIn = null
        reading.countDown()
        check(go.await(60, TimeUnit.SECONDS))
    }

    private val store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { stopHere(currentReview); true },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = object : PeopleOptInMemory {
            private var optIn: PeopleOptIn? = null
            private var published: PublishedFaceScope? = null
            override fun load() = optIn
            override fun save(value: PeopleOptIn?) { optIn = value }
            override fun loadVisual() = false
            override fun saveVisual(enabled: Boolean) = Unit
            override fun loadPublished() = published
            override fun savePublished(value: PublishedFaceScope?) { published = value }
            override fun loadPublishedVisual(): PublishedVisualScope? = null
            override fun savePublishedVisual(value: PublishedVisualScope?) = Unit
        },
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        clockElapsedMs = { stopHere(currentHome); System.nanoTime() / 1_000_000 },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })

    @After fun cleanup() {
        go.countDown()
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

    private fun hidden(vararg ids: Long) = hiddenFaceMediaKeys(ids.map { "external_primary/$it" }.toSet())

    /** Three photos of one invented person, named Ada. */
    private fun ada(): String {
        host.start("gallery-1", (1L..3L).map(::photo))
        val epoch = requireNotNull(store.activeEpoch())
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f }), SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        val review = checkNotNull(host.reviewState(epoch))
        assertTrue(host.review(PeopleClusterReviewCommand(review, PeopleReviewAction.NameCluster(
            review.clusters.unknownClusters.single().id, PersonKey("synthetic-ada"), "Ada"))))
        return epoch
    }

    /** What the screen shows while [current] is the newest hidden set. */
    private fun shown(status: PeopleDiscoveryStatus, current: Any) = status.gatedForHidden(current).people?.people?.values

    /** Runs [act] as the main thread would, while [method] is in the middle of [read]. */
    private fun <T> during(method: String, read: () -> T, act: () -> Unit): T {
        stopIn = method
        var result: T? = null
        val reader = thread(name = "synthetic-people-read") { result = read() }
        assertTrue("$method was not reached", reading.await(30, TimeUnit.SECONDS))
        val main = thread(name = "synthetic-main") { act() }
        main.join(10_000)
        val waited = main.isAlive
        assertTrue("the read is still going on", reader.isAlive)
        go.countDown()
        reader.join(30_000)
        main.join(30_000)
        assertFalse("the main thread waited for $method", waited)
        return checkNotNull(result)
    }

    @Test fun aPhotoHiddenDuringTheHomeReadNeedsNoWaitAndNeverShows() {
        val epoch = ada()
        val first = Any()
        host.setHiddenMedia(hidden(), first)
        assertEquals(3, shown(host.status("gallery-1"), first)!!.single().mediaCount)

        // The next library is published: its home is being read, and then photo 1 is hidden.
        val second = Any()
        host.setHiddenMedia(hidden(), second)
        val third = Any()
        val signalled = host.changes.value
        val late = during(currentHome, { host.status("gallery-1") }) {
            host.setHiddenMedia(hidden(1L), third)
            assertNull("the old home is not served", host.liveHomePeople(epoch))
        }
        assertNotEquals("the screen is told to read again", signalled, host.changes.value)
        assertNull("a home read under the old set does not count as the new one", shown(late, third))
        assertNull(host.liveHomePeople(epoch))
        assertNull(host.liveHomePeopleForHidden(epoch, third))
        assertNull(host.liveHomePeopleForHidden(epoch, second))

        val ada = shown(host.status("gallery-1"), third)!!.single()
        assertEquals("Ada", ada.name)
        assertEquals("without the hidden photo", 2, ada.mediaCount)
        assertNotNull(host.liveHomePeopleForHidden(epoch, third))
    }

    @Test fun aLibraryPublishedDuringTheReviewReadNeedsNoWait() {
        val epoch = ada()
        val next = Any()
        val review = during(currentReview, { host.reviewState(epoch) }) { host.setHiddenMedia(hidden(2L), next) }
        assertEquals(listOf("Ada"), review!!.names.values.toList())
        assertEquals(2, shown(host.status("gallery-1"), next)!!.single().mediaCount)
    }

    /** Hidden photos that are not read yet: no home at all, never an unfiltered one. */
    @Test fun anUnknownHiddenSetShowsNoHomeAlsoWhenItComesDuringARead() {
        val epoch = ada()
        host.setHiddenMedia(hidden(), Any())
        val late = during(currentHome, { host.status("gallery-1") }) { host.setHiddenMedia(null, null) }
        assertNull(late.people)
        assertTrue("the page says restoring, not empty", late.peoplePending)
        assertNull(host.liveHomePeople(epoch))
        assertNull(host.status("gallery-1").people)
    }

    /** Told the same thing again: nothing is thrown away and nothing is read again. */
    @Test fun theSameHiddenSetKeepsTheHome() {
        val epoch = ada()
        val only = Any()
        host.setHiddenMedia(hidden(1L), only)
        val home = checkNotNull(host.status("gallery-1").people)
        val signalled = host.changes.value
        host.setHiddenMedia(hidden(1L), only)
        assertEquals(signalled, host.changes.value)
        assertTrue(home === host.liveHomePeople(epoch) && home === host.status("gallery-1").people)
    }
}
