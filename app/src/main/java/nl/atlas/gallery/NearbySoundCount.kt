package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featureplaces.PhotoLocationRead
import nl.atlas.gallery.featureplaces.SameSpotCoordinate
import nl.atlas.gallery.featureplaces.SameSpotFinder

internal data class SoundVideo(val hasAudio: Boolean, val place: SameSpotCoordinate?)

internal data class NearbySoundCount(
    val photos: Int,
    val nearby: Int,
    val byTime: Int,
    val unknown: Int,
    val timeUnknown: Int,
    val photosWithoutPlace: Int,
    val photoReadFailures: Int,
    val videosWithoutPlace: Int,
    val unreadable: Int,
    val noPermission: Boolean,
    val read: Int,
    val candidates: Int,
    val timedOut: Boolean
)

private const val WINDOW_MS = 300_000L

/** Published rows already exclude individually hidden media. Apply Photos' album filter too. */
internal fun countNearbySound(
    published: List<MediaRecord>,
    hidden: Set<AlbumBucketKey>,
    locationAccess: Boolean,
    readPhoto: (MediaRecord) -> PhotoLocationRead,
    readVideo: (MediaRecord) -> SoundVideo?,
    nowMs: () -> Long = { System.nanoTime() / 1_000_000 }
): NearbySoundCount {
    val start = nowMs()
    var timedOut = false
    fun expired(): Boolean {
        if (!timedOut && nowMs() - start >= 20_000L) timedOut = true
        return timedOut
    }

    val visible = HiddenAlbums.filterPhotos(published, hidden)
    val photos = visible.filterNot { it.isVideo }.sortedBy { it.takenAtMillis }
    // Establish the exact denominator before opening anything, even for a partial export.
    var firstPhoto = 0
    val videos = visible.filter { it.isVideo }.sortedBy { it.takenAtMillis }.filter { video ->
        while (firstPhoto < photos.size &&
            photos[firstPhoto].takenAtMillis < video.takenAtMillis - WINDOW_MS) firstPhoto++
        firstPhoto < photos.size && photos[firstPhoto].takenAtMillis - video.takenAtMillis <= WINDOW_MS
    }

    var nearby = 0
    var byTime = 0
    var unknown = 0
    var timeUnknown = 0
    var photosWithoutPlace = 0
    var photoReadFailures = 0
    var videosWithoutPlace = 0
    var unreadable = 0
    var attempted = 0
    var first = 0
    var lastAudio = -1
    var lastMissing = -1
    var lastFailure = -1
    val places = arrayOfNulls<SameSpotCoordinate>(videos.size)

    // Sweep overlapping windows once. A last-seen index answers existence in O(1).
    // Only the distance check needs to inspect individual positions in the window.
    for (photo in photos) {
        val time = photo.takenAtMillis
        while (first < videos.size && videos[first].takenAtMillis < time - WINDOW_MS) first++
        if (first == videos.size) break
        if (videos[first].takenAtMillis - time > WINDOW_MS) continue
        while (attempted < videos.size && videos[attempted].takenAtMillis - time <= WINDOW_MS &&
            !expired()) {
            val index = attempted++
            val video = readVideo(videos[index])
            if (video == null) {
                lastFailure = index
                unreadable++
            } else if (video.hasAudio) {
                lastAudio = index
                if (locationAccess && video.place == null) {
                    lastMissing = index
                    videosWithoutPlace++
                }
                places[index] = video.place
            }
        }
        val incomplete = lastFailure >= first ||
            (attempted < videos.size && videos[attempted].takenAtMillis - time <= WINDOW_MS)
        if (lastAudio < first) {
            if (incomplete) {
                timeUnknown++
                unknown++
            }
            continue
        }
        byTime++
        if (!locationAccess || expired()) {
            unknown++
            continue
        }
        when (val location = readPhoto(photo)) {
            PhotoLocationRead.NoLocation -> {
                photosWithoutPlace++
                unknown++
            }
            is PhotoLocationRead.Unavailable -> {
                photoReadFailures++
                unknown++
            }
            is PhotoLocationRead.Located -> {
                val match = (first..lastAudio).any { index ->
                    val place = places[index]
                    place != null && SameSpotFinder.near(location.coordinate, place, 100.0)
                }
                if (match) nearby++ else if (incomplete || lastMissing >= first) unknown++
            }
        }
    }
    return NearbySoundCount(photos.size, nearby, byTime, unknown, timeUnknown,
        photosWithoutPlace, photoReadFailures, videosWithoutPlace, unreadable,
        !locationAccess, attempted - unreadable, videos.size, timedOut)
}

// Android's METADATA_KEY_LOCATION uses signed ISO 6709 decimal degrees, optionally altitude.
private val videoLocation = Regex("""([+-]\d{2}(?:\.\d+)?)([+-]\d{3}(?:\.\d+)?)(?:[+-]\d+(?:\.\d+)?)?/?""")

internal fun videoPlace(raw: String?): SameSpotCoordinate? {
    val match = raw?.let(videoLocation::matchEntire) ?: return null
    return SameSpotCoordinate.of(match.groupValues[1].toDoubleOrNull(), match.groupValues[2].toDoubleOrNull())
}
