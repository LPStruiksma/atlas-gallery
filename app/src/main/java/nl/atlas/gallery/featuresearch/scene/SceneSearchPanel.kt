package nl.atlas.gallery.featuresearch.scene

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featurevisual.nls.query.SceneQueryNormalizer
import nl.atlas.gallery.featurevisual.nls.tokenizer.TokenizerSetupState

/** The explicit, one-time language file download (#1263): what the panel shows. */
data class SceneLanguageFile(val state: TokenizerSetupState, val totalBytes: Long)

/** What the panel's buttons do; the host owns every effect. */
class SceneSearchActions(
    val onDownload: () -> Unit = {},
    val onCancelDownload: () -> Unit = {},
    val onNotNow: () -> Unit = {},
    val onOpenLibraryStatus: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onFeedback: () -> Unit = {}
)

/**
 * NLS-3C (#248): the one line or card above the Search results that says what
 * scene search is doing. Nothing at rest, one quiet row with results, one card
 * for a step the user has to take. Uses the shared message surface (AtlasMessage's
 * shape and colours), so Search keeps one message channel.
 *
 * [indexProgress] is (done, total) of the visual index while it is still reading.
 */
@Composable
fun SceneSearchPanel(
    state: SceneSearchState,
    languageFile: SceneLanguageFile,
    actions: SceneSearchActions,
    modifier: Modifier = Modifier,
    indexProgress: Pair<Int, Int>? = null,
    /** "Not now" was tapped for this Search visit: no setup card, lexical only. */
    setupDeclined: Boolean = false,
    /** The results stand in the order the search ranked them in, not in another one the user chose (#177). */
    ranked: Boolean = true,
    /** Null: the arc climbs on its own. A still frame (JVM renders) passes a fixed point. */
    searchingProgress: Float? = null,
    /** The results line for this many scenes, on a page that does not show photos. */
    found: ((Int) -> String)? = null,
    /** Photos the words found themselves stand under this: an offer leaves room for them. */
    matches: Boolean = false
) {
    val padded = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    when (state) {
        SceneSearchState.Idle -> Unit
        is SceneSearchState.Rejected -> if (state.reason == SceneQueryNormalizer.RejectionReason.TOO_LONG) {
            SceneCard(padded, "That's too long to search by scene",
                "Try a shorter description, like \u201cdog on the beach\u201d.")
        }
        is SceneSearchState.Searching -> Row(padded.heightIn(min = AtlasSpace.MinimumTarget)
            .testTag("atlas-scene-searching"), verticalAlignment = Alignment.CenterVertically) {
            AtlasLoadingArc(progress = searchingProgress, tag = "atlas-scene-progress")
            Spacer(Modifier.width(12.dp))
            Text("Looking for \u201c${state.query}\u201d\u2026", Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is SceneSearchState.Unavailable -> when (state.problem) {
            SceneSearchProblem.NEEDS_LANGUAGE_FILE ->
                if (!setupDeclined) LanguageFileCard(padded, languageFile, actions, matches)
            SceneSearchProblem.INDEX_OFF -> SceneCard(padded,
                "Search by what\u2019s in your photos",
                "Turn on Search by what is in a photo in Settings. Atlas looks at your photos on this phone only.",
                primary = "Open settings" to actions.onOpenLibraryStatus,
                tag = "atlas-scene-index-off")
            SceneSearchProblem.INDEX_NOT_READY -> SceneCard(padded,
                "Atlas is still looking at your photos",
                indexProgress?.let { (done, total) ->
                    "${count(done)} of ${count(total)} done. Scene results appear as it goes."
                } ?: "Scene results appear as it goes.",
                progress = indexProgress?.let { (done, total) ->
                    if (total > 0) done.toFloat() / total else null
                },
                tag = "atlas-scene-index-building")
            SceneSearchProblem.MODEL_MISMATCH -> SceneCard(padded,
                "Atlas needs a fresh look at your photos",
                "This version of Atlas reads photos differently. Turn Search by what is in a photo off and on in Settings.",
                primary = "Open settings" to actions.onOpenLibraryStatus,
                tag = "atlas-scene-model-mismatch")
        }
        is SceneSearchState.Stopped -> SceneCard(padded,
            when {
                state.reason.startsWith("REVOKED") -> "Scene results were cleared"
                state.reason == "STALE" -> "Your photos changed while searching"
                else -> "Scene search stopped"
            },
            when {
                state.reason.startsWith("REVOKED") -> "Photo access changed. Reason: ${state.reason}"
                else -> "Reason: ${state.reason}"
            },
            primary = "Search again" to actions.onRetry,
            tag = "atlas-scene-stopped")
        is SceneSearchState.Failed -> SceneCard(padded, "Scene search didn\u2019t work",
            state.cause.toString(),
            primary = "Try again" to actions.onRetry,
            tag = "atlas-scene-failed")
        is SceneSearchState.Results -> Row(padded.heightIn(min = AtlasSpace.MinimumTarget)
            .testTag("atlas-scene-results-line"), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.tiles.isEmpty()) "No scenes match \u201c${state.query}\u201d"
                else found?.invoke(state.tiles.size)
                    ?: ("${count(state.tiles.size)} scene ${if (state.tiles.size == 1) "match" else "matches"}" +
                        if (ranked) ", best first" else ""),
                // Wraps at 200 % font rather than cutting the count off (preflight review).
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // The notes are about single photos.
            if (found == null) TextButton(onClick = actions.onFeedback,
                modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-scene-feedback")) { Text("Not right?") }
        }
    }
}

@Composable
private fun LanguageFileCard(
    modifier: Modifier, file: SceneLanguageFile, actions: SceneSearchActions, matches: Boolean
) {
    // A cancelled download is back to "not downloaded", not a failure to explain.
    val setup = file.state.let {
        if (it is TokenizerSetupState.Failed && it.cause is java.util.concurrent.CancellationException)
            TokenizerSetupState.Absent else it
    }
    // The whole offer pushes the photos the words did find down behind the search bar, on an upright
    // phone with normal text too (#180, #2643). It is short over them, until the user asks for the rest.
    var whole by rememberSaveable { mutableStateOf(false) }
    // Opened by a tap, the offer comes up to where its buttons are free of the search bar, which the page runs under.
    // One too tall to stand whole between the page's head and the bar (large text) stays: it reads from its first line.
    var opened by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val reveal = remember { BringIntoViewRequester() }
    val bar = with(LocalDensity.current) { LocalAtlasBottomChrome.current.toPx() }
    val room = LocalWindowInfo.current.containerSize.height - with(LocalDensity.current) { PAGE_HEAD.toPx() } - bar
    LaunchedEffect(opened, size, bar, room) {
        if (opened && size != IntSize.Zero && size.height <= room)
            reveal.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height + bar))
    }
    when (setup) {
        TokenizerSetupState.Absent, TokenizerSetupState.Ready -> if (matches && !whole)
            ShortOffer(modifier, onNotNow = actions.onNotNow, onMore = {
                whole = true
                opened = true
            })
        else SceneCard(Modifier.bringIntoViewRequester(reveal).onSizeChanged { size = it }.then(modifier),
            OFFER,
            "Describe a moment, like \u201cMila on Daan\u2019s shoulders\u201d. Atlas needs a " +
                "${megabytes(file.totalBytes)} language file once. It downloads from Google and stays " +
                "on this phone; your photos and searches never leave it.",
            primary = "Download" to actions.onDownload,
            secondary = "Not now" to actions.onNotNow,
            tag = "atlas-scene-language-file")
        is TokenizerSetupState.Downloading -> SceneCard(modifier,
            "Downloading the language file\u2026",
            "${megabytes(setup.bytes)} of ${megabytes(file.totalBytes)}",
            progress = if (file.totalBytes > 0) setup.bytes.toFloat() / file.totalBytes else null,
            secondary = "Cancel" to actions.onCancelDownload,
            tag = "atlas-scene-language-downloading")
        is TokenizerSetupState.Failed -> SceneCard(modifier,
            "The language file didn\u2019t download",
            setup.cause.toString(),
            primary = "Try again" to actions.onDownload,
            secondary = "Not now" to actions.onNotNow,
            tag = "atlas-scene-language-failed")
    }
}

