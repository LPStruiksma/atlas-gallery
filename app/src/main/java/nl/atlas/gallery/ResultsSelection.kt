package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featuredesign.AtlasTabPillHeight
import nl.atlas.gallery.featuredesign.atlasHeaderBar
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featureorganization.SamsungSelectionTopBar
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featureorganization.toggleAll

/*
 * SELECT-2 (#1187): long-press, drag and "All" on search results.
 *
 * There is one selection in the app, Photos' GalleryBatchSelection, with one top bar and one
 * action pill. A result list gets a ResultsSelection: that same selection, bound to the exact
 * list on screen. Nothing here chooses, limits or changes photos in its own way.
 */

/** Where a result list's selection lives; it never carries over to another place. */
internal object ResultsPlace {
    const val FACE = "face"
    const val SIMILAR = "similar"
    const val SEARCH = "search"
    /** The Hidden page (HIDE-1 #585): not found by a question, but a list of its own in the same way. */
    const val HIDDEN = "hidden"
    fun person(id: Long) = "person:$id"

    /**
     * The result list on screen, or null when the shown page is not one. An open face or similar
     * search covers the page under it, also while it has no results to select.
     */
    fun of(
        faceOpen: Boolean, faceResults: Boolean, similarOpen: Boolean, similarResults: Boolean,
        personId: Long?, searching: Boolean, hiddenPage: Boolean = false
    ): String? = when {
        similarOpen -> SIMILAR.takeIf { similarResults }
        faceOpen -> FACE.takeIf { faceResults }
        personId != null -> person(personId)
        hiddenPage -> HIDDEN
        else -> SEARCH.takeIf { searching }
    }

    /**
     * The rotation snapshot's scope. It takes the album-path slot, so a selection in one result
     * list can never be restored onto an album, Pictures or another result list.
     */
    fun scopePath(place: String): String = "atlas-results:$place"
}

/**
 * Where a selection is made: Pictures (all null), an album, an open person page (SELECT-P1 #1747)
 * or a result list. The app compares the selection's home with the place on screen, so a
 * selection never acts on photos of another page.
 */
internal data class SelectionHome(
    val album: AlbumRoute? = null, val personOpening: Long? = null, val results: String? = null
) {
    /** Outside Pictures and albums the page itself says that it selects. */
    val hosted: Boolean get() = personOpening != null || results != null

    /** The rotation snapshot's scope: the album's folder, or the page that takes its place. */
    val scopePath: String? get() = results?.let(ResultsPlace::scopePath)
        ?: personOpening?.let(::personSelectionScopePath) ?: album?.relativePath
}

/**
 * The app's one selection as a result list sees it: made anew for each frame, for the exact list
 * that frame shows. [list] holds only what is on screen (found, loaded, allowed and not hidden),
 * so that is all "All" and a drag can reach. While the list, the library or the photo access has
 * moved on, or an action runs, nothing changes.
 */
class ResultsSelection(
    private val list: List<MediaRecord>,
    private val epoch: Long,
    /** The selection made in this place, or null while nothing is being selected. */
    private val current: () -> GalleryBatchSelection?,
    /** Live: the photo access is current and no action is running. */
    private val allowed: () -> Boolean,
    private val onChange: (GalleryBatchSelection?) -> Unit,
    /** A list drawn outside the app's scaffold reports what it shows, narrowed by its own search. */
    private val onShown: (List<MediaRecord>?) -> Unit = {}
) {
    val selecting: Boolean get() = current() != null

    /** The chosen photos' keys, or null while nothing is being selected. */
    val uris: Set<String>? get() = current()?.uris
    val count: Int get() = current()?.count ?: 0
    val allSelected: Boolean get() = list.isNotEmpty() && count >= list.size
    val canChange: Boolean get() = allowed()

    /** A long press or a drag: starts selecting, or replaces what was chosen. */
    fun select(uris: Set<String>) {
        if (!allowed()) return
        val now = current()
        if (now == null) GalleryBatchSelection.of(list, epoch, uris)?.let(onChange)
        else if (now.isCurrentFor(list, epoch, true)) onChange(now.replaced(uris))
    }

    /** "Select" in the menu (#1212): selecting, with nothing chosen yet. */
    fun begin() {
        if (allowed() && list.isNotEmpty() && current() == null) GalleryBatchSelection.empty(list, epoch)?.let(onChange)
    }

    /** A tap while selecting. Samsung: letting go of the last photo keeps the mode open. */
    fun toggle(media: MediaRecord) = change { it.toggledKeepingMode(media) }

    /** "All": every photo of this result list, or none of them. */
    fun toggleAll() = change { now -> now.replaced(toggleAll(list.size, now.uris) { list.getOrNull(it)?.uri }) }

    fun end() = onChange(null)

    fun shown(records: List<MediaRecord>?) = onShown(records)

    private fun change(next: (GalleryBatchSelection) -> GalleryBatchSelection) {
        val now = current()
        if (now != null && allowed() && now.isCurrentFor(list, epoch, true)) onChange(next(now))
    }
}

