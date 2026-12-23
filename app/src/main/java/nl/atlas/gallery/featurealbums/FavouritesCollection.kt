package nl.atlas.gallery.featurealbums

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionSourceState

/** FAV-1 (#1189): the Favourites row's facts, or the [failure] to read them, and the [scope] they were read under. */
internal class FavouritesCollection(
    val projection: FavouritesProjection?,
    val state: CollectionSourceState,
    val scope: FavouritesScope?,
    val failure: String? = null
)

/** What decides which favourites may show: the photo grant, the hidden photos and the hidden albums. */
internal data class FavouritesScope(
    val grant: GalleryMediaGrant, val hiddenPhotos: Set<String>, val hiddenAlbums: Set<AlbumBucketKey>
)

/**
 * Null when nothing shown before may stay while a new library is read: the hidden photos are not
 * known, or only picked photos are allowed (a new pick can look like the same grant).
 */
internal fun favouritesScope(
    grant: GalleryMediaGrant, hiddenPhotos: Set<String>?, hiddenAlbums: Set<AlbumBucketKey>
): FavouritesScope? = hiddenPhotos?.takeIf { grant.images && !grant.selectionScoped }
    ?.let { FavouritesScope(grant, it, hiddenAlbums) }

private class CountedFavourites(val projection: FavouritesProjection, val scope: FavouritesScope?)

/**
 * Counts the favourites in [source] off the main thread, once per publication. [source] is what
 * Pictures may show (null until the hidden albums are applied), so a hidden album, a hidden photo
 * or a smaller photo grant changes the row in the same step. While the next library is counted the
 * last row stays, so the rows below it do not jump, but only under the same [scope].
 */
@Composable
internal fun rememberFavouritesCollection(
    source: List<MediaRecord>?, accessEpoch: Long, retryEpoch: Int, enabled: Boolean, scope: FavouritesScope?,
    build: (List<MediaRecord>, Long, () -> Unit) -> FavouritesProjection = ::buildFavouritesProjection
): FavouritesCollection {
    var completed by remember {
        mutableStateOf<CountedFavourites?>(null, referentialEqualityPolicy())
    }
    var failed by remember { mutableStateOf<Triple<CatalogSourceKey, Long, String>?>(null) }
    val key = source?.let { CatalogSourceKey(it) }
    LaunchedEffect(key, accessEpoch, retryEpoch, enabled) {
        failed = null
        if (!enabled) completed = null // Access is gone: keep neither the row nor its library.
        if (!enabled || source == null ||
            currentFavouritesProjectionOrNull(completed?.projection, source, accessEpoch) != null) return@LaunchedEffect
        val job = currentCoroutineContext()
        try {
            val built = withContext(Dispatchers.Default) {
                build(source, accessEpoch) { job.ensureActive() }
            }
            job.ensureActive()
            completed = CountedFavourites(built, scope)
        } catch (cancelled: CancellationException) {
            throw cancelled // A newer library replaced this one.
        } catch (failure: Exception) {
            Log.w("AtlasCollections", "favourites load failed (" + source.size + " items)", failure)
            job.ensureActive()
            completed = null
            failed = Triple(CatalogSourceKey(source), accessEpoch,
                "${failure.javaClass.simpleName}: ${failure.message}")
        }
    }
    val counted = completed?.takeIf { enabled }
    val shown = source?.let { currentFavouritesProjectionOrNull(counted?.projection, it, accessEpoch) }
        ?: counted?.projection?.takeIf { scope != null && counted.scope == scope }
    val failure = failed?.takeIf { shown == null && it.first == key && it.second == accessEpoch }?.third
    return FavouritesCollection(shown, when {
        shown != null -> CollectionSourceState.READY
        failure != null -> CollectionSourceState.FAILED
        else -> CollectionSourceState.LOADING
    }, scope, failure)
}

/** The first row of Collections, or null when there are no favourites. */
internal fun favouritesLandingMember(
    favourites: FavouritesProjection?, dateLabel: (Long?) -> String?, onOpen: () -> Unit
): CollectionLandingMember? = favourites?.takeIf { it.count > 0 }?.let {
    CollectionLandingMember(
        name = "Favourites", kindLabel = "",
        countLabel = favouritesCountLine(it.photoCount, it.videoCount, dateLabel(it.latestAtMillis)),
        latestDateLabel = null, photos = it.recentMedia, onOpen = onOpen)
}

/** "328 photos and 14 videos, latest 14 Nov 2026". */
internal fun favouritesCountLine(photos: Int, videos: Int, latest: String?): String =
    albumCountWords(photos, videos) + latest?.let { ", latest $it" }.orEmpty()

/**
 * True when the [open] page has no favourites left. [selected] is null while the next library is
 * filtered; an empty page then stays instead of blinking, but only under the same [scope].
 * [settled] is false while a library that is still empty is being read.
 */
@Composable
internal fun rememberFavouritesEmpty(
    open: Boolean, selected: List<MediaRecord>?, settled: Boolean, scope: FavouritesScope?
): Boolean {
    val emptyUnder = remember(open) { arrayOfNulls<FavouritesScope>(1) }
    val empty = open && if (selected != null) selected.isEmpty() && settled
        else scope != null && emptyUnder[0] == scope
    SideEffect { if (selected != null) emptyUnder[0] = scope.takeIf { empty } }
    return empty
}

/** The page after its last favourite went: it stays, with Back above it. */
@Composable
internal fun FavouritesEmptyPage() = AtlasEmptyState(
    title = "No favourites",
    // No-break spaces: the last line is never the one word "here.".
    explanation = "Tap the heart on a photo or video to\u00a0add\u00a0it\u00a0here.",
    titleTag = "atlas-favourites-empty",
    bodyTag = "atlas-favourites-empty-body"
)