/** The status bar and the header that stays on top of a page's photos. */
private val PAGE_HEAD = 104.dp

private const val OFFER = "Search by what\u2019s in your photos"

/**
 * The offer on one line, for every line more pushes the photos found towards the search bar (#2643): its name
 * opens the whole of it, with what it costs and where it comes from, before any download.
 */
@Composable
private fun ShortOffer(modifier: Modifier, onNotNow: () -> Unit, onMore: () -> Unit) {
    Surface(modifier.widthIn(max = 600.dp).testTag("atlas-scene-language-offer"), shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = AtlasSpace.MinimumTarget)
                .clickable(role = Role.Button, onClick = onMore)
                .semantics { contentDescription = "More about search by what\u2019s in your photos" }
                .padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(OFFER, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge)
                Icon(Icons.Filled.ExpandMore, contentDescription = null, Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onNotNow, Modifier.heightIn(min = AtlasSpace.MinimumTarget),
                contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Not now") }
        }
    }
}

@Composable
private fun SceneCard(
    modifier: Modifier,
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>? = null,
    secondary: Pair<String, () -> Unit>? = null,
    progress: Float? = null,
    tag: String = "atlas-scene-card"
) {
    Surface(modifier.widthIn(max = 600.dp).testTag(tag), shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite }) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.padding(top = 4.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress != null) {
                Spacer(Modifier.padding(top = 10.dp))
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth())
            }
            if (primary != null || secondary != null) {
                // With large text the two do not fit side by side: then under each other, never cut mid-word.
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    secondary?.let { (label, onClick) ->
                        TextButton(onClick, Modifier.heightIn(min = AtlasSpace.MinimumTarget)) { Text(label) }
                    }
                    primary?.let { (label, onClick) ->
                        Button(onClick, Modifier.heightIn(min = AtlasSpace.MinimumTarget)) { Text(label) }
                    }
                }
            }
        }
    }
}

