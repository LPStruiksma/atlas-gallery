package nl.atlas.gallery.featuregrid

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.ThumbnailPipeline

/** The photos the Pictures rows and squares show, and the publication they belong to. */
internal class PicturesShown(
    val items: List<MediaRecord>,
    val catalogueEpoch: Long,
    val publicationEpoch: Long,
    val keeper: PicturesKeeper? = null
)

/**
 * What must stay equal for Pictures to go on with the photos on screen while newer ones
 * are made ready: the media access, the order and what is hidden. Null keeps nothing, for
 * "only the photos I pick" too: there the user can take photos back without any flag changing.
 */
internal fun keepPicturesFor(published: GalleryPublishedInventory, grant: GalleryMediaGrant,
    vararg orderAndHidden: Any?): Any? =
    if (!published.showable(grant) || grant.selectionScoped) null else listOf(grant, *orderAndHidden)

/** What a grid on screen does for [PicturesKeeper]. */
internal interface PicturesScreen {
    /** A pinch (also its settle and hand-over) or a scroll runs; snapshot state only. */
    val busy: Boolean

    /** Lays [next] out where this screen is now and gets its photos in memory. */
    suspend fun prepare(next: PicturesShown)
}

/**
 * #1681: a new photo, a sync or a rescan replaces the whole list. The new one
 * has to be sorted (an empty list meanwhile), laid out, and its photos read
 * again under the new publication. Shown at once, that dropped a pinch from
 * the rows and showed an empty page for as long as it took.
 *
 * So Pictures keeps what it shows until the screen has the newer photos ready,
 * and never changes them under the fingers. Only within the same media access,
 * order and hidden photos ([keepPicturesFor]): anything else counts at once.
 * Everything outside the grids goes on with the newest list straight away.
 */
internal class PicturesKeeper {
    // Plain fields, so a page without anything to keep is composed once per list.
    private var shown: PicturesShown? = null
    private var shownFor: Any? = null
    private var keptSince = 0L
    private var letGo by mutableIntStateOf(0)
    private val screens = mutableStateListOf<PicturesScreen>()

    fun enter(screen: PicturesScreen) { screens.add(screen) }
    fun leave(screen: PicturesScreen) { screens.remove(screen) }

    /**
     * The photos to show now, given the newest ones. [keepFor]: what has to stay
     * equal to go on with the photos on screen, null to never do so. [pending]:
     * an empty [items] only means that they are being put in order.
     */
    @Composable
    fun show(items: List<MediaRecord>, catalogueEpoch: Long, publicationEpoch: Long,
        keepFor: Any?, pending: Boolean): PicturesShown {
        val newest = remember(CatalogSourceKey(items), catalogueEpoch, publicationEpoch) {
            PicturesShown(items, catalogueEpoch, publicationEpoch, this)
        }
        letGo // read: letting go recomposes the page
        val old = shown
        val keep = old != null && old !== newest && old.items.isNotEmpty() &&
            keepFor != null && keepFor == shownFor && (items.isNotEmpty() || pending) &&
            Snapshot.withoutReadObservation { screens.isNotEmpty() }
        SideEffect { if (!keep) { shown = newest; shownFor = keepFor; keptSince = 0L } }
        LaunchedEffect(newest, keep) {
            if (!keep) return@LaunchedEffect
            if (keptSince == 0L) keptSince = SystemClock.uptimeMillis()
            if (newest.items.isEmpty()) withContext(Dispatchers.Default) { delay(ORDER_MAX_MS) }
            else do {
                snapshotFlow { screens.none { it.busy } }.first { it }
                // A library that changes again and again (a long sync) is shown unprepared now and then.
                if (SystemClock.uptimeMillis() - keptSince < KEEP_MAX_MS) screens.lastOrNull()?.prepare(newest)
                // A pinch that began meanwhile goes first again.
            } while (screens.any { it.busy })
            android.util.Log.i("ATLAS_HOLD", "#1681 kept epoch ${old.publicationEpoch} (${old.items.size}) for " +
                "$publicationEpoch (${items.size}) during ${SystemClock.uptimeMillis() - keptSince}ms")
            shown = newest
            letGo++
        }
        return if (keep) checkNotNull(old) else newest
    }

