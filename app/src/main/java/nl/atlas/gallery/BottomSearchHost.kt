package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasTabPillHeight
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.SearchHistoryController
import nl.atlas.gallery.featuresearch.SearchHistorySnackbarHost

/**
 * BRAND-L7 (#660): MainActivity's search bar above the slab. The sphere opens
 * the current screen's own search in it.
 *
 * Another [page] or another photo [grants] closes it as its own Close would
 * (the query is cleared, so no filter is left that nobody can see). The
 * selection bar and an open photo only hide it: both belong to the filtered
 * results, and the bar comes back afterwards with the query its screen kept.
 * A new library version is not another page: main already resets the text it
 * must reset. [photoOpen] keeps Back with the photo while the filtered screen
 * is already mounted under it.
 *
 * A rotation keeps the search text of Pictures and folders (ROT-1), so it
 * keeps the bar that shows it.
 */
@Composable
internal fun rememberBottomSearch(
    rotation: RotationRoutes, page: String, grants: GalleryMediaGrant, photoOpen: Boolean
): AtlasBottomSearchState {
    val state = remember { AtlasBottomSearchState(reopen = rotation.bottomSearchOpen) }
    val place = page to grants
    var shownPlace by remember { mutableStateOf(place) }
    // #1174: at once, before the new page's header asks whether it was being typed in.
    if (shownPlace != place) state.headerTyping = false
    LaunchedEffect(place) {
        if (shownPlace != place) {
            shownPlace = place
            state.dismissForRoute()
        }
    }
    val kept = state.open || state.reopening
    SideEffect {
        if (grants.hasAny) rotation.bottomSearchOpen = kept
        state.covered = photoOpen
    }
    return state
}

/**
 * The bar's no-results sentence while changed words or chips are still being read ([pending]): the last
 * one stays, so the bar and its "Search whole library" button keep their height under the thumb
 * instead of leaving and coming back with every letter.
 */
@Composable
internal fun steadyNoMatchText(
    text: String?,
    pending: Boolean,
    /** #1920: the search it belongs to; another page never starts with the last one's sentence. */
    page: Any? = null
): String? {
    val last = remember(page) { arrayOfNulls<String>(1) }
    if (!pending) last[0] = text
    return last[0]
}

/**
 * The full suite's entry points in every bar (#175), handed off to the
 * existing flows: Search by face, Find similar, and the Search tab's filters.
 * The first two get the page they were tapped on and stay inside it (#181);
 * null where the page is no place to search in, and the whole library is searched.
 */
@Composable
internal fun BottomSearchEntryActions(
    state: AtlasBottomSearchState, onFaces: (SearchInside?) -> Unit, onPicture: (SearchInside?) -> Unit,
    onDetails: () -> Unit
) {
    val faces by rememberUpdatedState(onFaces)
    val picture by rememberUpdatedState(onPicture)
    val details by rememberUpdatedState(onDetails)
    val actions = remember {
        listOf(
            AtlasBottomSearchState.EntryAction("Faces", "atlas-bottom-search-faces", true) { faces(it) },
            AtlasBottomSearchState.EntryAction("With a picture", "atlas-bottom-search-picture", true) { picture(it) },
            AtlasBottomSearchState.EntryAction("Details", "atlas-bottom-search-details") { details() }
        )
    }
    SideEffect { state.entryActions = actions }
}

/** Undo for history actions, above whatever is lowest: the slab, the open bar, or the keyboard under it. */
@Composable
internal fun BottomSearchHistorySnackbar(
    history: SearchHistoryController, state: AtlasBottomSearchState, slabShown: Boolean, modifier: Modifier
) {
    val bar = if (state.open) with(LocalDensity.current) { state.barHeightPx.toDp() } else 0.dp
    val slab = if (slabShown) AtlasTabPillHeight + 22.dp else 8.dp
    val slabRides = state.open && !atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    SearchHistorySnackbarHost(history, modifier, bottomClearance = slab + bar,
        keyboardClearance = bar + if (slabRides) slab else 8.dp)
}
