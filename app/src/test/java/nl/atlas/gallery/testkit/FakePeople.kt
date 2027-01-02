package nl.atlas.gallery.testkit

import android.graphics.Bitmap
import android.os.Looper
import android.provider.MediaStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import nl.atlas.gallery.FaceCropDecoder
import nl.atlas.gallery.KeptReview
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
import nl.atlas.gallery.featureface.FaceMediaSourceKey
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeople.groups.PersonGroupFileStore
import nl.atlas.gallery.featurepeople.groups.PersonGroupHolder
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.StoredPeopleHome
import nl.atlas.gallery.featurestories.StoryChoicesFile
import nl.atlas.gallery.featurestories.StoryChoicesHolder
import nl.atlas.gallery.featurevisual.tags.store.VisualTagHook
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLog

/**
 * People for the real MainActivity in a JVM test: turned on, with full photo
 * access, and with nothing scanned until [name] says who is on which photo.
 * Goes between [FakeMediaLibrary] and the Activity. No model runs; the store,
 * the grouping and the host are the app's own. Synthetic people only.
 */
internal class FakePeople(
    /** Things in photos are found too, with these tags (STORY-3). */
    private val tags: VisualTagHook? = null
) : ExternalResource() {
    /** One face on a photo: whose it is, where, and how good the picture of it is. */
    class FakeFace(val identity: Int, val box: IndexedFaceBox = IndexedFaceBox(0.2f, 0.2f, 0.8f, 0.8f),
                   val quality: FaceQuality? = null,
                   /**
                    * Somebody this face looks like enough to ask "Same person?", and not enough to be joined.
                    * What the store makes of the numbers differs per identity; those from 64 up are right for it.
                    */
                   val alike: Int? = null) {
        fun vector() = FloatArray(SFaceModel.DIMENSION) { axis ->
            when (axis) { identity -> if (alike == null) 1f else 0.957f; alike -> 0.29f; else -> 0f }
        }
    }

    private lateinit var store: FaceIndexStore
    lateinit var host: PeopleDiscoveryHost
        private set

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

    /**
     * [ready], with a library of this many photos. A scan the test before this one left running can
     * still hand its photos to the new People, just before this test's own.
     */
    fun follows(photos: Int): Boolean = ready && publications().last { it.contains("published=true") }.contains(" items=$photos ")

    /** What the app wrote each time it handed People a library, oldest first. */
    fun publications(): List<String> = ShadowLog.getLogsForTag("ATLAS_FACE").orEmpty().map { it.msg }
        .filter { it.startsWith("publication_done") }

    /** The photos scanned so far, the newest of each scan first. */
    private val scanned = ArrayList<String>()

    /** The key and the revision People knows each scanned photo by, by its MediaStore id. */
    private val revisions = HashMap<String, String>()
    fun keyAndRevision(id: Long): Pair<String, String> =
        FaceMediaSourceKey.canonicalKeysForMediaStoreRow(MediaStore.VOLUME_EXTERNAL_PRIMARY, id)
            .firstNotNullOf { key -> revisions[key]?.let { key to it } }

    /** Scans everything: the photos at [positions] (0 is the newest) show [person], the others nobody. */
    fun name(person: String, positions: Set<Int>) {
        scan { if (it in positions) 0 else null }
        val epoch = checkNotNull(epoch)
        val group = checkNotNull(store.peopleReview(epoch)).clusters.unknownClusters.single()
        check(group.members.size == positions.size) { "${group.members.size} faces for ${positions.size} photos" }
        val anchor = group.id.anchor.localHex
        check(host.nameUnknownCluster(PhotoPerson.Unnamed(epoch, anchor, anchor), person))
    }

    /**
     * Scans what People has not read yet: the photos at [positions] of those (0 is the newest) show
     * the one person of this test, the others nobody. The app hears of it, as after a real scan.
     */
    fun scan(positions: Set<Int>) {
        val before = scanned.size
        scan { if (it in positions) 0 else null }
        check(scanned.size > before) { "People has nothing new to scan" }
        host.resume()
    }

    /** Scans what People has not read yet and groups it: [identityOf] a position (0 is the newest) is who is on it. [alike]: see [FakeFace]. */
    fun scan(alike: Map<Int, Int> = emptyMap(), identityOf: (Int) -> Int?) {
        var position = 0
        scanKeys { listOfNotNull(identityOf(position++)?.let { FakeFace(it, alike = alike[it]) }) }
    }

    /** Scans what is not scanned yet: who is on the photos with these MediaStore ids, and where. */
    fun scanPhotos(faces: Map<Long, List<FakeFace>>) {
        val byKey = faces.flatMap { (id, shown) ->
            FaceMediaSourceKey.canonicalKeysForMediaStoreRow(MediaStore.VOLUME_EXTERNAL_PRIMARY, id).map { it to shown }
        }.toMap()
        val before = scanned.size
        scanKeys { byKey[it].orEmpty() }
        val now = scanned.drop(before).toSet()
        check(byKey.keys.any { it in now }) { "People does not have the photos ${faces.keys} yet" }
    }

    private fun scanKeys(facesOf: (String) -> List<FakeFace>) {
        val epoch = checkNotNull(epoch) { "People has no catalogue yet" }
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            scanned += lease.media.key
            revisions[lease.media.key] = lease.media.revision
            val shown = facesOf(lease.media.key)
            check(store.completeEmbeddings(lease, shown.map { it.box },
                shown.map { it.vector() },
                SFaceModel.EMBEDDER_VERSION, qualityScores = shown.map { it.quality })) {
                "${lease.media.key} refused; ${following(epoch)}"
            }
        }
        check(store.materializeClusters(epoch)) { "no groups; ${following(epoch)}" }
    }

    /**
     * Search by face is ready, and finds the person of [name] on whichever photo is picked for it.
     * The app loads its face model with the first step of a scan; this opens one and scans nothing.
     */
    fun readyForFaceSearch() {
        checkNotNull(PeopleScanWorkRuntime.acquire(RuntimeEnvironment.getApplication())) { "no scan can start" }.close()
    }

    /** Names the group nobody has named yet that has [faces] faces. */
    fun nameGroup(faces: Int, person: String) {
        val epoch = checkNotNull(epoch)
        val anchor = unknown().single { it.members.size == faces }.id.anchor.localHex
        check(host.nameUnknownCluster(PhotoPerson.Unnamed(epoch, anchor, anchor), person))
    }

    /** Ignores somebody on another way than the page that is open, or no longer. */
    fun ignore(person: PersonKey, on: Boolean = true) = check(host.setPersonIgnored(person, on) == null) { "refused" }

    /** What the review knows now. */
    fun review(): PeopleClusterReviewState = checkNotNull(host.reviewState(checkNotNull(epoch)))

    /** The groups nobody has named, as the review knows them. */
    fun unknown(): List<UnknownFaceCluster> = checkNotNull(host.reviewState(checkNotNull(epoch))).clusters.unknownClusters

    /** What the People tab lists. */
    fun home(): StoredPeopleHome = checkNotNull(store.peopleHome(checkNotNull(epoch)))

    /** An edit made on any other way than the page that is open. */
    fun edit(action: PeopleReviewAction) = check(host.review(
        PeopleClusterReviewCommand(checkNotNull(host.reviewState(checkNotNull(epoch))), action))) { "refused: $action" }

    private fun following(scanned: String) = "scanned catalogue $scanned, People serves ${this.epoch}; its log:\n" +
        ShadowLog.getLogsForTag("ATLAS_FACE").orEmpty().joinToString("\n") { it.msg }

    /** The face on the photo that was scanned as number [photo] is taken out of the named person. */
    fun takeOut(photo: Int) {
        val state = checkNotNull(host.reviewState(checkNotNull(epoch))) { "People cannot be read" }
        val faces = state.clusters.reviews.confirmed.keys + state.clusters.matched.keys
        val media = checkNotNull(store.servedFaceMedia(state.permissionEpoch, faces.map { it.localHex }))
        val face = faces.single { media[it.localHex]?.key == scanned[photo] }
        check(host.review(PeopleClusterReviewCommand(state, PeopleReviewAction.UnassignFace(face))))
    }

    /** Cuts the faces out of the photos; null shows everybody as the neutral icon. */
    @Volatile var crops: FaceCropDecoder? = null

    /** False: People answers nobody, as while it is off or has lost photo access. */
    @Volatile var answers = true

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

    /**
     * The review as it is after a while in which nobody asked for it: no longer in memory, and read again
     * only once the answer of this is called. Everything else People knows is there at once.
     */
    fun letReviewGo(): () -> Unit {
        fun part(name: String) = PeopleDiscoveryHost::class.java.getDeclaredField(name).apply { isAccessible = true }.get(host)!!
        val gone = CountDownLatch(1)
        val read = CountDownLatch(1)
        kotlin.concurrent.thread(isDaemon = true) {
            synchronized(part("reviewLock")) {
                for (kept in listOf("keptLive", "keptServed")) (KeptReview::class.java.getDeclaredField("kept")
                    .apply { isAccessible = true }.get(part(kept)) as AtomicReference<*>).set(null)
                gone.countDown()
                read.await(30, TimeUnit.SECONDS)
            }
        }
        check(gone.await(30, TimeUnit.SECONDS)) { "the review is still in memory" }
        return read::countDown
    }

    /** The host asks this at every step, on its own threads; the main thread is never kept waiting. */
    private fun granted(): Boolean {
        val wait = held
        if (wait != null && Looper.myLooper() != Looper.getMainLooper()) {
            asked.incrementAndGet()
            wait.await(30, TimeUnit.SECONDS)
        }
        return answers
    }

    override fun before() {
        PeopleScanWorkRuntime.clear()
        store = FaceIndexStore(RuntimeEnvironment.getApplication())
        host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = ::granted,
            photoGrantToken = { "synthetic-full-grant" },
            optInMemory = Memory(visual = tags != null),
            visualTags = tags,
            inferenceFactory = { SameFaceEverywhere },
            readerFor = {
                FaceFrameReader { _, _ -> AndroidBitmapFaceFrame(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)) }
            },
            faceCropDecoder = { uri, box -> crops?.decode(uri, box) },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            personGroups = PersonGroupHolder(groupsFile()),
            storyChoices = StoryChoicesHolder(choicesFile()))
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    /** #1756: the app's own file of roles and associations. */
    fun groupsFile() = PersonGroupFileStore.inFilesDir(RuntimeEnvironment.getApplication().filesDir)

    /** #2555: the app's own file of what is left out of Stories. */
    fun choicesFile() = StoryChoicesFile.inFilesDir(RuntimeEnvironment.getApplication().filesDir)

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
    private class Memory(private val visual: Boolean) : PeopleOptInMemory {
        override fun loadVisual() = visual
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
