package nl.atlas.gallery.featurealbums

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import nl.atlas.gallery.MediaRecord

/**
 * #1227: the cover a person chose for a folder stays: after a new photo, and after a restart. It is
 * kept with the album order, on this phone only. What is kept gives no access: [buildAlbumSummaries]
 * uses a cover only when that photo is in the folder now, so a photo that is gone or may no longer
 * be read leaves the folder its newest one. Should the photo come back, so does the cover.
 */
internal class AlbumCovers(private val store: SharedPreferences) {
    private var kept by mutableStateOf(decode(store.getString(COVERS, null)))
    private var chosen by mutableStateOf<AlbumCoverPreferences?>(null, referentialEqualityPolicy())

    /** The choices as they apply to the library that is published now. */
    fun current(source: List<MediaRecord>, accessEpoch: Long): AlbumCoverPreferences? =
        chosen?.currentOrNull(source, accessEpoch)
            ?: if (accessEpoch < 0L) null else AlbumCoverPreferences.start(source, accessEpoch, covers = kept)

    fun choose(next: AlbumCoverPreferences) {
        chosen = next
        keep(next.preferredCoverByBucket)
    }

    /** A renamed folder keeps its cover. */
    fun renamed(from: AlbumBucketKey, to: AlbumBucketKey) {
        val cover = kept[from] ?: return
        chosen = null
        keep(kept - from + (to to cover))
    }

    private fun keep(covers: Map<AlbumBucketKey, String>) {
        kept = covers
        store.edit().putString(COVERS, encode(covers)).apply()
    }

    companion object {
        private const val COVERS = "covers"
        private const val FIELD = '\u0001'

        fun encode(covers: Map<AlbumBucketKey, String>): String =
            covers.entries.joinToString("\n") { (album, uri) -> album.volumeName + FIELD + album.relativePath + FIELD + uri }

        /** A line that is not whole is left out, never guessed into another folder. */
        fun decode(stored: String?): Map<AlbumBucketKey, String> = buildMap {
            stored.orEmpty().split('\n').forEach { line ->
                val fields = line.split(FIELD)
                if (fields.size == 3 && fields.none(String::isEmpty)) put(AlbumBucketKey(fields[0], fields[1]), fields[2])
            }
        }
    }
}
