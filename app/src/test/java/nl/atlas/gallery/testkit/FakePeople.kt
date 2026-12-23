package nl.atlas.gallery.testkit

import android.graphics.Bitmap
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeopleOptIn
import nl.atlas.gallery.PeopleOptInMemory
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleScanScheduling
import nl.atlas.gallery.PhotoPerson
import nl.atlas.gallery.PublishedFaceScope
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.BoundedFaceFrame
import nl.atlas.gallery.featureface.FaceEmbeddedDetection
import nl.atlas.gallery.featureface.FaceEmbeddingReservation
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceInferenceReservation
import nl.atlas.gallery.featureface.FacePixelBounds
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLog

/**
 * People for the real MainActivity in a JVM test: turned on, with full photo
 * access, and with nothing scanned until [name] says who is on which photo.
 * Goes between [FakeMediaLibrary] and the Activity. No model runs; the store,
 * the grouping and the host are the app's own. Synthetic people only.
 */
internal class FakePeople : ExternalResource() {
    private lateinit var store: FaceIndexStore
    private lateinit var host: PeopleDiscoveryHost

    /** The catalogue People serves now; another one after each library change it has followed. */
    val epoch: String? get() = store.activeEpoch()

    /**
     * True once People follows the library the app shows, and is done with it: it serves the new
     * catalogue a moment before it has finished, and what a test scans in between can be lost.
     */
    val ready: Boolean get() = epoch?.let(host::scopeCurrent) == true && publicationDone()

    private fun publicationDone(): Boolean {
        val log = ShadowLog.getLogsForTag("ATLAS_FACE").orEmpty().map { it.msg }
        val done = log.indexOfLast { it.startsWith("publication_done") && it.contains("published=true") }
        return done >= 0 && done > log.indexOfLast {
            it.startsWith("publication_ready") || it.startsWith("publication_carry") }
    }

    /** Scans everything: the photos at [positions] (0 is the newest) show [person], the others nobody. */
    fun name(person: String, positions: Set<Int>) {
        val epoch = checkNotNull(epoch) { "People has no catalogue yet" }
        var position = 0
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            val shown = if (position++ in positions) 1 else 0
            check(store.completeEmbeddings(lease, List(shown) { IndexedFaceBox(0.2f, 0.2f, 0.8f, 0.8f) },
                List(shown) { FACE.copyOf() },
                SFaceModel.EMBEDDER_VERSION)) { "People moved on from $epoch to ${this.epoch}; ${appLog()}" }
        }
        check(store.materializeClusters(epoch))
        val group = checkNotNull(store.peopleReview(epoch)).clusters.unknownClusters.single()
        check(group.members.size == positions.size) { "${group.members.size} faces for ${positions.size} photos" }
        val anchor = group.id.anchor.localHex
        check(host.nameUnknownCluster(PhotoPerson.Unnamed(epoch, anchor, anchor), person))
    }

    /**
     * Search by face is ready, and finds the person of [name] on whichever photo is picked for it.
     * The app loads its face model with the first step of a scan; this opens one and scans nothing.
     */
    fun readyForFaceSearch() {
        checkNotNull(PeopleScanWorkRuntime.acquire(RuntimeEnvironment.getApplication())) { "no scan can start" }.close()
    }

    private val asked = AtomicInteger()
    @Volatile private var held: CountDownLatch? = null

    /**
     * People as slow as over a large library: from now on its background work
     * stands still, until [follow]. [reached] turns true once the app has asked it
     * for something meanwhile, such as following a new library.
     */
    fun hold() {
        asked.set(0)
        held = CountDownLatch(1)
    }
    val reached: Boolean get() = asked.get() > 0
    fun follow() {
        held?.countDown()
        held = null
    }

    /** The host asks this at every step, on its own threads; the main thread is never kept waiting. */
    private fun granted(): Boolean {
        val wait = held
        if (wait != null && Looper.myLooper() != Looper.getMainLooper()) {
            asked.incrementAndGet()
            wait.await(30, TimeUnit.SECONDS)
        }
        return true
    }

    override fun before() {
        PeopleScanWorkRuntime.clear()
        store = FaceIndexStore(RuntimeEnvironment.getApplication())
        host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = ::granted,
            photoGrantToken = { "synthetic-full-grant" },
            optInMemory = Memory(),
            inferenceFactory = { SameFaceEverywhere },
            readerFor = {
                FaceFrameReader { _, _ -> AndroidBitmapFaceFrame(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)) }
            },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            })
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    override fun after() {
        follow()
        PeopleDiscoveryHost.replaceAppForTest(null)
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    /** In place of the face model: one face on every picture, always the same one. */
    private object SameFaceEverywhere : OnDeviceFaceLocator {
        override fun locate(frame: BoundedFaceFrame) = listOf(FacePixelBounds(20, 20, 80, 80))
        override fun tryReserve(): FaceInferenceReservation = object : FaceEmbeddingReservation {
            override val detectorVersion = YuNetModel.DETECTOR_VERSION
            override val embedderVersion = SFaceModel.EMBEDDER_VERSION
            override fun locate(frame: BoundedFaceFrame) = this@SameFaceEverywhere.locate(frame)
            override fun detectAndEmbed(frame: BoundedFaceFrame) =
                locate(frame).map { FaceEmbeddedDetection(it, FACE.copyOf()) }
            override fun close() = Unit
        }
    }

    /** People was turned on before the app started. */
    private class Memory : PeopleOptInMemory {
        private var optIn: PeopleOptIn? = PeopleOptIn(paused = false)
        private var published: PublishedFaceScope? = null
        override fun load() = optIn
        override fun save(value: PeopleOptIn?) { optIn = value }
        override fun loadPublished() = published
        override fun savePublished(value: PublishedFaceScope?) { published = value }
    }

    private companion object {
        val FACE = FloatArray(SFaceModel.DIMENSION) { axis -> if (axis == 0) 1f else 0f }
    }
}
