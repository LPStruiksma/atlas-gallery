package nl.atlas.gallery

import android.app.Application
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * PERF-PUB-2: a gallery publication whose inventory equals the served one
 * restages nothing; any add, delete or edit still restages, and a lost grant
 * still revokes. Synthetic rows only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeoplePublicationCostTest {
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
    private var granted = true
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { granted },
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

    private val library = (1L..40L).map(::photo)

    @Test fun anUnchangedInventoryUnderANewGrantKeepsTheCatalogueAndRestagesNothing() {
        host.start("gallery-1", library)
        val epoch = requireNotNull(store.activeEpoch())
        host.onGalleryPublication("gallery-2") { library.map { it.copy() } }
        assertEquals("no restage", epoch, store.activeEpoch())
        assertTrue("served under the new grant", host.serves("gallery-2"))
        assertFalse("the old grant no longer names the publication", host.serves("gallery-1"))
    }

    @Test fun anyDifferenceStillRestages() {
        host.start("gallery-1", library)
        val epoch = requireNotNull(store.activeEpoch())
        val changes = listOf(
            "add" to library + photo(99),
            "delete" to library.dropLast(1),
            "edit" to library.map { if (it.id == 5L) it.copy(editorRevision = 1L) else it })
        var grant = 1
        for ((name, inventory) in changes) {
            val before = requireNotNull(store.activeEpoch())
            host.onGalleryPublication("gallery-${++grant}") { inventory }
            assertNotEquals("$name restages", before, store.activeEpoch())
            assertTrue("$name is served", host.serves("gallery-$grant"))
            // Back to the base library for the next case.
            host.onGalleryPublication("gallery-${++grant}") { library }
        }
        assertNotEquals(epoch, store.activeEpoch())
    }

    @Test fun aLostGrantStillRevokes() {
        host.start("gallery-1", library)
        granted = false
        host.onGalleryPublication("gallery-2") { library }
        assertNull(store.activeEpoch())
        assertFalse(host.serves("gallery-2"))
    }
}
