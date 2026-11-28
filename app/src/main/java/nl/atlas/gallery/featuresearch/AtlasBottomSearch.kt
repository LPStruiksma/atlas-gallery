package nl.atlas.gallery.featuresearch

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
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
    }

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

    /** The host closes the bar on a route change; the route resets its own query. */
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
        // A route change disposes the screen's search: never leave an orphan bar.
        if (active === entry) close()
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
    AnimatedVisibility(
        visible = state.open,
        modifier = modifier.fillMaxWidth(),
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
