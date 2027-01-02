package nl.atlas.gallery

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurecuration.PairsLook
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featuredesign.CleanUpActions
import nl.atlas.gallery.featuredesign.CleanUpPage
import nl.atlas.gallery.featuredesign.CleanUpSourceSheet
import nl.atlas.gallery.featuredesign.CleanUpState
import nl.atlas.gallery.featuredesign.CleanUpTotals
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CopiesCheck
import nl.atlas.gallery.featuredesign.CopiesPhase
import nl.atlas.gallery.featuredesign.GalleryNavigation
import nl.atlas.gallery.featureinsights.InsightsRow
import nl.atlas.gallery.featureinsights.InsightsUiState
import nl.atlas.gallery.featureinsights.LibraryInsights
import nl.atlas.gallery.featureinsights.LibraryInsightsScreen
import nl.atlas.gallery.featureinsights.computeLibraryInsights

/** What the library takes, for [source]; and three of its newest photos, each of another day. */
internal class InsightsHolder(
    val source: List<MediaRecord>, val insights: LibraryInsights, val strip: List<MediaRecord> = emptyList()
)

/**
 * INSIGHT-1 (#587): one pass over the catalogue already in memory, off the main thread, only while
 * Clean up, Storage or a grid of theirs ([wanted]) shows it. The last good result stays on screen
 * while a newer snapshot is read; a failure keeps it as "last known".
 */
@Composable
internal fun AtlasAppState.ReadLibraryTotals(media: List<MediaRecord>, wanted: Boolean) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(CatalogSourceKey(media), wanted, insightsRetry) {
        if (!wanted) {
            insightsResult = null
            insightsFailed = false
            return@LaunchedEffect
        }
        insightsCurrent = insightsResult?.source === media
        insightsFailed = false
        if (insightsCurrent) return@LaunchedEffect
        try {
            insightsResult = withContext(Dispatchers.Default) {
                InsightsHolder(media, computeLibraryInsights(media, ZoneId.systemDefault()) { ensureActive() },
                    newestOfThreeDays(media))
            }
            insightsCurrent = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            insightsFailed = true
            withContext(Dispatchers.IO) { LastCrashRecorder.recordHandled(context, failure) }
        }
    }
}

private fun dayIn(zone: ZoneId) = { at: Long -> Math.floorDiv(
    at + zone.rules.getOffset(java.time.Instant.ofEpochMilli(at)).totalSeconds * 1000L, 86_400_000L) }

/** Whether [newestOfThreeDays] will find three. It stops at the third day, so at the top of nearly every library. */
internal fun hasPhotosOfThreeDays(media: List<MediaRecord>, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    val dayOf = dayIn(zone)
    val days = ArrayList<Long>(2)
    for (record in media) {
        if (record.isVideo || record.takenAtMillis <= 0L) continue
        val day = dayOf(record.takenAtMillis)
        if (day in days) continue
        if (days.size == 2) return true
        days += day
    }
    return false
}

/** A burst or a day out would fill the strip with one scene. */
internal fun newestOfThreeDays(media: List<MediaRecord>, zone: ZoneId = ZoneId.systemDefault()): List<MediaRecord> {
    val offset = dayIn(zone)
    val chosen = ArrayList<MediaRecord>(3)
    repeat(3) {
        val days = chosen.map { offset(it.takenAtMillis) }
        var newest: MediaRecord? = null
        for (record in media) {
            if (record.isVideo || record.takenAtMillis <= 0L ||
                newest != null && record.takenAtMillis <= newest.takenAtMillis) continue
            if (offset(record.takenAtMillis) !in days) newest = record
        }
        chosen += newest ?: return chosen
    }
    return chosen
}

/** Where Clean up and Storage stand, kept while a page of theirs or a deck lies over them. */
internal class CleanUpPlaces(
    val page: LazyListState, val storage: LazyListState, val allFolders: MutableState<Boolean>
)

@Composable
internal fun rememberCleanUpPlaces(stack: GalleryNavigation): CleanUpPlaces {
    val page = key(stack.pages.any { it.pageState.cleanUpOpen }) { rememberLazyListState() }
    return key(stack.pages.any { it.pageState.insightsOpen }) {
        val storage = rememberLazyListState()
        val allFolders = rememberSaveable { mutableStateOf(false) }
        remember(page, storage, allFolders) { CleanUpPlaces(page, storage, allFolders) }
    }
}

