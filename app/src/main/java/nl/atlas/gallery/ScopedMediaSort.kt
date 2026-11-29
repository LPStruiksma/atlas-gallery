package nl.atlas.gallery

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import nl.atlas.gallery.featuregrid.TimelineSort

/** Only a fixed screen kind is persisted; never store media URIs, folder paths or person IDs. */
internal class ScopedMediaSortState(
    val scope: String,
    private val preferences: SharedPreferences
) {
    var sort by mutableStateOf(MediaSort(
        MediaSortKey.entries.firstOrNull {
            it.name == preferences.getString("$scope.key", null)
        } ?: MediaSort.default.key,
        SortDirection.entries.firstOrNull {
            it.name == preferences.getString("$scope.direction", null)
        } ?: MediaSort.default.direction
    ))
        private set
    var seed by mutableLongStateOf(preferences.getLong("$scope.seed", 12345L))
        private set

    fun choose(value: MediaSort) {
        sort = value
        preferences.edit().putString("$scope.key", value.key.name)
            .putString("$scope.direction", value.direction.name).apply()
    }

    fun shuffle() {
        seed++
        preferences.edit().putLong("$scope.seed", seed).apply()
    }
}

@Composable
internal fun rememberScopedMediaSort(scope: String): ScopedMediaSortState {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) {
        context.getSharedPreferences("atlas_media_sort", Context.MODE_PRIVATE)
    }
    return remember(preferences, scope) { ScopedMediaSortState(scope, preferences) }
}

/** Input is already authorized and route-filtered. Never reuse an obsolete sorted snapshot. */
@Composable
internal fun rememberScopedSortedMedia(
    source: List<MediaRecord>?, state: ScopedMediaSortState
): List<MediaRecord>? {
    if (source == null || source.isEmpty()) return source
    val snapshot = rememberAsyncSortedCatalog(source, state.sort, state.seed)
    return currentSortedCatalogOrNull(snapshot, source, state.sort, state.seed)
}

@Composable
internal fun ScopedMediaSortAction(state: ScopedMediaSortState) {
    PhotosSortAction(state.sort, state::choose, state::shuffle, "atlas-${state.scope}-sort")
}

internal fun MediaSort.toTimelineSort(): TimelineSort = when (key) {
    MediaSortKey.DATE_CREATED, MediaSortKey.DATE_MODIFIED ->
        if (direction == SortDirection.DESCENDING) TimelineSort.NEWEST else TimelineSort.OLDEST
    MediaSortKey.SIZE ->
        if (direction == SortDirection.DESCENDING) TimelineSort.LARGEST else TimelineSort.SMALLEST
    MediaSortKey.FILE_NAME, MediaSortKey.RANDOM -> TimelineSort.RANDOM
}
