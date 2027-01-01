package nl.atlas.gallery.featuresearch.scene

import android.app.Application
import java.util.Locale
import kotlin.math.sqrt
import kotlin.random.Random
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleScanScheduling
import nl.atlas.gallery.featureface.FaceAuthorizedMediaDirectory
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneSearchResult
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.search.SceneObservedCounts
import nl.atlas.gallery.featurevisual.search.StoreVisualVectorSource
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorWrite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #2322: which photos a scene query may find, told by the gallery's own index instead of a key made
 * for every record. It has to answer exactly what the keys themselves would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AllowedScenesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val random = Random(2322)

    private fun record(id: Long, volume: String = "external_primary", video: Boolean = false) = MediaRecord(id,
        "content://media/$volume/${if (video) "video" else "images"}/media/$id", "synthetic-$id", "DCIM/Synthetic/",
        sizeBytes = 1_000L + id, takenAtMillis = 1_600_000_000_000L + id * 60_000L, isVideo = video,
        durationMillis = if (video) 4_000L else 0L, modifiedAtSeconds = 1_700_000_000L, volumeName = volume,
        providerVersion = "synthetic-provider", generationModified = id, widthPixels = 480, heightPixels = 360)

    private fun key(record: MediaRecord): FaceMediaKey? = record.toFaceVisibleMedia(0L).durableFaceKeyOrNull()
    private fun keyOf(record: MediaRecord): String? = key(record)?.canonicalMediaKey

    /** Photos, videos with the same ids, a second volume with the same ids again, and rows without a key. */
    private fun library(size: Int): List<MediaRecord> = (1L..size).flatMap { id ->
        listOfNotNull(record(id), record(id, video = true).takeIf { id % 7 == 0L },
            record(id, volume = "1234-5678").takeIf { id % 5 == 0L }, record(id, volume = "external").takeIf { id % 50 == 0L })
    }.shuffled(random)

    private fun directory(rows: List<MediaRecord>) = FaceAuthorizedMediaDirectory.build("epoch",
        MediaRecordFaceView(rows), { it }, { "epoch" }, { true })

    @Test fun answersWhatTheKeysThemselvesWould() {
        val library = library(1_000)
        val rows = checkNotNull(directory(library).galleryRows())
        val gone = (5_000L..5_200L).map(::record)
        val asked = (library + gone).mapNotNull(::keyOf) +
            listOf("", "photo-1", "atlas-face-media-v1:", "atlas-face-media-v1:" + "z".repeat(64),
                "atlas-face-media-v1:" + "A".repeat(64), "atlas-face-media-v1:" + "0".repeat(63))
        for (share in listOf(0.0, 0.01, 0.3, 1.0)) {
            val chosen = library.filter { random.nextDouble() < share } + gone.take(3)
            val expected = HashedAllowedScenes(chosen, {}, ::keyOf)
            val actual = IndexedAllowedScenes(chosen, rows, {}, ::keyOf)
            for (key in asked) {
                // A photo the index does not know cannot be told by it; no such row is ever shown either.
                val wanted = expected.record(key)?.takeUnless { it in gone }
                assertSame("$key at $share", wanted, actual.record(key))
                assertEquals("$key at $share", wanted != null, key in actual.keys)
            }
            assertEquals(expected.keys, actual.keys.iterator().asSequence().toSet())
        }
    }

    @Test fun aPhotoListedTwiceAnswersWithTheFirst() {
        val library = library(20)
        val again = library[3].copy(name = "listed again")
        val scenes = IndexedAllowedScenes(library + again, checkNotNull(directory(library).galleryRows()), {}, ::keyOf)
        assertSame(library[3], scenes.record(checkNotNull(keyOf(library[3]))))
    }

    @Test fun anIndexOverOtherRowsSaysThatItCannotTell() {
        val visible = library(20).map { it.toFaceVisibleMedia(0L) }
        assertNull(FaceAuthorizedMediaDirectory.build("epoch", visible, { it }, { "epoch" }, { true }).galleryRows())
    }

    @Test fun aSearchFindsTheSameScenesEitherWay() {
        VisualIndexStore(app).use { store ->
            val library = library(400)
            val rows = checkNotNull(directory(library).galleryRows())
            val media = library.mapNotNull(::key).map { VisualMedia(it.canonicalMediaKey, it.sourceRevision) }
            store.beginSnapshot("epoch")
            media.chunked(VisualIndexStore.MAX_BATCH).forEach { store.stageBatch("epoch", it) }
            store.commitSnapshot("epoch", MODEL, DIMENSION)
            for (chunk in media.shuffled(random).drop(50).chunked(256))
                assertTrue(store.completeBatch(store.claimAuthorized("epoch", MODEL, chunk, chunk.size)
                    .map { VisualVectorWrite(it, unit()) }, emptyList(), emptyList()))
            for (share in listOf(0.02, 0.5, 1.0)) {
                val chosen = library.filter { random.nextDouble() < share }
                val text = unit()
                val expected = search(store, text, HashedAllowedScenes(chosen, {}, ::keyOf))
                val actual = search(store, text, IndexedAllowedScenes(chosen, rows, {}, ::keyOf))
                assertTrue("$share", expected.hits.isNotEmpty())
                assertEquals(expected, actual)
            }
        }
    }

    private fun search(store: VisualIndexStore, text: FloatArray, scenes: AllowedScenes) =
        VisualQueryEngine(StoreVisualVectorSource(store, "epoch", MODEL), { emptySet() }).searchScene("man standing",
            Locale.ENGLISH, SceneTextEncoder { _, _ -> text }, observedCounts = { SceneObservedCounts() },
            allowedMediaKeys = scenes.keys) as SceneSearchResult.Ranked

    private fun unit(): FloatArray {
        val v = FloatArray(DIMENSION) { random.nextFloat() - 0.5f }
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(DIMENSION) { v[it] / n }
    }

    /** People hands its index out only for the library and the access it stands for. */
    @Test fun peopleAnswersOnlyForItsLiveLibrary() {
        val store = FaceIndexStore(app)
        var granted = true
        val host = PeopleDiscoveryHost(store = store, photoGrantCurrent = { granted },
            inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
            readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            })
        try {
            val library = library(30)
            host.start("gallery", MediaRecordFaceView(library))
            var grant: String? = "gallery"
            val port = host.faceSearchPort { grant }
            val epoch = checkNotNull(port.liveEpoch())
            val rows = port.galleryRows(epoch)
            assertNotNull(rows)
            for (record in library) keyOf(record)?.let { assertSame(record, rows!!.row(it)) }
            assertNull(port.galleryRows("another-epoch"))
            grant = "newer-gallery"
            assertNull(port.galleryRows(epoch))
            grant = "gallery"
            granted = false
            assertNull(port.galleryRows(epoch))
            assertFalse(port.scopeCurrent(epoch))
        } finally {
            PeopleScanWorkRuntime.clear()
            store.close()
        }
    }

    private companion object {
        val MODEL = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
        const val DIMENSION = 768
    }
}
