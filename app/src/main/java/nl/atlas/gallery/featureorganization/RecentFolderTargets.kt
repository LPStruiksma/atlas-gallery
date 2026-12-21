package nl.atlas.gallery.featureorganization

import android.content.SharedPreferences
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumSummary

/**
 * TIDY-1C (#944): the folders a Declutter deck offers for quick filing. These
 * are physical folders, so Move and Copy stay file actions (adding to an
 * Atlas album never moves or copies a file; that is a different action).
 */
const val RECENT_FILING_LIMIT = 4

/** How many used folders are remembered; more than shown, so a vanished one has stand-ins. */
const val RECENT_FILING_MEMORY = 8

/** Newest first, without duplicates, at most [RECENT_FILING_MEMORY]. */
fun rememberedRecentFolders(previous: List<AlbumBucketKey>, used: AlbumBucketKey): List<AlbumBucketKey> =
    (listOf(used) + previous.filterNot { sameFolder(it, used) }).take(RECENT_FILING_MEMORY)

/**
 * Up to [limit] folders: the ones recently filed to that still exist, newest
 * use first, then the folders with the newest photos. The current item's own
 * folder is left out, since filing it there would do nothing.
 */
fun recentFilingFolders(
    recent: List<AlbumBucketKey>,
    albums: List<AlbumSummary>,
    exclude: AlbumBucketKey?,
    limit: Int = RECENT_FILING_LIMIT
): List<AlbumSummary> {
    fun key(album: AlbumSummary) = AlbumBucketKey(album.volumeName, album.relativePath)
    val eligible = albums.filter { album -> exclude == null || !sameFolder(key(album), exclude) }
    val chosen = ArrayList<AlbumSummary>(limit)
    for (used in recent) {
        if (chosen.size >= limit) break
        eligible.firstOrNull { sameFolder(key(it), used) }
            ?.takeIf { candidate -> chosen.none { sameFolder(key(it), key(candidate)) } }
            ?.let(chosen::add)
    }
    if (chosen.size < limit) {
        eligible.sortedWith(compareByDescending<AlbumSummary> { it.latestAtMillis }.thenBy { it.relativePath })
            .forEach { album ->
                if (chosen.size < limit && chosen.none { sameFolder(key(it), key(album)) }) chosen += album
            }
    }
    return chosen
}

interface RecentFolderStore {
    fun load(): List<AlbumBucketKey>
    fun record(used: AlbumBucketKey)
}

class InMemoryRecentFolderStore(initial: List<AlbumBucketKey> = emptyList()) : RecentFolderStore {
    private var keys = initial
    override fun load(): List<AlbumBucketKey> = keys
    override fun record(used: AlbumBucketKey) { keys = rememberedRecentFolders(keys, used) }
}

/** App-private preferences; holds only folder paths the user filed to, nothing else. */
class SharedPreferencesRecentFolderStore(private val prefs: SharedPreferences) : RecentFolderStore {
    override fun load(): List<AlbumBucketKey> = decodeRecentFolders(prefs.getString(KEY, null))
    override fun record(used: AlbumBucketKey) {
        prefs.edit().putString(KEY, encodeRecentFolders(rememberedRecentFolders(load(), used))).apply()
    }
    private companion object { const val KEY = "recentFilingFolders.v1" }
}

private const val RECENT_FIELD = '\u001F'
private const val RECENT_ROW = '\u001E'

internal fun encodeRecentFolders(keys: List<AlbumBucketKey>): String =
    keys.joinToString(RECENT_ROW.toString()) { it.volumeName + RECENT_FIELD + it.relativePath }

internal fun decodeRecentFolders(raw: String?): List<AlbumBucketKey> =
    raw.orEmpty().split(RECENT_ROW).mapNotNull { row ->
        val parts = row.split(RECENT_FIELD)
        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank())
            AlbumBucketKey(parts[0], parts[1]) else null
    }
