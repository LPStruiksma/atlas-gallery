package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTypeClassifierTest {
    private val now = 2_000_000_000_000L

    private fun record(
        id: Long = 1L,
        name: String = "IMG_1.jpg",
        path: String = "DCIM/Camera/",
        size: Long = 1L,
        taken: Long = 0L,
        video: Boolean = false,
        width: Int = 0,
        height: Int = 0,
        source: MediaDateSource = MediaDateSource.UNKNOWN
    ) = MediaRecord(
        id = id,
        uri = "content://media/external/${if (video) "video" else "images"}/media/$id",
        name = name,
        relativePath = path,
        sizeBytes = size,
        takenAtMillis = taken,
        isVideo = video,
        widthPixels = width,
        heightPixels = height,
        dateSource = source
    )

    @Test fun `classifies metadata-backed utility types`() {
        assertEquals(
            setOf(UtilityType.SCREENSHOT),
            MediaTypeClassifier.classify(record(path = "Pictures/Screenshots/"), now)
        )
        assertTrue(UtilityType.VIDEO in MediaTypeClassifier.classify(record(video = true), now))
        assertTrue(UtilityType.PANORAMA in MediaTypeClassifier.classify(
            record(width = 2500, height = 1000), now))
        assertTrue(UtilityType.PANORAMA in MediaTypeClassifier.classify(
            record(name = "PANO_20261213.jpg"), now))
        assertTrue(UtilityType.RECENTLY_ADDED in MediaTypeClassifier.classify(
            record(taken = now - 30L * 24L * 60L * 60L * 1000L,
                source = MediaDateSource.ADDED), now))
        assertTrue(UtilityType.LARGE_FILE in MediaTypeClassifier.classify(
            record(size = 100L * 1024L * 1024L), now))
    }

    @Test fun `screenshot named video is not a screenshot`() {
        val types = MediaTypeClassifier.classify(
            record(name = "Screenshot_1.mp4", path = "Pictures/Screenshots/", video = true), now)
        assertFalse(UtilityType.SCREENSHOT in types)
        assertTrue(UtilityType.VIDEO in types)
    }

    @Test fun `wide non panorama photo below ratio threshold is excluded`() {
        assertFalse(UtilityType.PANORAMA in MediaTypeClassifier.classify(
            record(width = 2499, height = 1000), now))
    }

    @Test fun `record without EXIF does not infer selfie or slow motion from its name`() {
        val types = MediaTypeClassifier.classify(
            record(name = "front_camera_selfie_slowmo_240fps.jpg"), now)
        assertFalse(UtilityType.SELFIE in types)
        assertFalse(UtilityType.SLOW_MOTION in types)
    }

    @Test fun `front camera EXIF classifies a selfie`() {
        val types = MediaTypeClassifier.classify(
            record(), now, frontCameraExif = true)
        assertTrue(UtilityType.SELFIE in types)
    }

    @Test fun `high capture frame rate classifies a slow motion video`() {
        val types = MediaTypeClassifier.classify(
            record(video = true), now, captureFps = 120.0)
        assertTrue(UtilityType.SLOW_MOTION in types)
    }

    @Test fun `slow motion requires a video at or above 120 fps`() {
        assertFalse(UtilityType.SLOW_MOTION in MediaTypeClassifier.classify(
            record(video = true), now, captureFps = 119.99))
        assertFalse(UtilityType.SLOW_MOTION in MediaTypeClassifier.classify(
            record(video = false), now, captureFps = 240.0))
    }

    @Test fun `recent taken record uses its independent added timestamp`() {
        val types = MediaTypeClassifier.classify(
            record(taken = now - 365L * 24L * 60L * 60L * 1000L,
                source = MediaDateSource.TAKEN),
            now,
            addedAtMillis = now - 1L * 24L * 60L * 60L * 1000L
        )
        assertTrue(UtilityType.RECENTLY_ADDED in types)
    }

    @Test fun `record added 31 days ago is not recently added`() {
        val types = MediaTypeClassifier.classify(
            record(source = MediaDateSource.TAKEN),
            now,
            addedAtMillis = now - 31L * 24L * 60L * 60L * 1000L
        )
        assertFalse(UtilityType.RECENTLY_ADDED in types)
    }

    @Test fun `large files are size ordered with stable key ties and bounded`() {
        val records = listOf(
            record(id = 3, size = 10), record(id = 2, size = 20),
            record(id = 1, size = 20)
        )
        assertEquals(listOf(1L, 2L), MediaTypeClassifier.largeFiles(records, 2).map { it.id })
        assertEquals(emptyList<MediaRecord>(), MediaTypeClassifier.largeFiles(emptyList()))
        assertEquals(emptyList<MediaRecord>(), MediaTypeClassifier.largeFiles(records, 0))
    }
}
