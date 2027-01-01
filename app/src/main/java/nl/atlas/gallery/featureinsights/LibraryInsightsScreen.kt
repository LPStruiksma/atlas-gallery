package nl.atlas.gallery.featureinsights

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featurecuration.cleanupSize
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasToolGroup
import nl.atlas.gallery.featuredesign.AtlasToolPage
import nl.atlas.gallery.featuredesign.AtlasToolRow
import nl.atlas.gallery.featuredesign.AtlasToolRule
import nl.atlas.gallery.featuredesign.AtlasToolTotals
import nl.atlas.gallery.featuredesign.atlasToolNameStyle

/** What the screen shows; the host computes it off the main thread from the catalogue snapshot. */
sealed interface InsightsUiState {
    /** First computation and nothing cached: a nonblocking "checking" cue, never an invented total. */
    data object Checking : InsightsUiState

    /** [updating] keeps the last good numbers on screen while a newer snapshot is read. */
    data class Ready(val insights: LibraryInsights, val updating: Boolean = false) : InsightsUiState

    /** [lastKnown] is shown, labelled, when an earlier snapshot exists. */
    data class Failed(val lastKnown: LibraryInsights? = null) : InsightsUiState
}

/** How many folders the first view lists before "All folders". */
internal const val INSIGHTS_TOP_FOLDERS = 3

/**
 * ONE-7 (#1222): Storage, the fifth way in of Clean up (INSIGHT-1 #587 gave it its numbers). What
 * the library takes by folder, type and year. A row opens exactly the files it counted, largest
 * first.
 */
@Composable
fun LibraryInsightsScreen(
    state: InsightsUiState,
    onBack: () -> Unit,
    onOpenRow: (InsightsRow) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    backDescription: String = "Back to Clean up",
    listState: LazyListState = rememberLazyListState(),
    /** Whether every folder is listed; the host keeps it while a folder's grid is open. */
    allFolders: MutableState<Boolean> = rememberSaveable { mutableStateOf(false) },
    locale: Locale = Locale.getDefault()
) {
    var all by allFolders
    val shown = when (state) {
        is InsightsUiState.Ready -> state.insights.takeUnless { state.updating && it.isEmpty }
        is InsightsUiState.Failed -> state.lastKnown
        InsightsUiState.Checking -> null
    }
    AtlasToolPage("Storage", onBack, listState, "atlas-insights-list", modifier.testTag("atlas-insights-screen"),
        backDescription = backDescription) {
        if (shown == null && state !is InsightsUiState.Failed) {
            working("Checking your library", "atlas-insights-checking")
            return@AtlasToolPage
        }
        if (shown != null) item(key = "summary") {
            val size = cleanupSize(shown.totalBytes, locale)
            val count = if (shown.isEmpty) "0 photos and 0 videos"
                else albumCountWords(shown.photos?.count ?: 0, shown.videos?.count ?: 0)
            AtlasToolTotals(size, count, "${spokenSize(size)}, $count", "atlas-insights")
        }
        item(key = "summary-rule") { AtlasToolRule() }
        if (state is InsightsUiState.Failed) item(key = "failed") { InsightsFailure(shown != null, onRetry) }
        if (shown == null) return@AtlasToolPage
        if (state is InsightsUiState.Ready && state.updating) working("Updating library", "atlas-insights-updating")
        if (shown.isEmpty) {
            item(key = "empty") {
                Text("No photos or videos yet", Modifier.padding(horizontal = AtlasSpace.Gutter, vertical = 28.dp)
                    .testTag("atlas-insights-empty"), style = atlasToolNameStyle())
            }
            return@AtlasToolPage
        }
        heading("Folders")
        val folders = if (all) shown.folders else shown.folders.take(INSIGHTS_TOP_FOLDERS)
        items(folders, key = { "folder:" + it.scope.encode() }) { InsightsRowItem(it, onOpenRow, locale) }
        if (shown.folders.size > INSIGHTS_TOP_FOLDERS) item(key = "all-folders") {
            AllFoldersRow(all, shown.folders.size, locale) { all = !all }
        }
        heading("Types")
        items(shown.types, key = { "type:" + it.scope.encode() }) {
            InsightsRowItem(it, onOpenRow, locale, more = if (it === shown.videos) shown.playingTime else null)
        }
        heading("Years")
        items(shown.years, key = { "year:" + it.scope.encode() }) { InsightsRowItem(it, onOpenRow, locale) }
    }
}

/** "19 h 24 min", or "at least 19 h 24 min" when some videos have no length. */
private val LibraryInsights.playingTime: String? get() =
    insightsDuration(videoDurationMillis)?.let { if (videoDurationExact) it else "at least $it" }

private fun LazyListScope.heading(title: String) = item(key = "heading:$title") {
    AtlasToolGroup(title, "atlas-insights-heading-$title")
}

private fun LazyListScope.working(text: String, tag: String) = item(key = tag) {
    Row(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget).padding(horizontal = AtlasSpace.Gutter)
        .semantics(mergeDescendants = true) {}.testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        AtlasLoadingArc(progress = null, size = 28.dp, tag = "$tag-arc")
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InsightsRowItem(row: InsightsRow, onOpen: (InsightsRow) -> Unit, locale: Locale, more: String? = null) {
    val count = row.countWords(locale)
    val size = cleanupSize(row.bytes, locale)
    val tail = if (more == null) "" else ", $more"
    AtlasToolRow(row.label, "$count, $size$tail", { onOpen(row) },
        // One TalkBack stop per row, with the whole path of a folder.
        Modifier.testTag("atlas-insights-row").clearAndSetSemantics {
            contentDescription = "${row.fullPath?.trimEnd('/') ?: row.label}, $count, ${spokenSize(size)}$tail, " +
                "opens largest files first"
            role = Role.Button
            onClick(label = "Open largest files first") { onOpen(row); true }
        }, nameTag = "atlas-insights-row-label", nameMaxLines = 2)
}

/** "42 photos", "3 videos", or "9,020 files" where there are both. */
internal fun InsightsRow.countWords(locale: Locale): String = when (videos) {
    0 -> countText(count, "photo", "photos", locale)
    count -> countText(count, "video", "videos", locale)
    else -> countText(count, "file", "files", locale)
}

@Composable
private fun AllFoldersRow(expanded: Boolean, folderCount: Int, locale: Locale, onToggle: () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .clickable(role = Role.Button, onClick = onToggle).testTag("atlas-insights-all-folders")
        .padding(horizontal = AtlasSpace.Gutter), verticalAlignment = Alignment.CenterVertically) {
        Text(if (expanded) "Fewer folders" else "All ${NumberFormat.getIntegerInstance(locale).format(folderCount)} folders",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    AtlasToolRule()
}

@Composable
private fun InsightsFailure(lastKnown: Boolean, onRetry: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 14.dp).testTag("atlas-insights-error")) {
    Text("Atlas couldn't add up the sizes." + if (lastKnown) " These are the last known numbers." else "",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    AtlasQuietAction("Try again", onRetry, Modifier.fillMaxWidth().padding(top = 12.dp), tag = "atlas-insights-retry")
}

internal fun countText(count: Int, one: String, many: String, locale: Locale): String =
    NumberFormat.getIntegerInstance(locale).format(count) + " " + if (count == 1) one else many

/** "25,4 GB" → "25,4 gigabytes" for TalkBack. */
internal fun spokenSize(size: String): String = size
    .replace(" KB", " kilobytes").replace(" MB", " megabytes")
    .replace(" GB", " gigabytes").replace(" TB", " terabytes")
