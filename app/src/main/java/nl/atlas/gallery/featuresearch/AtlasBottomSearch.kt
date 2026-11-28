package nl.atlas.gallery.featuresearch

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** BRAND-L7 (#660): the bar grows from the sphere over this long (Quiet Frame v3). */
const val ATLAS_BOTTOM_SEARCH_GROW_MS = 200

/**
 * BRAND-L7 (#660, Quiet Frame v3 Structure 4): the slab's search sphere opens
 * the current screen's own [AtlasSearch] as a full-width bar directly above
 * the slab, with the keyboard up. Only the placement and focus-on-open
 * change; the screen still owns its query, scope and Whole library handoff.
 *
 * Every anchored (popup) [AtlasSearch] registers here while it is composed.
 * The latest one is the current screen's search. A screen without one (the
 * global Search tab) leaves the sphere's old behaviour to the host.
 */
class AtlasBottomSearchState {
    /** One registered [AtlasSearch]: the content it draws in the bar and how it closes. */
    class Entry {
        internal var content by mutableStateOf<(@Composable () -> Unit)?>(null)
        internal var onDismiss: () -> Unit = {}
        internal var onClearQuery: () -> Unit = {}
    }

    /** One entry into the full suite (#175) that the host hands off to: faces, a picture, details. */
    class EntryAction(
        val label: String,
        val icon: androidx.compose.ui.graphics.vector.ImageVector,
        val tag: String,
        val onClick: () -> Unit
    )

    /** Set by the host; shown in every bar under the screen's own history and tools. */
    var entryActions: List<EntryAction> by mutableStateOf(emptyList())

    private val entries = mutableStateListOf<Entry>()
    private var active by mutableStateOf<Entry?>(null)

    /** True while the bar is shown above the slab. */
    var open by mutableStateOf(false)
        private set

    /** True when the current screen has a search the sphere can open. */
    val available: Boolean get() = entries.isNotEmpty()

    /**
     * Opens the current screen's search above the slab. False when the screen
     * has none, so the caller keeps its own behaviour.
     */
    fun requestOpen(): Boolean {
        val entry = entries.lastOrNull() ?: return false
        active = entry
        open = true
        return true
    }

    /** Close and Back: the screen's search closes as FIND-5 (its query is cleared). */
    fun dismiss() {
        val entry = active
        close()
        entry?.onDismiss?.invoke()
    }

    /**
     * The host's route, grant or Settings change: the bar closes and its query
     * is cleared, so no filter is left that nobody can see. Unlike [dismiss]
     * it never touches scope, which the new route owns.
     */
    fun dismissForRoute() {
        val entry = active ?: return
        close()
        entry.onClearQuery()
    }

    /** Hides the bar without touching the screen's query (the caller resets it or it stays visible). */
    fun close() {
        open = false
        active = null
    }

    internal fun isActive(entry: Entry): Boolean = open && active === entry

    internal fun close(entry: Entry) {
        if (active === entry) close()
    }

    internal fun register(entry: Entry) {
        entries.remove(entry)
        entries.add(entry)
    }

    internal fun unregister(entry: Entry) {
        entries.remove(entry)
        // The open bar keeps drawing [active] even if its header leaves
        // composition (the selection top bar replaces it): its query state
        // belongs to the screen, so the bar comes back with the selection
        // gone. The host dismisses it on every route change instead.
    }

    @Composable
    internal fun ActiveContent() {
        active?.content?.invoke()
    }
}

/** The host's bottom search, or null where there is no slab (tests, secondary hosts). */
val LocalAtlasBottomSearch = staticCompositionLocalOf<AtlasBottomSearchState?> { null }

/**
 * BRAND-L7: the bar itself, drawn by the host right above the slab. It grows
 * leftwards from the sphere ([ATLAS_BOTTOM_SEARCH_GROW_MS]); with "remove
 * animations" on, Compose's motion scale makes it a cut. Back closes it after
 * the keyboard's own Back (two-step Back, FIND-5).
 */
@Composable
fun AtlasBottomSearchPanel(
    state: AtlasBottomSearchState,
    modifier: Modifier = Modifier,
    edge: Dp = 12.dp
) {
    // The frame is as wide as the growth so far, pinned to the sphere's end.
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomEnd) {
    AnimatedVisibility(
        visible = state.open,
        modifier = Modifier.testTag("atlas-bottom-search-frame"),
        enter = expandHorizontally(tween(ATLAS_BOTTOM_SEARCH_GROW_MS), expandFrom = Alignment.End) +
            fadeIn(tween(ATLAS_BOTTOM_SEARCH_GROW_MS)),
        exit = shrinkHorizontally(tween(ATLAS_BOTTOM_SEARCH_GROW_MS), shrinkTowards = Alignment.End) +
            fadeOut(tween(ATLAS_BOTTOM_SEARCH_GROW_MS))
    ) {
        // Added when the bar opens, so it outranks every earlier route handler.
        BackHandler(enabled = state.open) { state.dismiss() }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 3.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = edge, end = edge, top = 8.dp)
                .testTag("atlas-bottom-search")
        ) {
            state.ActiveContent()
        }
    }
    }
}
