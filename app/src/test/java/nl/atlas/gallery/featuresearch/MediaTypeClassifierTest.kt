package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MARK_FRONT_CAMERA
import nl.atlas.gallery.featuremedia.MARK_PANORAMA
import org.junit.Assert.assertEquals
import org.junit.Test

/** COLLECT-1 (#576): what belongs to a type, and above all what does not. */
class MediaTypeClassifierTest {
    private val now = 2_000_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    private fun record(
        name: String = "IMG_1.jpg", path: String = "DCIM/Camera/", size: Long = 1L, video: Boolean = false,
        width: Int = 0, height: Int = 0, taken: Long = 0L, source: MediaDateSource = MediaDateSource.UNKNOWN
    ) = MediaRecord(
        id = 1L, uri = "content://media/external/${if (video) "video" else "images"}/media/1",
        name = name, relativePath = path, sizeBytes = size, takenAtMillis = taken, isVideo = video,
        widthPixels = width, heightPixels = height, dateSource = source
    )

    private fun types(record: MediaRecord, added: Long? = null, fps: Long? = null, marks: Int? = null) =
        MediaTypeFacts(now, { added }, { fps }, { marks }).let { facts ->
            UtilityType.entries.filter { MediaTypeClassifier.isOfType(it, record, facts) }.toSet()
        }

    private fun assertTypes(why: String, found: Set<UtilityType>, vararg expected: UtilityType) =
        assertEquals(why, expected.toSet(), found)

    @Test fun theRowsHaveTheOrderOfTheDesign() = assertEquals(
        listOf("Videos", "Screenshots", "Recently added", "Selfies", "Panoramas", "Slow motion", "Large files"),
        UtilityType.entries.map { it.label })

    @Test fun nothingIsGuessedFromANameAFolderOrAShape() {
        assertTypes("the names say so", types(record(name = "selfie_front_camera_PANO_slowmo_240fps.jpg")))
        assertTypes("the folder says so", types(record(path = "DCIM/Selfies/Panorama/")))
        assertTypes("a panorama's name", types(record(name = "PANO_20261213_101010.jpg")))
        assertTypes("a panorama's shape", types(record(width = 12_000, height = 2_000)))
        assertTypes("a video called slow motion", types(record(name = "slowmo_240fps.mp4", video = true)), UtilityType.VIDEO)
        assertTypes("Atlas read the file: no marks", types(record(name = "PANO_1.jpg"), marks = 0))
    }

    @Test fun screenshots() {
        assertTypes("Android's folder", types(record(path = "Pictures/Screenshots/")), UtilityType.SCREENSHOT)
        assertTypes("Samsung's folder", types(record(path = "DCIM/Screenshots/")), UtilityType.SCREENSHOT)
        assertTypes("a folder that only starts with it", types(record(path = "Pictures/Screenshots of recipes/")))
        assertTypes("a folder inside it", types(record(path = "Pictures/Screenshots/Work/")))
        assertTypes("the name alone", types(record(name = "Screenshot_20261213.png")))
        assertTypes("a screen recording is a video", types(record(name = "Screenshot_1.mp4",
            path = "Pictures/Screenshots/", video = true)), UtilityType.VIDEO)
    }

    @Test fun selfiesAndPanoramasNeedTheCamerasOwnMark() {
        assertTypes("front camera", types(record(), marks = MARK_FRONT_CAMERA), UtilityType.SELFIE)
        assertTypes("panorama", types(record(), marks = MARK_PANORAMA), UtilityType.PANORAMA)
        assertTypes("both", types(record(), marks = MARK_FRONT_CAMERA or MARK_PANORAMA),
            UtilityType.SELFIE, UtilityType.PANORAMA)
        assertTypes("not read yet", types(record(), marks = null))
        assertTypes("a video is neither", types(record(video = true), marks = MARK_FRONT_CAMERA or MARK_PANORAMA),
            UtilityType.VIDEO)
    }

    @Test fun slowMotionNeedsTheCamerasFrameRate() {
        assertTypes("120", types(record(video = true), fps = 120), UtilityType.VIDEO, UtilityType.SLOW_MOTION)
        assertTypes("960", types(record(video = true), fps = 960), UtilityType.VIDEO, UtilityType.SLOW_MOTION)
        assertTypes("a time lapse", types(record(video = true), fps = 1), UtilityType.VIDEO)
        assertTypes("60 frames", types(record(video = true), fps = 60), UtilityType.VIDEO)
        assertTypes("119", types(record(video = true), fps = 119), UtilityType.VIDEO)
        assertTypes("not known", types(record(video = true)), UtilityType.VIDEO)
        assertTypes("a photo", types(record(), fps = 240))
    }

    @Test fun recentlyAddedIsAndroidsDateAddedInTheLast30Days() {
        assertTypes("an old photo that came yesterday", types(record(taken = now - 900 * day), added = now - day),
            UtilityType.RECENTLY_ADDED)
        assertTypes("now", types(record(), added = now), UtilityType.RECENTLY_ADDED)
        assertTypes("30 days", types(record(), added = now - 30 * day), UtilityType.RECENTLY_ADDED)
        assertTypes("a millisecond more", types(record(), added = now - 30 * day - 1))
        assertTypes("tomorrow", types(record(), added = now + day))
        assertTypes("zero", types(record(), added = 0L))
        assertTypes("before 1970", types(record(), added = -day))
        assertTypes("taken today, date added not known", types(record(taken = now, source = MediaDateSource.ADDED)))
    }

    @Test fun largeFilesAre100MegabytesAsAtlasWritesThem() {
        assertTypes("100 MB", types(record(size = 100_000_000L)), UtilityType.LARGE_FILE)
        assertTypes("a byte less", types(record(size = 99_999_999L)))
        assertTypes("a video", types(record(size = 4_000_000_000L, video = true)), UtilityType.VIDEO, UtilityType.LARGE_FILE)
        assertTypes("size not known", types(record(size = 0L)))
    }
}
