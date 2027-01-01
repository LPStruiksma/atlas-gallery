package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasSpace

/**
 * PEOPLE-FILTER-1 (#2528): the faces of who is on the photos of a page. A tap keeps the photos with
 * that person, a second face those with both. One line, no words; TalkBack says the names. Nothing
 * is drawn when nobody is on them.
 */
@Composable
internal fun PeopleStrip(
    people: List<PageFace>,
    chosen: Set<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    face: @Composable (String) -> Unit
) {
    if (people.isEmpty()) return
    LazyRow(
        modifier.fillMaxWidth().testTag("atlas-people-strip"),
        contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(people, key = { it.key }) { person ->
            val on = person.key in chosen
            Box(
                Modifier.animateItem().size(AtlasSpace.MinimumTarget)
                    .toggleable(on, role = Role.Checkbox) { onToggle(person.key) }
                    .semantics { contentDescription = person.name }
                    .testTag("atlas-people-strip-face"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.fillMaxSize()
                        .then(if (on) Modifier.border(2.dp, MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(AtlasSpace.CoverCorner + 2.dp)) else Modifier)
                        .padding(if (on) 4.dp else 2.dp)
                        .clip(RoundedCornerShape(AtlasSpace.CoverCorner))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center
                ) { face(person.key) }
                if (on) AtlasSelectionSphere(Modifier.align(Alignment.BottomEnd), size = 18.dp)
            }
        }
    }
}
