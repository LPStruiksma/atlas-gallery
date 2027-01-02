package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featurecuration.PhotoDnaCopy
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featurecuration.cleanupSize
import nl.atlas.gallery.featureinsights.spokenSize

/** How far the look for copies and pairs is. [WAITING]: not known yet whether there was one before. */
internal enum class CopiesPhase { WAITING, UNSTARTED, RUNNING, PARTIAL, DONE, FAILED }

/** What is known about copies and pairs. Null: that part has no answer yet. */
internal data class CopiesCheck(
    val phase: CopiesPhase,
    val extraCopies: Int? = null,
    val freeableBytes: Long = 0L,
    /** More files wait for another time, so there can be more copies. */
    val moreCopies: Boolean = false,
    /** Null too when no photo may be seen. */
    val pairs: Int? = null,
    val checked: Int = 0,
    val total: Int = 0
) {
    fun copiesLine(locale: Locale = Locale.getDefault()): String? = when {
        extraCopies != null -> numbered(extraCopies, "extra copy", "extra copies", locale) +
            (if (moreCopies) " so far" else "") +
            if (freeableBytes > 0L) ", up to ${cleanupSize(freeableBytes, locale)} to free" else ""
        phase == CopiesPhase.WAITING -> null
        phase == CopiesPhase.UNSTARTED -> NOT_CHECKED
        phase == CopiesPhase.FAILED -> CHECK_FAILED
        else -> countLine(locale) ?: "Checking copies…"
    }

    fun pairsLine(locale: Locale = Locale.getDefault()): String? = when (phase) {
        CopiesPhase.WAITING -> null
        CopiesPhase.UNSTARTED -> NOT_CHECKED
        CopiesPhase.FAILED -> CHECK_FAILED
        CopiesPhase.RUNNING -> countLine(locale)?.takeIf { extraCopies != null } ?: "Checking pairs…"
        CopiesPhase.PARTIAL -> numbered(pairs ?: 0, "pair", "pairs", locale) + " so far"
        CopiesPhase.DONE -> if (pairs == null) PhotoDnaCopy.PAIRS_NO_PHOTOS else numbered(pairs, "pair", "pairs", locale)
    }

    /** How many photos the running look has seen. It stands in the first row without an answer. */
    private fun countLine(locale: Locale): String? = if (phase != CopiesPhase.RUNNING || total <= 0) null
        else NumberFormat.getIntegerInstance(locale).let { "Checking ${it.format(checked)} of ${it.format(total)} photos" }

    val progress: Float? get() = if (total > 0) checked.toFloat() / total else null

    private companion object {
        const val NOT_CHECKED = "Not checked yet"
        const val CHECK_FAILED = "Check failed"
    }
}

private fun numbered(count: Int, one: String, many: String, locale: Locale) =
    NumberFormat.getIntegerInstance(locale).format(count) + " " + if (count == 1) one else many

internal data class CleanUpTotals(
    val photos: Int, val photoBytes: Long, val videos: Int, val videoBytes: Long,
    val largest: Int, val largestBytes: Long
) {
    val empty: Boolean get() = photos + videos == 0
    val countWords: String get() = if (empty) "0 photos and 0 videos" else albumCountWords(photos, videos)
    fun storageLine(locale: Locale = Locale.getDefault()) = listOfNotNull(
        cleanupSize(photoBytes, locale).plus(" in photos").takeIf { photos > 0 },
        cleanupSize(videoBytes, locale).plus(" in videos").takeIf { videos > 0 }).joinToString(", ")
    fun largestLine(locale: Locale = Locale.getDefault()) =
        "${numbered(largest, "file", "files", locale)}, ${cleanupSize(largestBytes, locale)} in total"
}

internal class CleanUpState(
    val access: CollectionAccess,
    /** Null while the library is being added up, or when that failed ([totalsFailed]). */
    val totals: CleanUpTotals?,
    val check: CopiesCheck,
    val totalsFailed: Boolean = false,
    /** Up to three of the newest photos. */
    val strip: List<MediaRecord> = emptyList(),
    /** False while [totals] are those of an earlier library: shown, and said so once adding up again failed. */
    val totalsCurrent: Boolean = true,
    /** Whether [strip] will have its three photos: known before the library is added up. */
    val stripComes: Boolean = true
)

/** What the page can do; every one of them opens something or starts a look, none deletes. */
internal class CleanUpActions(
    val onBack: () -> Unit,
    val onPart: (PhotoDnaPart) -> Unit,
    val onLargest: () -> Unit,
    val onOneByOne: () -> Unit,
    val onStorage: () -> Unit,
    val onStartCheck: () -> Unit,
    /** Continue a look that stopped half way, or try again. */
    val onContinueCheck: () -> Unit,
    val onRetryTotals: () -> Unit,
    val onManageAccess: () -> Unit,
    val onAllowAccess: () -> Unit
)

