package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.featureinsights.isScreenshot
import nl.atlas.gallery.sortMedia

enum class UtilityType {
    SCREENSHOT,
    VIDEO,
    SELFIE,
    PANORAMA,
    SLOW_MOTION,
    RECENTLY_ADDED,
    LARGE_FILE
}

/** Pure classification of metadata already present on a published media row. */
object MediaTypeClassifier {
    private const val RECENT_WINDOW_MILLIS = 30L * 24L * 60L * 60L * 1000L
    private const val LARGE_FILE_BYTES = 100L * 1024L * 1024L
    private val panoramaName = Regex("^(?:PANO|PANORAMA)[_-]", RegexOption.IGNORE_CASE)

    fun classify(
        record: MediaRecord,
        nowMillis: Long,
        addedAtMillis: Long = if (record.dateSource == nl.atlas.gallery.MediaDateSource.ADDED) {
            record.takenAtMillis
        } else {
            0L
        },
        frontCameraExif: Boolean = false,
        captureFps: Double? = null
    ): Set<UtilityType> = buildSet {
        if (isScreenshot(record)) add(UtilityType.SCREENSHOT)
        if (record.isVideo) add(UtilityType.VIDEO)
        if (frontCameraExif) add(UtilityType.SELFIE)
        if (!record.isVideo && isPanorama(record)) add(UtilityType.PANORAMA)
        if (record.isVideo && captureFps != null && captureFps >= 120.0) {
            add(UtilityType.SLOW_MOTION)
        }
        if (addedAtMillis > 0L &&
            nowMillis >= addedAtMillis &&
            nowMillis - addedAtMillis <= RECENT_WINDOW_MILLIS
        ) add(UtilityType.RECENTLY_ADDED)
        if (record.sizeBytes >= LARGE_FILE_BYTES) add(UtilityType.LARGE_FILE)
    }

    fun largeFiles(records: List<MediaRecord>, limit: Int = 200): List<MediaRecord> {
        if (limit <= 0 || records.isEmpty()) return emptyList()
        return sortMedia(
            records,
            MediaSort(MediaSortKey.SIZE, SortDirection.DESCENDING),
            seed = 0L
        ).take(limit)
    }

    private fun isPanorama(record: MediaRecord): Boolean {
        if (panoramaName.containsMatchIn(record.name)) return true
        if (record.widthPixels <= 0 || record.heightPixels <= 0) return false
        return record.widthPixels.toLong() * 2L >= record.heightPixels.toLong() * 5L
    }
}
