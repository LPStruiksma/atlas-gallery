package nl.atlas.gallery.featurealbums

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionSourceState

/** FAV-1 (#1189): the Favourites row's facts for the library shown now, or why there are none. */
internal class FavouritesCollection(
    val projection: FavouritesProjection?,
    val state: CollectionSourceState
)

/**
 * Counts the favourites in [source] off the main thread, once per publication. [source] is what
 * Pictures may show (null until the hidden albums are applied), so a hidden album, a hidden photo
 * or a smaller photo grant changes the row in the same step. An older publication's result is
 * never returned.
 */
@Composable
internal fun rememberFavouritesCollection(
    source: List<MediaRecord>?, accessEpoch: Long, retryEpoch: Int, enabled: Boolean,
    build: (List<MediaRecord>, Long, () -> Unit) -> FavouritesProjection = ::buildFavouritesProjection
): FavouritesCollection {
    var completed by remember {
        mutableStateOf<FavouritesProjection?>(null, referentialEqualityPolicy())
    }
    var failed by remember { mutableStateOf<Pair<CatalogSourceKey, Long>?>(null) }
    val key = source?.let { CatalogSourceKey(it) }
    LaunchedEffect(key, accessEpoch, retryEpoch, enabled) {
        failed = null
        if (!enabled || source == null ||
            currentFavouritesProjectionOrNull(completed, source, accessEpoch) != null) return@LaunchedEffect
        completed = null
        val job = currentCoroutineContext()
        try {
            val built = withContext(Dispatchers.Default) {
                build(source, accessEpoch) { job.ensureActive() }
            }
            job.ensureActive()
            completed = built
        } catch (cancelled: CancellationException) {
            throw cancelled // A newer library replaced this one.
        } catch (failure: Exception) {
            Log.w("AtlasCollections", "favourites load failed (" + source.size + " items)", failure)
            job.ensureActive()
            failed = CatalogSourceKey(source) to accessEpoch
        }
    }
    val current = source?.takeIf { enabled }
        ?.let { currentFavouritesProjectionOrNull(completed, it, accessEpoch) }
    return FavouritesCollection(current, when {
        current != null -> CollectionSourceState.READY
        key != null && failed == key to accessEpoch -> CollectionSourceState.FAILED
        else -> CollectionSourceState.LOADING
    })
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

/** The page after its last favourite went: it stays, with Back above it. */
@Composable
internal fun FavouritesEmptyPage() = AtlasEmptyState(
    title = "No favourites",
    // No-break spaces: the last line is never the one word "here.".
    explanation = "Tap the heart on a photo or video to\u00a0add\u00a0it\u00a0here.",
    titleTag = "atlas-favourites-empty",
    bodyTag = "atlas-favourites-empty-body"
)
