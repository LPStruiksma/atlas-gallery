package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.delay
import nl.atlas.gallery.featuresearch.GrantScopedSearchSession
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.scene.SceneSearchEffects
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchState

/** The scenes the Search key's words describe, and whether a tab that came back still waits for them. */
internal class SearchTabScenes(
    val results: SceneSearchState.Results?, private val awaited: Boolean, private val scrolled: Boolean
) {
    /**
     * The photos the [words] find by themselves are not shown yet. Without any, "No results" would not be
     * true; with the grid further down, the shorter list would lose its place. At the top of a list that
     * has photos the scenes may just as well join later, as after the Search key.
     */
    fun awaitedBy(words: List<MediaRecord>): Boolean = awaited && (scrolled || words.isEmpty())
}

/** As long as a tab that comes back shows nothing yet instead of a list that is still too short. */
private const val RESUME_WAIT_MILLIS = 10_000L

/**
 * Looks for the scenes of the words the Search key took. A tab that comes back with those words, on a
 * phone that was turned or from another page, looks again.
 */
@Composable
internal fun rememberSearchTabScenes(
    host: SceneSearchHost,
    /** Null while a new Activity does not know the photo access yet; the words are kept meanwhile. */
    session: GrantScopedSearchSession?,
    grid: LazyGridState,
    /** The Search tab is the page on screen, or the one under an open photo. */
    active: Boolean,
    /** What is searched; null while that is being read or sorted: an empty one would say the index isn't ready. */
    library: List<MediaRecord>?,
    people: List<PersonEntry>,
    epoch: String,
    nativePersonUris: Map<String, Set<String>>?
): SearchTabScenes {
    val asked = session?.asked ?: 0
    val facets = session?.facets ?: LocalSearchFacets()
    var resuming by remember(host, active) { mutableStateOf(active) }
    val scrolled = remember(host, active) { Snapshot.withoutReadObservation { grid.firstVisibleItemIndex > 0 } }
    val state by host.session.state.collectAsState()
    SceneSearchEffects(host, asked, active, facets, library.orEmpty(), people, epoch,
        nativePersonUris.takeIf { library != null })
    val awaited = resuming && asked > 0 &&
        (library == null || state == SceneSearchState.Idle || state is SceneSearchState.Searching)
    // A slow phone can look for scenes much longer than that; the words' own photos do not wait for them.
    LaunchedEffect(host, active) { delay(RESUME_WAIT_MILLIS); resuming = false }
    SideEffect { if (session != null && !awaited) resuming = false }
    return SearchTabScenes((state as? SceneSearchState.Results)
        ?.takeIf { active && it.query == facets.text.trim() }, awaited, scrolled)
}
