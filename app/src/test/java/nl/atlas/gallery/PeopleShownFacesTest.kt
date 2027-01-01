package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.util.Collections
import java.util.Random
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaSourceKey
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.FaceMetric
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #170: the small samples of a group show its clear faces, on the real host and store. Two invented
 * people who look alike: 24 photos of the one, 16 of the other, of which only a few are clear.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PeopleShownFacesTest {
    @get:Rule val compose = createComposeRule()

    /** The photos a face was cut from, in order. */
    private val cut = Collections.synchronizedList(ArrayList<Long>())
    private val store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { true },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = object : PeopleOptInMemory {
            private var optIn: PeopleOptIn? = null
            private var published: PublishedFaceScope? = null
            override fun load() = optIn
            override fun save(value: PeopleOptIn?) { optIn = value }
            override fun loadPublished() = published
            override fun savePublished(value: PublishedFaceScope?) { published = value }
        },
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        },
        faceCropDecoder = FaceCropDecoder { uri, _ ->
            val photo = uri.substringAfterLast('/').toLong()
            cut += photo
            painted(photo)
        })
    private lateinit var epoch: String
    private var shown by mutableStateOf(true)

    @After fun cleanup() {
        shown = false
        compose.waitForIdle()
        awaitStoreReaders()
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun samePersonShowsTheClearFacesOfBothSides() {
        library()
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                if (shown) SamePersonQueueRoute(host, PeopleHomeSummary(epoch, "synthetic", emptyMap(), emptyList())) {}
            }
        }
        compose.waitUntil("eight faces", 20_000) {
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag("atlas-person-face"), useUnmergedTree = true).fetchSemanticsNodes().size == 8
        }
        val file = File(JVM_SCREENSHOT_DIR, "170-same-person-clear-faces-dark.png")
        captureScreenRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.length() > 0)
        // No other face was read, so none was on screen before these.
        assertEquals(CLEAR, cut.toSet())
        // The name dialog shows the same ones.
        compose.onNode(hasTestTag("atlas-same-queue-other-name")).performClick()
        compose.waitUntil("two faces in the dialog", 20_000) {
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag("atlas-same-queue-name-source")).fetchSemanticsNodes().size == 2
        }
        assertEquals(CLEAR, cut.toSet())
    }

    @Test fun oneGroupKeepsItsFaceAndNeverShowsAHiddenPhoto() {
        library()
        val anchor = groups().first().id.anchor
        val first = host.shownFaces.group(epoch, anchor)
        assertTrue(photo(first) in CLEAR)
        assertEquals(first, host.shownFaces.group(epoch, anchor))
        assertEquals(first, host.shownFaces.groupReady(anchor))

        host.setHiddenMedia(keys(photo(first)), "one hidden")
        val next = host.shownFaces.group(epoch, anchor)
        assertNotEquals(first, next)
        assertTrue(photo(next) in CLEAR)
        // Which photos are hidden is not known yet: only the face People home itself vouches for.
        host.setHiddenMedia(null, "not read")
        assertEquals(anchor, host.shownFaces.group(epoch, anchor))
    }

    @Test fun aFaceThatIsNoFaceIsNotShown() {
        library()
        val group = groups().first()
        val first = host.shownFaces.group(epoch, group.id.anchor)
        assertTrue(store.reviewObservation(epoch, first.localHex, "NOT_A_FACE"))
        host.shownFaces.clear()
        assertNotEquals(first, host.shownFaces.group(epoch, group.id.anchor))
        // It is still one of the faces of the group, at the end.
        val all = host.shownFaces.all(epoch, group.members)
        assertEquals(group.members.toSet(), all.toSet())
        assertEquals(group.members.size, all.size)
        assertEquals(first, all.last())
    }

    @Test fun withoutTheCurrentCatalogueTheOrderStays() {
        library()
        val group = groups().first()
        assertEquals(group.members, host.shownFaces.all("another-epoch", group.members))
        assertEquals(4, host.shownFaces.choose("another-epoch", group.members, 4).distinct().size)
        // An answer about another catalogue is not kept.
        assertEquals(null, host.shownFaces.ready(group.members, 4))
        assertNotNull(host.shownFaces.choose(epoch, group.members, 4))
        assertNotNull(host.shownFaces.ready(group.members, 4))
    }

    /** One painted person in every photo, out of focus where the photo is not a clear one. */
    private fun painted(photo: Long): Bitmap {
        val sharp = portraitBitmap(NativeFaceObservationId("%032x".format(photo))).asAndroidBitmap()
        return if (photo in CLEAR) sharp else Bitmap.createScaledBitmap(
            Bitmap.createScaledBitmap(sharp, 9, 9, true), sharp.width, sharp.height, true)
    }

    private fun groups(): List<UnknownFaceCluster> = checkNotNull(host.reviewState(epoch)).clusters.unknownClusters
    private fun photo(face: NativeFaceObservationId): Long =
        checkNotNull(store.faceLocation(epoch, face.localHex)).media.key.let { key ->
            PHOTOS.single { key in keys(it) }
        }
    private fun keys(photo: Long): Set<String> =
        FaceMediaSourceKey.canonicalKeysForMediaStoreRow("external_primary", photo).toSet()

    private fun library() {
        host.start("gallery-1", PHOTOS.map(::media))
        epoch = checkNotNull(store.activeEpoch())
        val (a, b) = lookAlikes()
        repeat(PHOTOS.count()) {
            val lease = checkNotNull(store.claim(epoch, 1_000))
            val photo = PHOTOS.single { lease.media.key in keys(it) }
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(if (photo <= 24) a else b), SFaceModel.EMBEDDER_VERSION,
                qualityScores = listOf(FaceQuality(if (photo in CLEAR) 0.9f else 0.3f, belowSizeFloor = false))))
        }
        assertTrue(store.materializeClusters(epoch))
        assertEquals(listOf(24, 16), groups().map { it.members.size })
    }

    private fun media(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id",
        volumeName = "external_primary", isVideo = false, id = id,
        providerVersion = "synthetic-provider", generationModified = 10 + id,
        sizeBytes = 1_000L + id, modifiedAtSeconds = 1_700_000_000L + id, editorRevision = 0L,
        widthPixels = 480, heightPixels = 480, orientationDegrees = 0)

    /** Two invented faces enough alike to be asked about, not enough to be one group. */
    private fun lookAlikes(): Pair<FloatArray, FloatArray> {
        fun score(a: FloatArray, b: FloatArray): Double {
            val one = FaceMetric.SFACE.apply(a)
            val two = FaceMetric.SFACE.apply(b)
            return one.vector.indices.sumOf { one.vector[it].toDouble() * two.vector[it] } - (one.crowd + two.crowd) / 2.0
        }
        fun unit(raw: FloatArray): FloatArray {
            val length = kotlin.math.sqrt(raw.sumOf { it.toDouble() * it }).toFloat()
            return FloatArray(raw.size) { raw[it] / length }
        }
        val random = Random(171)
        repeat(4_000) {
            val raw = FloatArray(SFaceModel.DIMENSION) { random.nextFloat() * 2f - 1f }
            val a = unit(raw)
            val b = unit(FloatArray(raw.size) { raw[it] * 0.45f + (random.nextFloat() * 2f - 1f) * 0.9f })
            if (score(a, b) in 0.315..0.335) return a to b
        }
        error("no two faces in the range that is asked about")
    }

    private companion object {
        val PHOTOS = 1L..40L
        /** Four of each. */
        val CLEAR = setOf(3L, 9L, 14L, 22L, 26L, 31L, 35L, 40L)
    }
}