    private companion object {
        /** An order that never comes shows its real state after this, not old photos for ever. */
        const val ORDER_MAX_MS = 10_000L

        /** How long newer photos may go on replacing each other before one of them is shown as it is. */
        const val KEEP_MAX_MS = 10_000L
    }
}

/** The keeper of the page these grids are on; null where nothing is kept (person page, search). */
internal val LocalPicturesKeeper = compositionLocalOf<PicturesKeeper?> { null }

/** Takes part in [LocalPicturesKeeper] while this screen is composed. */
@Composable
internal fun KeepPictures(busy: () -> Boolean, prepare: suspend (PicturesShown) -> Unit) {
    val keeper = LocalPicturesKeeper.current ?: return
    val leaving by rememberUpdatedState(LocalScreenHeld.current)
    val prepareNow by rememberUpdatedState(prepare)
    val busyNow by rememberUpdatedState(busy)
    DisposableEffect(keeper) {
        val screen = object : PicturesScreen {
            override val busy: Boolean get() = busyNow()
            override suspend fun prepare(next: PicturesShown) { if (!leaving) prepareNow(next) }
        }
        keeper.enter(screen)
        onDispose { keeper.leave(screen) }
    }
}

/**
 * Opens the screen on [next] in place: the first of [marks] that is still there
 * keeps its height, the top of the library stays the top. [open] lays [next] out
 * with a photo's point at a screen height; off the main thread where it plans.
 */
internal suspend fun offerNewer(
    context: Context, next: PicturesShown, stop: GalleryZoomStop, topPaddingPx: Int, marks: List<PictureMark>,
    samePlan: Boolean, open: suspend (mediaIndex: Int, fractionY: Float, y: Float) -> LadderGhost?
) {
    val found = findMark(marks, next.items)
    val index = found?.first ?: 0
    val fraction = if (found == null) 0f else .5f
    val y = found?.second?.centreY ?: topPaddingPx.toFloat()
    val ghost = open(index, fraction, y) ?: return
    // Photos are kept in memory per publication: read these first, or the page turns grey.
    val targets = LinkedHashMap<Int, Int>().also(ghost::warmTargets)
    // At the top the user waits for the new one; further down nothing should flicker.
    val most = if (marks.isEmpty()) NEWER_PHOTOS_TOP_MS else NEWER_PHOTOS_MAX_MS
    if (ThumbnailPipeline.enabled) withTimeoutOrNull(most) {
        warmMediaTiles(context, next.items, next.publicationEpoch, targets, IntArray(0), "#1681 newer")
    }
    if (!samePlan) LadderHandoff.offer(StopLanding(next.items, next.publicationEpoch, stop, ghost.plan, topPaddingPx,
        index, next.items[index].uri, fraction, y, IntArray(0)))
}

private const val NEWER_PHOTOS_MAX_MS = 600L
private const val NEWER_PHOTOS_TOP_MS = 250L

/** A photo on screen with the height of its middle. */
internal class PictureMark(val media: MediaRecord, val centreY: Float)

/** Index of the first of [marks] (as listed) that is in [items] too, with its mark. Off the main thread. */
internal suspend fun findMark(marks: List<PictureMark>, items: List<MediaRecord>): Pair<Int, PictureMark>? =
    withContext(Dispatchers.Default) {
        val byHash = marks.withIndex().groupBy { it.value.media.uri.hashCode() }
        var best: Pair<Int, IndexedValue<PictureMark>>? = null
        for (i in items.indices) {
            if ((i and 511) == 0) ensureActive()
            val at = best?.second?.index ?: Int.MAX_VALUE
            if (at == 0) break
            val same = byHash[items[i].uriHashCodeWithoutAllocation()] ?: continue
            same.firstOrNull { it.index < at && it.value.media.uri == items[i].uri }?.let { best = i to it }
        }
        best?.let { (i, mark) -> i to mark.value }
    }
