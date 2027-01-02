package nl.atlas.gallery

import android.app.Application
import android.graphics.Bitmap
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.personPageFacts
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #2193: an open person page while the library changes. A restage commits its
 * new epoch in the store before the host swaps to it. The host asks the photo
 * grant at every step of a publication, so the probe below reads exactly what
 * the page reads at each of them, that moment included. Synthetic rows only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PersonPageRestageGapTest {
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
    private var probe: (() -> Unit)? = null
    private var granted = true
    /** Runs while a scan step groups the faces it found. */
    private var whileGrouping: () -> Unit = {}
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = {
            val read = probe
            probe = null
            try { read?.invoke() } finally { probe = read }
            granted
        },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = memory,
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ ->
            AndroidBitmapFaceFrame(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888))
        } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        publishClusters = { epoch, drained -> whileGrouping(); store.publishClustersIfDue(epoch, drained) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })

    @After fun cleanup() {
        probe = null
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

    private val ada = (1L..3L).map(::photo)

    /** People on, three photos of one synthetic face, scanned and grouped. */
    private fun seed(): String {
        host.start("gallery-1", ada)
        val epoch = requireNotNull(store.activeEpoch())
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f }),
                SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        return epoch
    }

    /** As [seed], and the person has a name, which is returned. */
    private fun seedNamed(): PersonKey {
        val review = requireNotNull(host.reviewState(seed()))
        val group = review.clusters.unknownClusters.single()
        assertEquals(3, group.members.size)
        val person = PersonKey("native-" + group.id.anchor.localHex)
        assertTrue(host.review(PeopleClusterReviewCommand(review,
            PeopleReviewAction.NameCluster(group.id, person, "Ada"))))
        return person
    }

    /** One library change; [read] runs at every grant check from the store commit to the host's swap. */
    private fun inTheGap(read: (oldEpoch: String) -> Unit): Int {
        val old = requireNotNull(store.activeEpoch())
        var hits = 0
        probe = {
            if (store.activeEpoch() != old && host.scopeCurrent(old)) { hits++; read(old) }
        }
        try { host.onGalleryPublication("gallery-2") { ada + photo(9) } } finally { probe = null }
        assertNotEquals("the change restaged People", old, store.activeEpoch())
        assertTrue("the probe never saw the new epoch committed before the swap", hits > 0)
        return hits
    }

    @Test fun thePersonsPhotosNeverReadAsNoneWhileTheLibraryChanges() {
        val person = seedNamed()
        val faces = requireNotNull(personPageFacts(
            host.reviewState(store.activeEpoch()!!), PersonPageTarget.Named(person))).faces
        val uris = ada.map { it.uri }.toSet()
        val pages = ArrayList<Set<String>?>()
        val albums = ArrayList<Set<String>?>()
        inTheGap {
            pages += host.personPageFaces("gallery-2", faces)?.keys
            albums += host.personAlbumUris("gallery-2", person)
        }
        assertEquals("page photos", setOf<Set<String>?>(uris), pages.toSet())
        assertEquals("album photos", setOf<Set<String>?>(uris), albums.toSet())
        assertEquals(uris, host.personPageFaces("gallery-2", faces)?.keys)
        assertEquals(uris, host.personAlbumUris("gallery-2", person))
    }

    /**
     * The row "New faces to name" stands above the people. Without its count in this moment it went away
     * and came back with every library change, and the people moved up and down.
     */
    @Test fun theFacesToNameStayWhileTheLibraryChanges() {
        seed()
        var shown = shownPeopleStatus(host, null, host.status("gallery-1"), "gallery-1")
        val before = requireNotNull(shown).run { ui.unknownObservations to actions.mayOpenReview }
        assertEquals("three faces wait for a name", 3 to true, before)
        val seen = ArrayList<String>()
        val rows = ArrayList<Pair<Int, Boolean>>()
        inTheGap {
            val read = host.status("gallery-2")
            shown = shownPeopleStatus(host, shown, read, "gallery-2")
            rows += requireNotNull(shown).run { ui.unknownObservations to actions.mayOpenReview }
            seen += "${read.ui.phase} eligible=${read.ui.eligible} faces=${read.ui.unknownObservations}"
        }
        assertEquals("faces to name, read as $seen", setOf(before), rows.toSet())
    }

    /** The new photo is scanned right after the change, before the page has read the new list once. */
    @Test fun theFacesToNameStayWhenANewPhotoIsScannedAtOnce() {
        seed()
        var shown = shownPeopleStatus(host, null, host.status("gallery-1"), "gallery-1")
        val before = requireNotNull(shown).run { ui.unknownObservations to actions.mayOpenReview }
        assertEquals("three faces wait for a name", 3 to true, before)
        host.onGalleryPublication("gallery-2") { ada + photo(9) }
        val seen = ArrayList<String>()
        val rows = ArrayList<Pair<Int, Boolean>>()
        fun look() {
            val read = host.status("gallery-2")
            shown = shownPeopleStatus(host, shown, read, "gallery-2")
            rows += requireNotNull(shown).run { ui.unknownObservations to actions.mayOpenReview }
            seen += "${read.ui.phase} eligible=${read.ui.eligible} faces=${read.ui.unknownObservations}"
        }
        whileGrouping = ::look
        runBlocking { runPeopleScanBatch(RuntimeEnvironment.getApplication()) { false } }
        look()
        assertEquals("the page read during the grouping: $seen", 2, seen.size)
        assertEquals("faces to name, read as $seen", setOf(before), rows.toSet())
    }

    @Test fun aPersonNamedJustBeforeTheLibraryChangesIsStillThere() {
        // Nothing reads the review between the naming and the change.
        val person = seedNamed()
        val target = PersonPageTarget.Named(person)
        val old = store.activeEpoch()!!
        inTheGap { epoch ->
            assertNotNull("the named person in the kept snapshot",
                personPageFacts(host.reviewState(epoch), target))
        }
        // The page may still ask for the replaced epoch right after the swap.
        host.reviewState(old)?.let { assertNotNull(personPageFacts(it, target)) }
        assertNotNull(personPageFacts(host.reviewState(store.activeEpoch()!!), target))
    }

    @Test fun lostPhotoAccessStillReadsNothing() {
        val person = seedNamed()
        granted = false
        assertNull(host.personAlbumUris("gallery-1", person))
        assertNull(host.personPageFaces("gallery-1", emptyList()))
        granted = true
        assertNull("another grant's page", host.personAlbumUris("gallery-0", person))
        store.invalidatePermissionScope()
        assertNull("a hidden catalogue is not an empty album",
            host.personAlbumUris("gallery-1", person))
    }
}
