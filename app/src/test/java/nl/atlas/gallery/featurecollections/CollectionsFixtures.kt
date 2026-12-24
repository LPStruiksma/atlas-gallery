package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord

/** Synthetic catalogue rows only; no real media, names or paths. */
internal object CollectionsFixtures {
    const val PRIMARY = "external_primary"
    const val VERSION_A = "provider-a"
    const val VERSION_B = "provider-b"
    val FULL = MediaCatalogueScope(setOf(PRIMARY), fullAccess = true)

    fun photo(
        id: Long,
        name: String = "IMG_$id.jpg",
        folder: String = "DCIM/Camera/",
        size: Long = 1_000_000L + id,
        taken: Long = 1_700_000_000_000L + id * 1000L,
        volume: String = PRIMARY,
        version: String? = VERSION_A,
        video: Boolean = false,
        source: MediaDateSource = MediaDateSource.TAKEN,
        width: Int = 4000,
        height: Int = 3000
    ): MediaRecord = MediaRecord(
        id = id,
        uri = "content://media/$volume/${if (video) "video" else "images"}/media/$id",
        name = name, relativePath = folder, sizeBytes = size, takenAtMillis = taken,
        isVideo = video, durationMillis = if (video) 12_000L else 0L,
        volumeName = volume, providerVersion = version, generationModified = id,
        widthPixels = width, heightPixels = height, dateSource = source
    )

    /** A stand-in for file bytes: content is a function of a seed, so equal seeds are equal files. */
    fun fingerprint(seed: Long, size: Long, view: MediaByteView = MediaByteView.REDACTED): MediaFingerprint =
        MediaFingerprinter.fingerprint(size, view, { offset, buffer, length ->
            for (index in 0 until length) buffer[index] = ((offset + index) * 31L + seed).toByte()
            length
        })!!
}
