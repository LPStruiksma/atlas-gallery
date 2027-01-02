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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.math.abs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featureorganization.GalleryBatchSelection

/** The photos the Pictures rows and squares show, and the publication they belong to. */
internal class PicturesShown(
    val items: List<MediaRecord>,
    val catalogueEpoch: Long,
    val publicationEpoch: Long,
    val keeper: PicturesKeeper? = null,
    /** What [items] are sorted by, and so which headings stand between them; null is no order of a photo's own. */
    val order: MediaSort? = null
)

/**
 * What must stay equal for Pictures to go on with the photos on screen while newer ones
 * are made ready: the media access, the order and what is hidden. Null keeps nothing, for
 * "only the photos I pick" too: there the user can take photos back without any flag changing.
 */
internal fun keepPicturesFor(published: GalleryPublishedInventory, grant: GalleryMediaGrant,
    vararg orderAndHidden: Any?): Any? =
    if (!published.showable(grant) || grant.selectionScoped) null else listOf(grant, *orderAndHidden)

/**
 * The photos the viewer opens with for a tap on [uri] in a grid that draws these: the [newest], or
 * these while the newest are still being put in order. Null when the photo is no longer in the
 * [library]: the viewer would open on another one.
 */
internal fun PicturesShown.viewerPhotosFor(uri: String, newest: List<MediaRecord>,
    library: List<MediaRecord>): List<MediaRecord>? {
    if (newest === items) return newest
    val hash = uri.hashCode()
    val there = newest.ifEmpty { library }.any { it.uriHashCodeWithoutAllocation() == hash && it.uri == uri }
    return if (there) newest.ifEmpty { items } else null
}

/** Where the photo [uri] is in these, with its address; null when it is gone. */
internal suspend fun PicturesShown.anchorOn(uri: String): Pair<Int, String>? = withContext(Dispatchers.Default) {
    val hash = uri.hashCode()
    items.indexOfFirst { it.uriHashCodeWithoutAllocation() == hash && it.uri == uri }.takeIf { it >= 0 }?.let { it to uri }
}

/**
 * [selection] as a grid that draws these photos shows and changes it; null when it belongs to other
 * photos. While newer photos are made ready, the page's selection may already be the newer list's
 * (and the other way round): it goes on here on these. MainActivity brings a changed one over to the
 * newest list, without the photos that are gone, and only that one can be shared, moved or deleted.
 * Newer photos can be drawn a moment before that: on [samePage] it stays as it is until then.
 */
internal fun PicturesShown.selectionHere(selection: GalleryBatchSelection?, newest: List<MediaRecord>,
    newestEpoch: Long, accessOk: Boolean, samePage: Boolean): GalleryBatchSelection? = when {
    selection == null || !accessOk -> null
    selection.isCurrentFor(items, publicationEpoch, true) -> selection
    (items !== newest || publicationEpoch != newestEpoch) && selection.epoch in publicationEpoch..newestEpoch ->
        selection.movedTo(items, publicationEpoch)
    samePage && selection.epoch <= publicationEpoch -> selection
    else -> null
}

/** Where these keep one of the [marks] at its height ([PicturesKeeper.place]); null when none of them is left. */
internal suspend fun PicturesShown.place(marks: List<PictureMark>): Pair<Int, PictureMark>? =
    if (keeper != null) keeper.place(marks, items) else findMark(marks, items)

/** What a grid on screen does for [PicturesKeeper]. */
internal interface PicturesScreen {
    /** A pinch (also its settle and hand-over), a scroll or a drag selection runs; snapshot state only. */
    val busy: Boolean

    /** Where it is: another value after [prepare] means it jumped meanwhile, with no movement to see. */
    val place: Any?

    /**
     * Lays [next] out where this screen is now and gets its photos in memory. What it returns opens them
     * there: run in the moment they are shown, and never when the page moved or was left meanwhile.
     */
    suspend fun prepare(next: PicturesShown): () -> Unit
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
internal class PicturesKeeper(private val restMaxMs: Long = REST_MAX_MS) {
    // Plain fields, so a page without anything to keep is composed once per list.
    private var shown: PicturesShown? = null
    private var shownFor: Any? = null
    private var keptSince = 0L
    /** Since when newer photos are being laid out, without a finger on the page in between; 0 when they are not. */
    private var triedSince = 0L
    private var letGo by mutableIntStateOf(0)
    private val screens = mutableStateListOf<PicturesScreen>()
    private var steady: PictureMark? = null