/**
 * ONE-7 (#1222): "How much space do my pictures take, and where should I start?" The size of the
 * library, then five ways in. Only the first row says what there is to gain, and no tap here
 * deletes anything.
 */
@Composable
internal fun CleanUpPage(
    state: CleanUpState,
    actions: CleanUpActions,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    // One contact strip where there is room; large text and a phone on its side need it for the rows.
    val roomForPhotos = state.access == CollectionAccess.FULL && LocalDensity.current.fontScale < COLLECTION_ROW_STACKS_AT &&
        !atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    AtlasToolPage("Clean up", actions.onBack, listState, "atlas-clean-up-list",
        modifier.testTag("atlas-clean-up"), AtlasHeadline.Page, "Back to Collections") {
        if (state.access == CollectionAccess.OFF) {
            item(key = "access") {
                Text("No access to photos or videos",
                    Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 48.dp, bottom = 12.dp)
                        .testTag("atlas-clean-up-no-access"), style = atlasToolNameStyle())
                AtlasToolPrimary("Allow access", "atlas-clean-up-allow-access", actions.onAllowAccess)
            }
            return@AtlasToolPage
        }
        val check = state.check
        val needsCheck = check.phase == CopiesPhase.UNSTARTED || check.phase == CopiesPhase.PARTIAL ||
            check.phase == CopiesPhase.FAILED
        val empty = state.totals?.empty == true
        // #2744: the rows stand under the same height from the first frame on, whatever comes in there: a finger on
        // its way to one of them met the one above it.
        val photosPlace = roomForPhotos && if (state.totals == null) state.stripComes else state.strip.size == STRIP.size
        if (state.access == CollectionAccess.PARTIAL) item(key = "limited") {
            Text("Selected access only", Modifier.padding(horizontal = AtlasSpace.Gutter).padding(bottom = 4.dp)
                .testTag("atlas-clean-up-limited"),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        totals(state, actions)
        item(key = "totals-rule") { AtlasToolRule() }
        if (state.access == CollectionAccess.PARTIAL) item(key = "manage") {
            // One filled button at most: the look for copies comes first.
            if (needsCheck && !empty) Box(Modifier.heightIn(min = PRIMARY_PLACE), Alignment.CenterStart) {
                TextButton(onClick = actions.onManageAccess,
                    Modifier.padding(start = 4.dp).heightIn(min = AtlasSpace.MinimumTarget)
                        .testTag("atlas-clean-up-manage-access")) { Text("Manage access") }
            } else AtlasToolPrimary("Manage access", "atlas-clean-up-manage-access", actions.onManageAccess)
        }
        if (empty) {
            item(key = "empty") {
                Text("No photos or videos yet", Modifier.padding(horizontal = AtlasSpace.Gutter, vertical = 28.dp)
                    .testTag("atlas-clean-up-empty"), style = atlasToolNameStyle())
            }
            return@AtlasToolPage
        }
        if (photosPlace || needsCheck) item(key = "look") {
            Box(Modifier.fillMaxWidth().heightIn(min = if (photosPlace) PHOTOS_PLACE else 0.dp), Alignment.CenterStart) {
                if (needsCheck) CheckAction(check, actions) else Strip(state.strip, preview)
            }
        }
        // What is being looked for says so in its own row, where the answer comes.
        val looking = AtlasToolProgress(check.progress, "atlas-clean-up-checking")
            .takeIf { check.phase == CopiesPhase.RUNNING }
        tool("exact", "Exact copies", check.copiesLine(), { actions.onPart(PhotoDnaPart.EXACT) },
            progress = looking.takeIf { check.extraCopies == null }, room = LONG_COPIES.copiesLine())
        tool("similar", "Similar photos", check.pairsLine(), { actions.onPart(PhotoDnaPart.SIMILAR) },
            progress = looking.takeIf { check.extraCopies != null }, room = LONG_PAIRS.pairsLine())
        if (state.totals?.largest != 0) tool("largest", "Largest files", state.totals?.largestLine(),
            // Its list ends at a size of this library, so an earlier one opens nothing.
            actions.onLargest, enabled = state.totals != null && state.totalsCurrent, room = LONG_TOTALS.largestLine())
        tool("one-by-one", "Keep or delete, one by one", "Go through an album or a month", actions.onOneByOne)
        tool("storage", "Storage", state.totals?.storageLine(), actions.onStorage, room = LONG_TOTALS.storageLine())
    }
}

/** As high as the strip of photos with the space around it. */
private val PHOTOS_PLACE = 140.dp

/** As high as [AtlasToolPrimary]. */
private val PRIMARY_PLACE = AtlasSpace.MinimumTarget + 24.dp

// About the longest answers, for the lines they take in large letters.
private val LONG_COPIES = CopiesCheck(CopiesPhase.DONE, extraCopies = 9_999, freeableBytes = 99_900_000_000L)
private val LONG_PAIRS = CopiesCheck(CopiesPhase.RUNNING, extraCopies = 0, checked = 99_999, total = 99_999)
private val LONG_TOTALS = CleanUpTotals(photos = 9_999, photoBytes = 99_000_000_000L, videos = 999,
    videoBytes = 900_000_000L, largest = 50, largestBytes = 99_900_000_000L)

private fun LazyListScope.tool(tag: String, name: String, result: String?, onClick: () -> Unit, enabled: Boolean = true,
    progress: AtlasToolProgress? = null, room: String? = null) = item(key = tag) {
    AtlasToolRow(name, result, onClick, Modifier.testTag("atlas-clean-up-$tag"), enabled = enabled,
        progress = progress, resultRoom = room)
}

@Composable
private fun Totals(totals: CleanUpTotals) {
    val size = cleanupSize(totals.photoBytes + totals.videoBytes)
    AtlasToolTotals(size, totals.countWords, "${spokenSize(size)}, ${totals.countWords}", "atlas-clean-up")
}

private fun LazyListScope.totals(state: CleanUpState, actions: CleanUpActions) = item(key = "totals") {
    val totals = state.totals
    if (totals == null) AtlasToolRoom({ Totals(LONG_TOTALS) }) { NoTotals(state, actions) }
    else Column {
        Totals(totals)
        NoTotals(state, actions)
    }
}

/** Instead of the numbers, or under those of an earlier library: that they are being added up, or could not be. */
@Composable
private fun NoTotals(state: CleanUpState, actions: CleanUpActions) {
    val totals = state.totals
    if (state.totalsFailed) Row(Modifier.fillMaxWidth().padding(start = AtlasSpace.Gutter, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Atlas couldn't add up the sizes." + if (totals == null) "" else " These are the last known numbers.",
            Modifier.weight(1f).testTag("atlas-clean-up-totals-failed"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = actions.onRetryTotals, Modifier.heightIn(min = AtlasSpace.MinimumTarget)
            .testTag("atlas-clean-up-totals-retry")) { Text("Try again") }
    } else if (totals == null) AtlasToolWorking("Adding up the sizes", null, "atlas-clean-up-totals-checking")
}

/** The one thing to do about the look: begin it, go on with it or try it again. */
@Composable
private fun CheckAction(check: CopiesCheck, actions: CleanUpActions) = Column {
    when (check.phase) {
        CopiesPhase.WAITING, CopiesPhase.RUNNING, CopiesPhase.DONE -> Unit
        CopiesPhase.UNSTARTED -> AtlasToolPrimary("Start checking", "atlas-clean-up-start", actions.onStartCheck)
        CopiesPhase.PARTIAL -> {
            AtlasToolNote("${numbered(check.checked, "photo", "photos", Locale.getDefault())} checked, " +
                "${NumberFormat.getIntegerInstance().format(check.total - check.checked)} left", "atlas-clean-up-partial")
            AtlasToolPrimary("Continue checking", "atlas-clean-up-continue", actions.onContinueCheck)
        }
        CopiesPhase.FAILED -> {
            AtlasToolNote(if (check.extraCopies == null) "Atlas couldn't check for copies or pairs."
                else "Atlas couldn't check for pairs.", "atlas-clean-up-failed")
            AtlasToolPrimary("Try again", "atlas-clean-up-retry", actions.onContinueCheck)
        }
    }
}

/** The widths of the three photos, the first one widest. */
private val STRIP = listOf(1.84f, 1.12f, 1f)

/** The newest photos, or their places while the library is still being added up. */
@Composable
private fun Strip(photos: List<MediaRecord>, preview: @Composable (MediaRecord, Modifier) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(top = 12.dp, bottom = 8.dp)
        .height(120.dp).clearAndSetSemantics { testTag = "atlas-clean-up-strip" + if (photos.isEmpty()) "-place" else "" },
    horizontalArrangement = Arrangement.spacedBy(2.dp)
) {
    STRIP.forEachIndexed { index, width ->
        val tile = Modifier.weight(width).fillMaxHeight().clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        val photo = photos.getOrNull(index)
        if (photo != null) preview(photo, tile) else Box(tile)
    }
}
