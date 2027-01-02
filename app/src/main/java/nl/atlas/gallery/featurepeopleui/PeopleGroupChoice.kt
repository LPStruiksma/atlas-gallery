package nl.atlas.gallery.featurepeopleui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import nl.atlas.gallery.featuredesign.AtlasViewChoice
import nl.atlas.gallery.featuredesign.AtlasViewSection
import nl.atlas.gallery.featuresearch.PeopleGroup

/**
 * GROUPS-1C (#2519): the association People shows alone, or everybody ([id] null). It keeps the word
 * and not the people, as a search does, and the place the whole list was at.
 */
@Stable
class PeopleGroupChoice internal constructor(id: String? = null, private var index: Int = 0, private var offset: Int = 0) {
    var id: String? by mutableStateOf(id)
        private set

    /** A chosen association starts at its top; everybody comes back where the list was left. */
    internal fun choose(next: String?, grid: LazyGridState) {
        if (next == id) return
        if (id == null) {
            index = grid.firstVisibleItemIndex
            offset = grid.firstVisibleItemScrollOffset
        }
        if (next == null) grid.requestScrollToItem(index, offset) else grid.requestScrollToItem(0)
        id = next
    }

    internal companion object {
        val Saver = listSaver<PeopleGroupChoice, Any?>(
            save = { listOf(it.id, it.index, it.offset) },
            restore = { PeopleGroupChoice(it[0] as String?, it[1] as Int, it[2] as Int) })
    }
}

@Composable
internal fun rememberPeopleGroupChoice(): PeopleGroupChoice =
    rememberSaveable(saver = PeopleGroupChoice.Saver) { PeopleGroupChoice() }

/** "Show" in the View sheet: everybody, or the people of one of [associations]. */
internal fun peopleShownSection(
    associations: List<PeopleGroup>, shown: String?, onShow: (String?) -> Unit
): AtlasViewSection = AtlasViewSection("Show", if (associations.isEmpty()) emptyList() else
    listOf(AtlasViewChoice.Radio("atlas-people-show-everyone", "Everyone", shown == null) { onShow(null) }) +
        associations.map { group ->
            AtlasViewChoice.Radio("atlas-people-show-${group.id}", group.label, group.id == shown, group.count) { onShow(group.id) }
        })