/** What "Not right?" opens: explicit, opt-in, on-device notes (#231). */
sealed interface SceneFeedbackUi {
    data object Closed : SceneFeedbackUi
    /** Asking for consent first. */
    data object Consent : SceneFeedbackUi
    data class Choices(val notes: Int) : SceneFeedbackUi
    /** Tapping tiles marks them as not fitting; [marked] are URIs. */
    data class Marking(val marked: Set<String>) : SceneFeedbackUi
    data class Done(val message: String) : SceneFeedbackUi
}

class SceneFeedbackActions(
    val onAgree: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onMarkWrong: () -> Unit = {},
    val onMissing: () -> Unit = {},
    val onClearNotes: () -> Unit = {},
    val onTurnOff: () -> Unit = {},
    val onMarkingDone: () -> Unit = {}
)

/** Inline under the results line: no dialog, no new screen. */
@Composable
fun SceneFeedbackPanel(ui: SceneFeedbackUi, actions: SceneFeedbackActions, modifier: Modifier = Modifier) {
    val padded = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    when (ui) {
        SceneFeedbackUi.Closed -> Unit
        SceneFeedbackUi.Consent -> SceneCard(padded, "Help Atlas learn",
            "Atlas can keep a private note of searches that went wrong, scrambled and on this phone " +
                "only, for 30 days. You can clear it any time.",
            primary = "Turn on" to actions.onAgree, secondary = "Cancel" to actions.onClose,
            tag = "atlas-scene-feedback-consent")
        is SceneFeedbackUi.Choices -> Surface(padded.widthIn(max = 600.dp).testTag("atlas-scene-feedback-choices"),
            shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(vertical = 6.dp)) {
                FeedbackRow("A photo here doesn\u2019t fit", "atlas-scene-mark-wrong", actions.onMarkWrong)
                FeedbackRow("A photo I meant is missing", "atlas-scene-missing", actions.onMissing)
                FeedbackRow(if (ui.notes == 0) "No notes kept" else
                    "Clear my ${count(ui.notes)} ${if (ui.notes == 1) "note" else "notes"}",
                    "atlas-scene-clear-notes", actions.onClearNotes, enabled = ui.notes > 0)
                FeedbackRow("Stop keeping notes", "atlas-scene-notes-off", actions.onTurnOff)
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(actions.onClose, Modifier.heightIn(min = AtlasSpace.MinimumTarget)) { Text("Close") }
                }
            }
        }
        is SceneFeedbackUi.Marking -> Row(padded.heightIn(min = AtlasSpace.MinimumTarget)
            .testTag("atlas-scene-marking"), verticalAlignment = Alignment.CenterVertically) {
            Text(if (ui.marked.isEmpty()) "Tap the photos that don\u2019t fit"
                else "${count(ui.marked.size)} marked",
                Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Button(actions.onMarkingDone, Modifier.heightIn(min = AtlasSpace.MinimumTarget)) { Text("Done") }
        }
        is SceneFeedbackUi.Done -> Row(padded.heightIn(min = AtlasSpace.MinimumTarget)
            .testTag("atlas-scene-feedback-done"), verticalAlignment = Alignment.CenterVertically) {
            Text(ui.message, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(actions.onClose, Modifier.heightIn(min = AtlasSpace.MinimumTarget)) { Text("OK") }
        }
    }
}

@Composable
private fun FeedbackRow(label: String, tag: String, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick, Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget).testTag(tag),
        enabled = enabled) {
        Text(label, Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodyLarge)
    }
}

private fun count(value: Int): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

private fun megabytes(bytes: Long): String =
    String.format(Locale.getDefault(), "%.1f MB", bytes / 1_000_000.0)