/** What the page says of a look for copies and pairs; it starts nothing. */
internal fun copiesCheck(
    /** False while the library or its access is not settled. */
    settled: Boolean,
    result: PhotoDnaResult?,
    running: Boolean,
    failed: Boolean,
    pairsFailed: Boolean,
    progress: PhotoDnaProgress?,
    /** Somebody asked for a look, or an earlier one left its results; null until that is known. */
    wanted: Boolean?,
    /** False when only videos may be seen: there are no photos to compare. */
    photos: Boolean
): CopiesCheck {
    // #2744: what the page will show is said from the start, so nothing comes in above the rows later.
    if (!settled) return CopiesCheck(when (wanted) {
        true -> CopiesPhase.RUNNING
        false -> CopiesPhase.UNSTARTED
        null -> CopiesPhase.WAITING
    })
    val checked = progress?.checked ?: 0
    val total = progress?.total ?: 0
    if (result == null) return CopiesCheck(when {
        failed -> CopiesPhase.FAILED
        running || wanted == true -> CopiesPhase.RUNNING
        wanted == null -> CopiesPhase.WAITING
        else -> CopiesPhase.UNSTARTED
    }, checked = checked, total = total)
    val plan = result.plan
    val look = pairsLook(result, running, pairsFailed, photos)
    return CopiesCheck(
        phase = when (look) {
            PairsLook.FAILED -> CopiesPhase.FAILED
            PairsLook.RUNNING -> CopiesPhase.RUNNING
            PairsLook.PARTIAL -> CopiesPhase.PARTIAL
            PairsLook.NO_PHOTOS, PairsLook.DONE -> CopiesPhase.DONE
        },
        extraCopies = plan.exactGroups.sumOf { it.members.size - 1 },
        freeableBytes = plan.exactGroups.sumOf { it.potentialBytes },
        moreCopies = result.deferredFiles > 0,
        pairs = plan.visualPairs.size.takeIf { look != PairsLook.NO_PHOTOS },
        checked = checked, total = total)
}

internal fun LibraryInsights.totals() = CleanUpTotals(
    photos = photos?.count ?: 0, photoBytes = photos?.bytes ?: 0L,
    videos = videos?.count ?: 0, videoBytes = videos?.bytes ?: 0L,
    largest = largest?.count ?: 0, largestBytes = largest?.bytes ?: 0L)

/** ONE-7 (#1222): Collections → Clean up. */
@Composable
internal fun AtlasAppState.CleanUpRoute(
    records: List<MediaRecord>,
    grants: GalleryMediaGrant,
    busy: Boolean,
    planning: PhotoDnaPlanning,
    tokens: PhotoDnaTokens?,
    sorts: PageSorts,
    places: CleanUpPlaces,
    onBack: () -> Unit,
    onPart: (PhotoDnaPart) -> Unit,
    onStorage: () -> Unit,
    onOpenRow: (InsightsRow) -> Unit,
    onDeck: (CleanUpDeck) -> Unit,
    onManageAccess: () -> Unit,
    onAllowAccess: () -> Unit
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var sources by remember { mutableStateOf<CleanUpSources?>(null) }
    val scope = rememberCoroutineScope()
    val opening = remember { arrayOfNulls<Job>(1) }
    val insights = insightsResult?.insights?.takeUnless { it.isEmpty && busy }
    CleanUpPage(
        CleanUpState(
            access = when {
                !grants.hasAny -> CollectionAccess.OFF
                grants.selectionScoped -> CollectionAccess.PARTIAL
                else -> CollectionAccess.FULL
            },
            totals = insights?.totals(), totalsFailed = insightsFailed,
            totalsCurrent = insightsCurrent,
            check = copiesCheck(settled = tokens != null, currentPhotoDna(planning.result, tokens),
                planning.running, planning.failed, planning.pairsFailed, planning.progress,
                wanted = if (planning.asked) true else planning.checkedBefore, photos = grants.somePhotos),
            strip = insightsResult?.strip.orEmpty(),
            // No photos yet says nothing while the library is still being read.
            stripComes = remember(CatalogSourceKey(records)) { records.isEmpty() || hasPhotosOfThreeDays(records) }),
        CleanUpActions(
            onBack = onBack, onPart = onPart,
            onLargest = { insights?.largest?.let(onOpenRow) },
            onOneByOne = { choosing = true },
            onStorage = onStorage,
            onStartCheck = planning::start, onContinueCheck = planning::retry,
            onRetryTotals = { insightsRetry++ },
            onManageAccess = onManageAccess, onAllowAccess = onAllowAccess),
        places.page
    ) { photo, modifier -> MediaPreview(photo, modifier, ContentScale.Crop, 512) }
    if (choosing && grants.hasAny) {
        LaunchedEffect(CatalogSourceKey(records)) {
            sources = withContext(Dispatchers.Default) { cleanUpSources(records) { ensureActive() } }
        }
        CleanUpSourceSheet(sources, onChoose = { source ->
            if (opening[0]?.isActive != true) opening[0] = scope.launch {
                val (order, seed) = sorts.orderOf(source)
                val deck = withContext(Dispatchers.Default) {
                    cleanUpDeck(source, records, order, seed) { ensureActive() }
                }
                choosing = false
                onDeck(deck)
            }
        }, onDismiss = { choosing = false }) { photo, modifier ->
            MediaPreview(photo, modifier, ContentScale.Crop, 256)
        }
    }
}

/** ONE-7 (#1222): Storage, from Clean up or from the "Free up space" of Create. */
@Composable
internal fun AtlasAppState.StorageRoute(
    media: List<MediaRecord>, busy: Boolean, places: CleanUpPlaces, backDescription: String,
    onBack: () -> Unit, onOpenRow: (InsightsRow) -> Unit
) {
    val holder = insightsResult
    LibraryInsightsScreen(
        state = when {
            insightsFailed -> InsightsUiState.Failed(holder?.insights)
            holder == null -> InsightsUiState.Checking
            else -> InsightsUiState.Ready(holder.insights, updating = holder.source !== media || busy)
        },
        onBack = onBack, onOpenRow = onOpenRow, onRetry = { insightsRetry++ },
        backDescription = backDescription, listState = places.storage, allFolders = places.allFolders)
}
