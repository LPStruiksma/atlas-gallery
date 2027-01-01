package nl.atlas.gallery

import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #2389: who keeps the packed copy that the review of People is read from, and when. Synthetic rows only. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReviewCopyKeptTest {
    @get:Rule val compose = createComposeRule()

    private val store = FaceIndexStore(RuntimeEnvironment.getApplication(), copyPartRows = 2)
    private var granted = true
    private var storage = true
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { granted },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = PeopleOptInMemory.NONE,
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = storage) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })

    @After fun cleanup() {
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

    /** The parts of the faces that are there. */
    private fun parts(): Int = store.writableDatabase.rawQuery("SELECT COUNT(*) FROM review_copy_face", null)
        .use { it.moveToFirst(); it.getInt(0) }

    @Test fun theReviewIsReadFromWhatTheHostKept() {
        val epoch = library(7)
        assertEquals(0, parts())
        runBlocking { host.keepReviewCopy() }
        assertEquals("rows 1 to 7, two in a part", 4, parts())
        assertEquals(7, host.reviewState(epoch)!!.clusters.faceCount)
        val read = host.readStats.snapshot()
        assertEquals(1L to 1L, read.reviewsRead to read.reviewsCopied)
        // Two photos came and one went: only what that one was in is made again.
        host.onGalleryPublication("gallery-2") { (2L..9L).map(::photo) }
        assertEquals("one part held the one that went", 3, parts())
        runBlocking { host.keepReviewCopy() }
        assertEquals(4, parts())
        assertEquals(6, host.reviewState(store.activeEpoch()!!)!!.clusters.faceCount)
        assertEquals(2L, host.readStats.snapshot().reviewsCopied)
    }

    @Test fun nothingIsKeptOfPhotosAtlasMayNotSeeOrWithoutRoom() {
        library(3)
        storage = false
        runBlocking { host.keepReviewCopy() }
        assertEquals("no room", 0, parts())
        storage = true
        granted = false
        runBlocking { host.keepReviewCopy() }
        assertEquals("no access", 0, parts())
    }

    @Test fun theAppKeepsItAWhileAfterItStarts() {
        library(5)
        compose.setContent { rememberPeopleDiscovery(host, "gallery-1", emptyList()) }
        compose.mainClock.advanceTimeBy(4_900)
        assertEquals("not beside the start", 0, parts())
        compose.mainClock.advanceTimeBy(200)
        compose.waitUntil(10_000) { parts() == 3 }
        // And when something changed.
        store.writableDatabase.execSQL("DELETE FROM review_copy_face")
        host.setForegroundVisible(true)
        host.pause()
        compose.mainClock.advanceTimeBy(5_100)
        compose.waitUntil(10_000) { parts() == 3 }
    }
}