/** Reports the list a face or similar result page shows, and that it is gone when the page goes. */
@Composable
internal fun ReportShownResults(selection: ResultsSelection?, records: List<MediaRecord>?) {
    val report by rememberUpdatedState(selection)
    SideEffect { report?.shown(records) }
    DisposableEffect(Unit) { onDispose { report?.shown(null) } }
}

/** Photos' selection top bar for a result list: one row, since the page keeps its own headline. */
@Composable
internal fun ResultsSelectionTopBar(selection: ResultsSelection, modifier: Modifier = Modifier) =
    SamsungSelectionTopBar(count = selection.count, allSelected = selection.allSelected,
        onToggleAll = selection::toggleAll, modifier = modifier, enabled = selection.canChange, headline = false)

/** The same bar over the bar of a page header that leaves with the photos ([atlasHeaderBar]). */
@Composable
internal fun ResultsSelectionOverHeader(selection: ResultsSelection) = ResultsSelectionTopBar(selection,
    Modifier.atlasHeaderBar(overBar = true).background(MaterialTheme.colorScheme.background))

/**
 * The selection top bar takes the place of the row right above the photos, [resting], at the height
 * that row had: the photos under the finger that started the selection do not move.
 */
@Composable
internal fun SelectionBarInPlace(selection: ResultsSelection?, resting: @Composable () -> Unit) {
    val selecting = selection?.selecting == true
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        // While selecting the row is measured, not placed: it cannot be seen, touched or read out, but its
        // height is right also on a page that comes back from the folder picker or a rotation.
        Box(if (!selecting) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().clearAndSetSemantics {}
            .layout { row, limits -> row.measure(limits).let { layout(it.width, it.height) {} } }) { resting() }
        if (selecting) ResultsSelectionTopBar(selection)
    }
}

/**
 * Search controls above a list that is selecting: they stay in place and readable, greyed, and take
 * no touch, so the query cannot change under the selection. TalkBack hears one disabled item.
 */
internal fun Modifier.restsWhileSelecting(selecting: Boolean, name: String = "Search"): Modifier =
    if (!selecting) this
    else alpha(RESTING_CONTROLS_ALPHA)
        .clearAndSetSemantics { contentDescription = name; disabled() }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }

/** The keyboard goes away once a selection starts, and does not come back by itself. */
@Composable
internal fun KeyboardLeavesForSelection(selecting: Boolean) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(selecting) {
        if (selecting) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }
}

/**
 * One photo of a result list: a tap opens it, or toggles it while selecting. The long press by
 * touch belongs to the grid (gridSelection); TalkBack gets the same start as an action here.
 */
internal fun Modifier.resultTile(
    selection: ResultsSelection?, media: MediaRecord?, name: String? = media?.name, onOpen: () -> Unit
): Modifier {
    if (selection == null || media == null) return clickable(onClick = onOpen)
    val selecting = selection.selecting
    return semantics {
        if (selecting) selected = media.uri in selection.uris.orEmpty()
        else onLongClick("Select $name") { selection.select(setOf(media.uri)); true }
    }.clickable(onClickLabel = if (selecting) "Select $name" else null) {
        if (selection.selecting) selection.toggle(media) else onOpen()
    }
}

/**
 * What the action pill covers at the bottom of a page drawn outside the app's scaffold: as high as it
 * stands there, which grows with large text and with the line that says how many Share takes.
 */
@Composable
internal fun selectionPillRoom(selection: ResultsSelection?): Dp =
    if (selection?.selecting == true) maxOf(LocalPillRoom.current, AtlasTabPillHeight + 16.dp) else 0.dp

/** The measured height of the pill of [ResultsSelectionLayer], without the navigation bar under it. */
private val LocalPillRoom = compositionLocalOf { 0.dp }

/**
 * Search by face and Find similar take the place of the app's scaffold: this puts the scaffold's
 * action pill and its message line over them. The two are never on screen together, so a result
 * still shows in one place only.
 */
@Composable
internal fun ResultsSelectionLayer(
    selecting: Boolean, messages: SelectionResultMessages, onRetryLocation: () -> Unit,
    /** The scaffold's other lines under [messages]: a running batch, an Undo. */
    lines: @Composable () -> Unit, pill: @Composable () -> Unit, content: @Composable () -> Unit
) = Box(Modifier.fillMaxSize()) {
    var pillHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val underPill = WindowInsets.navigationBars.getBottom(density)
    CompositionLocalProvider(LocalPillRoom provides with(density) { (pillHeight - underPill).coerceAtLeast(0).toDp() },
        content = content)
    Column(Modifier.align(Alignment.BottomCenter)) {
        Column(if (selecting) Modifier else Modifier.navigationBarsPadding()) {
            SelectionResultSnackbarHost(messages, onRetryLocation = onRetryLocation)
            lines()
        }
        if (selecting) Box(Modifier.onSizeChanged { pillHeight = it.height }) { pill() }
    }
}

private const val RESTING_CONTROLS_ALPHA = 0.38f
