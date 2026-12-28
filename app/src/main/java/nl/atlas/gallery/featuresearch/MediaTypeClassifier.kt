package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureinsights.isScreenshot
import nl.atlas.gallery.featuremedia.MARK_FRONT_CAMERA
import nl.atlas.gallery.featuremedia.MARK_PANORAMA

/** What Collections sorts out "By type", in the order of its rows. */
enum class UtilityType(val label: String) {
    VIDEO("Videos"),
    SCREENSHOT("Screenshots"),
    RECENTLY_ADDED("Recently added"),
    SELFIE("Selfies"),
    PANORAMA("Panoramas"),
    SLOW_MOTION("Slow motion"),
    LARGE_FILE("Large files")
}

/**
 * What a published row does not say about itself. Null is "not known", and an item that is not
 * known is left out: a name, a folder or a picture's shape is never taken as a hint.
 */
internal class MediaTypeFacts(
    val nowMillis: Long,
    /** Android's own date for "came onto this phone". */
    val addedAtMillis: (MediaRecord) -> Long?,
    /** Frames per second the camera recorded at, which is not what the video plays at. */
    val captureFps: (MediaRecord) -> Long?,
    /** What the file itself says ([nl.atlas.gallery.featuremedia.readFileMarks]). */
    val fileMarks: (MediaRecord) -> Int?
)

/** The one rule per type: a row counts with it and its page shows what it accepts. */
internal object MediaTypeClassifier {
    const val RECENT_WINDOW_MILLIS = 30L * 24L * 60L * 60L * 1000L
    /** 100 MB as Atlas writes sizes everywhere. */
    const val LARGE_FILE_BYTES = 100_000_000L
    const val SLOW_MOTION_FPS = 120L

    fun isOfType(type: UtilityType, record: MediaRecord, facts: MediaTypeFacts): Boolean = when (type) {
        UtilityType.VIDEO -> record.isVideo
        UtilityType.SCREENSHOT -> isScreenshot(record)
        UtilityType.RECENTLY_ADDED -> facts.addedAtMillis(record)?.let {
            it > 0L && it <= facts.nowMillis && facts.nowMillis - it <= RECENT_WINDOW_MILLIS
        } == true
        UtilityType.SELFIE -> !record.isVideo && facts.hasMark(record, MARK_FRONT_CAMERA)
        UtilityType.PANORAMA -> !record.isVideo && facts.hasMark(record, MARK_PANORAMA)
        UtilityType.SLOW_MOTION -> record.isVideo && (facts.captureFps(record) ?: 0L) >= SLOW_MOTION_FPS
        UtilityType.LARGE_FILE -> record.sizeBytes >= LARGE_FILE_BYTES
    }

    private fun MediaTypeFacts.hasMark(record: MediaRecord, mark: Int) = ((fileMarks(record) ?: 0) and mark) != 0
}
