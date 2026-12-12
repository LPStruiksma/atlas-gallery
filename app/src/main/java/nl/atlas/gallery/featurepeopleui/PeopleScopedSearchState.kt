package nl.atlas.gallery.featurepeopleui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import nl.atlas.gallery.GalleryViewModel

/** Search text and facets remain in the activity-retained model, never a Bundle. */
@Composable
internal fun rememberPeopleScopedSearch(grant: String?): nl.atlas.gallery.ScopedSearchEntryState {
    val vm: GalleryViewModel = viewModel()
    val holder = vm.peopleScopedSearch
    return holder.forGrant(grant)
}