    fun enter(screen: PicturesScreen) { screens.add(screen) }
    fun leave(screen: PicturesScreen) { screens.remove(screen) }

    /**
     * #576: where [items] keep one of the [marks] on screen at its height. The one that kept it the last time goes
     * first for as long as it stands there: each photo that comes in above moves the others a column on, and with
     * every time another first photo the page would creep.
     */
    suspend fun place(marks: List<PictureMark>, items: List<MediaRecord>): Pair<Int, PictureMark>? {
        val last = steady?.takeIf { last ->
            marks.any { it.media.uri == last.media.uri && abs(it.centreY - last.centreY) <= 1f }
        }
        return findMark(if (last == null) marks else listOf(last) + marks, items).also { steady = it?.second }
    }

    /**
     * The photos to show now, given the newest ones. [keepFor]: what has to stay
     * equal to go on with the photos on screen, null to never do so. [pending]:
     * an empty [items] only means that they are being put in order. [selection]: what is selected
     * on the page, which has to be the newest photos' before those are shown. [order]: what [items] are sorted by.
     */
    @Composable
    fun show(items: List<MediaRecord>, catalogueEpoch: Long, publicationEpoch: Long,
        keepFor: Any?, pending: Boolean, order: MediaSort?, selection: () -> GalleryBatchSelection? = { null }): PicturesShown {
        val newest = remember(CatalogSourceKey(items), catalogueEpoch, publicationEpoch, order) {
            PicturesShown(items, catalogueEpoch, publicationEpoch, this, order)
        }
        letGo // read: letting go recomposes the page
        val old = shown
        val keep = old != null && old !== newest && old.items.isNotEmpty() &&
            keepFor != null && keepFor == shownFor && (items.isNotEmpty() || pending) &&
            Snapshot.withoutReadObservation { screens.isNotEmpty() }
        SideEffect { if (!keep) { shown = newest; shownFor = keepFor; keptSince = 0L; triedSince = 0L } }
        LaunchedEffect(newest, keep) {
            if (!keep) return@LaunchedEffect
            if (keptSince == 0L) keptSince = SystemClock.uptimeMillis()
            // Shown before MainActivity has brought it over, the selection would be gone for a moment.
            fun selectionReady() = selection()?.isCurrentFor(newest.items, publicationEpoch, true) != false
            fun atRest() = screens.none { it.busy } && selectionReady()
            // A page that never comes to rest again may not keep its old photos for ever.
            var overdue by mutableStateOf(false)
            val limit = launch {
                val left = keptSince + restMaxMs - SystemClock.uptimeMillis()
                withContext(Dispatchers.Default) { delay(left.coerceAtLeast(0L)) }
                overdue = true
            }
            var open: (() -> Unit)? = null
            if (newest.items.isEmpty()) withContext(Dispatchers.Default) { delay(ORDER_MAX_MS) }
            else do {
                open = null
                // The time under the fingers does not count: nothing could be laid out then, and shown
                // as they are when the finger lets go the photos were gone for a moment.
                if (screens.any { it.busy }) triedSince = 0L
                snapshotFlow { overdue || atRest() }.first { it }
                if (overdue) break
                if (triedSince == 0L) triedSince = SystemClock.uptimeMillis()
                // A library that changes again and again (a long sync) is shown unprepared now and then.
                open = if (SystemClock.uptimeMillis() - triedSince >= KEEP_MAX_MS) ({}) else prepareUndisturbed(newest)
                // A pinch that began meanwhile goes first again; one that came and went left the page elsewhere.
            } while (open == null || !atRest())
            limit.cancel()
            android.util.Log.i("ATLAS_HOLD", "#1681 kept epoch ${old.publicationEpoch} (${old.items.size}) for " +
                "$publicationEpoch (${items.size}) during ${SystemClock.uptimeMillis() - keptSince}ms" +
                if (!overdue) "" else "; never at rest: ${screens.count { it.busy }} of ${screens.size} screens busy, " +
                    "selection ready ${selectionReady()}")
            open?.invoke()
            shown = newest
            letGo++
        }
        return if (keep) checkNotNull(old) else newest
    }

