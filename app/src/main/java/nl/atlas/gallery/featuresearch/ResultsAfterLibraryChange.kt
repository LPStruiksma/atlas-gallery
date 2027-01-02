package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord

/*
 * KEEP-2 (#2266): how search results follow a library that changes under them. A newer library
 * alone ends no search: a photo leaves the results when it left the library, was edited or was
 * hidden. Only another photo access, or face discovery turned off, ends all of them.
 */

/**
 * Whether this row still is the very photo or video that [found] was. Android gives a row a new
 * generation for a favourite, a rename and a move too, so what counts is what an edit changes, as
 * for faces (#1765). A row that lacks those facts must not have changed at all.
 */
internal fun MediaRecord.sameContentAs(found: MediaRecord): Boolean =
    this === found || uri == found.uri && isVideo == found.isVideo &&
        providerVersion == found.providerVersion && sizeBytes == found.sizeBytes &&
        modifiedAtSeconds == found.modifiedAtSeconds && widthPixels == found.widthPixels &&
        heightPixels == found.heightPixels && orientationDegrees == found.orientationDegrees &&
        durationMillis == found.durationMillis &&
        (generationModified == found.generationModified ||
            sizeBytes > 0 && modifiedAtSeconds > 0 && widthPixels > 0 && heightPixels > 0)

/**
 * [list] as the photos in [current] are now, in the same order: without the ones that left.
 * Opening a result right after a library change uses it, so the viewer gets no photo that is gone.
 */
internal fun currentResults(list: List<MediaRecord>, current: List<MediaRecord>): List<MediaRecord> {
    val now = current.associateBy { it.uri }
    val left = list.mapNotNull { now[it.uri] }
    // The same list when nothing in it changed, for whoever compares lists by identity.
    return if (left.size == list.size && left.indices.all { left[it] === list[it] }) list else left
}

/**
 * The [matches] of the words and chips typed on a result page. While a changed library is matched
 * again they are null: then the last ones that [current] still has, so the page keeps its photos.
 */
@Composable
internal fun rememberMatchesInPlace(
    matches: List<MediaRecord>?, current: List<MediaRecord>?, words: String, chips: LocalSearchFacets
): List<MediaRecord>? {
    val last = remember(words, chips) { arrayOfNulls<List<MediaRecord>>(1) }
    SideEffect { if (matches != null) last[0] = matches }
    val held = last[0]
    val left = remember(held?.let(::CatalogSourceKey), current?.let(::CatalogSourceKey)) {
        if (held == null || current == null) null else currentResults(held, current)
    }
    return matches ?: left
}

/**
 * The scope People serves now. Right after a library change it serves none for a moment, while photo
 * access and face discovery ([access]) are as they were: then this waits for the next one, instead of
 * calling the search off. Null once access is gone, or when People stays away too long.
 */
internal suspend fun awaitLiveScope(live: () -> String?, access: () -> Any?): String? {
    repeat(SCOPE_TRIES) {
        live()?.let { return it }
        if (access() == null) return null
        delay(SCOPE_WAIT_MILLIS)
    }
    return live()
}

private const val SCOPE_WAIT_MILLIS = 200L
private const val SCOPE_TRIES = 50
/** A search whose library changes this often while it runs says that it could not finish. */
internal const val SCOPE_RESTARTS = 3
