package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * GROUPS-1C (#2519): one word for several people, beside the people it stands for: the row that
 * offers it and the chip that keeps it. Signature idea 4 gives both small faces.
 */

/** Up to three round faces, each half over the one before, together as wide as one person's face. */
@Composable
private fun GroupFaces(people: List<SearchPerson>, width: Dp, avatar: @Composable (SearchPerson) -> Unit) {
    val shown = people.take(3)
    val size = width / (1 + (shown.size - 1) * 0.5f)
    Row(horizontalArrangement = Arrangement.spacedBy(-size * 0.5f)) {
        shown.forEach { person ->
            Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
                avatar(person)
            }
        }
    }
}

/** "Everyone called Lotte", with who that is, over the rows of the single people. */
@Composable
internal fun PeopleGroupRow(group: PeopleGroup, avatar: @Composable (SearchPerson) -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp).testTag("atlas-search-group-suggestion"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GroupFaces(group.members, 40.dp, avatar)
        Column(Modifier.weight(1f)) {
            Text(group.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(group.who, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The chosen word. A tap says who it is and lets one of them be chosen instead; the cross takes it away.
 * [group] null is a word that means nobody any more: it stays, as without it the search would find more.
 */
@Composable
internal fun PeopleGroupChip(
    group: PeopleGroup?, label: String,
    /** Null on the page that already shows who it is. */
    avatar: (@Composable (SearchPerson) -> Unit)?,
    onRemove: () -> Unit, onOnly: (SearchPerson) -> Unit,
    /** Where a tap leads instead of to who it is. */
    onOpen: (() -> Unit)? = null
) {
    var open by remember { mutableStateOf(false) }
    val several = group != null && group.members.size > 1
    Box {
        InputChip(
            selected = true,
            onClick = { if (onOpen != null) onOpen() else if (several) open = true else onRemove() },
            label = { Text(group?.chip ?: label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp)) },
            avatar = if (group == null || avatar == null) null else ({
                GroupFaces(group.members, if (group.members.size > 1) 34.dp else 24.dp, avatar) }),
            trailingIcon = {
                Box(Modifier.size(32.dp).clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = "Remove $label" }.testTag("atlas-search-group-remove"),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, null, Modifier.size(InputChipDefaults.IconSize))
                }
            },
            shape = SearchChipShape,
            modifier = Modifier.semantics {
                contentDescription = group?.let { "${it.title}, ${it.count}" } ?: "$label, nobody"
            }.testTag("atlas-search-group-chip")
        )
        if (group != null) DropdownMenu(open, onDismissRequest = { open = false },
            modifier = Modifier.testTag("atlas-search-group-people")) {
            Text("Only one of them", Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            group.members.forEach { person ->
                DropdownMenuItem(
                    text = { Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Box(Modifier.size(32.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center) { avatar?.invoke(person) }
                    },
                    onClick = { open = false; onOnly(person) },
                    modifier = Modifier.testTag("atlas-search-group-person"))
            }
        }
    }
}