    /** Null when the page moved while it laid [next] out: that is where the page was, not where it is. */
    private suspend fun prepareUndisturbed(next: PicturesShown): (() -> Unit)? {
        val screen = screens.lastOrNull() ?: return {}
        val place = screen.place
        var touched = false
        val open = coroutineScope {
            val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                snapshotFlow { screens.any { it.busy } }.first { it }
                touched = true
            }
            screen.prepare(next).also { watch.cancel() }
        }
        return open.takeIf { !touched && screen.place == place }
    }

    private companion object {
        /** An order that never comes shows its real state after this, not old photos for ever. */
        const val ORDER_MAX_MS = 10_000L

        /** How long newer photos may go on replacing each other, on a page at rest, before one of them is shown as it is. */
        const val KEEP_MAX_MS = 10_000L

        /** How long a page may go on without a moment of rest: longer than anyone pinches, scrolls or drags. */
        const val REST_MAX_MS = 60_000L
    }
}

/** The keeper of the page these grids are on, Pictures or a person's (#2729); null where nothing is kept (search). */
internal val LocalPicturesKeeper = compositionLocalOf<PicturesKeeper?> { null }

/** Takes part in [LocalPicturesKeeper] while this screen is composed. */
@Composable
internal fun KeepPictures(busy: () -> Boolean, place: () -> Any? = { null },
    prepare: suspend (PicturesShown) -> () -> Unit) {
    val keeper = LocalPicturesKeeper.current ?: return
    val leaving by rememberUpdatedState(LocalScreenHeld.current)
    val prepareNow by rememberUpdatedState(prepare)
    val busyNow by rememberUpdatedState(busy)
    val placeNow by rememberUpdatedState(place)
    DisposableEffect(keeper) {
        val screen = object : PicturesScreen {
            override val busy: Boolean get() = busyNow()
            override val place: Any? get() = placeNow()
            override suspend fun prepare(next: PicturesShown): () -> Unit = if (leaving) ({}) else prepareNow(next)
        }
        keeper.enter(screen)
        onDispose { keeper.leave(screen) }
    }
}

/**
 * Gets the screen ready to open on [next] in place ([PicturesScreen.prepare]): the first of [marks] that is still there
 * keeps its height; when they are all gone, the photos that followed them take
 * their place. Without marks the page is at its very top and stays there. [open]
 * lays [next] out with a photo's point at a screen height; off the main thread where it plans.
 */
internal suspend fun prepareNewer(
    context: Context, next: PicturesShown, imageScope: Long, stop: GalleryZoomStop, topPaddingPx: Int, marks: List<PictureMark>,
    samePlan: Boolean, open: suspend (mediaIndex: Int, fractionY: Float, y: Float) -> LadderGhost?
): () -> Unit {
    val found = next.place(marks)
    val gone = marks.firstOrNull()?.takeIf { found == null }
    val index = found?.first ?: gone?.index?.coerceIn(next.items.indices) ?: 0
    val fraction = if (marks.isEmpty()) 0f else .5f
    // The top of the page also shows the header unfolded and the first day's heading, so no photo
    // marks it: the first one is asked for below every screen, and the scroll stops at 0.
    val y = (found?.second ?: gone)?.centreY ?: BELOW_EVERY_SCREEN
    val ghost = open(index, fraction, y) ?: return {}
    // Photos nobody has seen yet are read first, or they come in as grey tiles.
    val targets = LinkedHashMap<Int, Int>().also(ghost::warmTargets)
    // At the top the user waits for the new one; further down nothing should flicker.
    val most = if (marks.isEmpty()) NEWER_PHOTOS_TOP_MS else NEWER_PHOTOS_MAX_MS
    if (ThumbnailPipeline.enabled && imageScope >= 0L) withTimeoutOrNull(most) {
        warmMediaTiles(context, next.items, imageScope, targets, IntArray(0), "#1681 newer")
    }
    if (samePlan) return {}
    return {
        LadderHandoff.offer(StopLanding(next.items, next.publicationEpoch, stop, ghost.plan, topPaddingPx,
            index, next.items[index].uri, fraction, y, IntArray(0)))
    }
}

private const val NEWER_PHOTOS_MAX_MS = 600L
private const val NEWER_PHOTOS_TOP_MS = 250L
private const val BELOW_EVERY_SCREEN = 1_000_000f

/** A photo on screen: its place in the list it is drawn from and the height of its middle. */
internal class PictureMark(val media: MediaRecord, val index: Int, val centreY: Float)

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
