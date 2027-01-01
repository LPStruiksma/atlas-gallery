package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.util.Collections
import java.util.Random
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
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment

/**
 * The real people host and store over invented photos: two people who look alike, 24 photos of the
 * one and 16 of the other, enough alike to be asked about. Only [CLEAR] is in focus.
 */
internal class LookAlikeLibrary {
    /** The photos a face was cut from, in order. */
    val cut = Collections.synchronizedList(ArrayList<Long>())
    val store = FaceIndexStore(RuntimeEnvironment.getApplication())
    val host = PeopleDiscoveryHost(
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
    lateinit var epoch: String
        private set

    /** One painted person in every photo, out of focus where the photo is not a clear one. */
    private fun painted(photo: Long): Bitmap {
        val sharp = portraitBitmap(NativeFaceObservationId("%032x".format(photo))).asAndroidBitmap()
        return if (photo in CLEAR) sharp else Bitmap.createScaledBitmap(
            Bitmap.createScaledBitmap(sharp, 9, 9, true), sharp.width, sharp.height, true)
    }

    fun groups(): List<UnknownFaceCluster> = checkNotNull(host.reviewState(epoch)).clusters.unknownClusters
    fun photo(face: NativeFaceObservationId): Long =
        checkNotNull(store.faceLocation(epoch, face.localHex)).media.key.let { key ->
            PHOTOS.single { key in keys(it) }
        }
    fun keys(photo: Long): Set<String> =
        FaceMediaSourceKey.canonicalKeysForMediaStoreRow("external_primary", photo).toSet()

    fun publish() {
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

    fun close() {
        awaitStoreReaders()
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    companion object {
        val PHOTOS = 1L..40L
        /** Four of each. */
        val CLEAR = setOf(3L, 9L, 14L, 22L, 26L, 31L, 35L, 40L)
    }
}
