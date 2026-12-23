package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import nl.atlas.gallery.featuresearch.GrantScopedSearchSession
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.scene.SceneSearchEffects
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchState

/** The scenes the Search key's words describe, and whether a tab that came back still waits for them. */
internal class SearchTabScenes(
    val results: SceneSearchState.Results?,
    private val awaited: Boolean,
    /** Where the grid stood when the tab came back: its first visible item. */
    private val place: Int
) {
    /**
     * The photos the [words] find by themselves are not shown yet, however long the search for the scenes
     * takes: without any, "No results" would not be true, and a list that is too short for the grid's
     * place would lose it. At the top, or well within the words' own photos when the scenes stand after
     * them ([scenesLast]), the scenes may just as well join later, as after the Search key.
     */
    fun awaitedBy(words: List<MediaRecord>, scenesLast: Boolean): Boolean = awaited &&
        (words.isEmpty() || place > 0 && !(scenesLast && words.size - place >= FULL_SCREEN))
}

/** More photos than a phone shows at once, also zoomed out. */
private const val FULL_SCREEN = 500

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
    val place = remember(host, active) { Snapshot.withoutReadObservation { grid.firstVisibleItemIndex } }
    // Other words or another filter are a new question, which starts at the top.
    val restored = remember(host, active, session == null) { facets }
    val state by host.session.state.collectAsState()
    SceneSearchEffects(host, asked, active, facets, library.orEmpty(), people, epoch,
        nativePersonUris.takeIf { library != null })
    // Every search that was asked for ends: with scenes, or with the reason why there are none.
    val awaited = resuming && asked > 0 && facets == restored &&
        (library == null || state == SceneSearchState.Idle || state is SceneSearchState.Searching)
    SideEffect { if (session != null && !awaited) resuming = false }
    return SearchTabScenes((state as? SceneSearchState.Results)
        ?.takeIf { active && it.query == facets.text.trim() }, awaited, place)
}
