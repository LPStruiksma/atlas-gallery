package nl.atlas.gallery

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import java.util.IdentityHashMap
import nl.atlas.gallery.featuredesign.GalleryRoute
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.LocalSearchFacets

/** Private transient search fields. These are never part of GalleryRoute.saved. */
internal class ScopedSearchEntryState(
    initialScope: AtlasSearchScope = AtlasSearchScope.THIS_SCREEN
) {
    val query: MutableState<String> = mutableStateOf("")
    val scope: MutableState<AtlasSearchScope> = mutableStateOf(initialScope)
    val facets: MutableState<LocalSearchFacets> = mutableStateOf(LocalSearchFacets())
}

/**
 * Per-entry state retained by GalleryViewModel for Back and rotation.
 * The store is grant-scoped and in-memory only, with no Bundle serialization.
 */
internal class ScopedSearchEntryStore {
    private val entries = IdentityHashMap<GalleryRoute, ScopedSearchEntryState>()
    private var grantKey: String? = null

    fun onGrant(grant: String?) {
        if (grant != grantKey) {
            entries.clear()
            grantKey = grant
        }
    }

    fun entry(route: GalleryRoute, grant: String?): ScopedSearchEntryState {
        onGrant(grant)
        return entries.getOrPut(route) {
            ScopedSearchEntryState(if (route.pageState.tab == 3)
                AtlasSearchScope.LIBRARY else AtlasSearchScope.THIS_SCREEN)
        }
    }
}
internal class PeopleScopedSearchHolder {
    private var epoch: String? = null
    val state = ScopedSearchEntryState()
    fun forGrant(grant: String?): ScopedSearchEntryState {
        if (epoch != grant) {
            state.query.value = ""
            state.facets.value = LocalSearchFacets()
            epoch = grant
        }
        return state
    }
}
