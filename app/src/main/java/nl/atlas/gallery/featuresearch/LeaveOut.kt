package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// SAVED-1B (#578): a chip of an album or of a person named in Atlas, turned to "leave out" and back.

/** What a chip says of an album or person that is left out. */
internal fun notLabel(name: String): String = "Not $name"

internal fun LocalSearchFacets.turned(album: SearchAlbumLocation): LocalSearchFacets =
    if (album in excludedAlbumLocations)
        copy(albumLocations = albumLocations + album, excludedAlbumLocations = excludedAlbumLocations - album)
    else copy(albumLocations = albumLocations - album, excludedAlbumLocations = excludedAlbumLocations + album)

internal fun LocalSearchFacets.without(album: SearchAlbumLocation): LocalSearchFacets =
    copy(albumLocations = albumLocations - album, excludedAlbumLocations = excludedAlbumLocations - album)

internal fun LocalSearchFacets.turnedPerson(key: String): LocalSearchFacets =
    (if (key in excludedNativePersonKeys)
        copy(nativePersonKeys = nativePersonKeys + key, excludedNativePersonKeys = excludedNativePersonKeys - key)
    else copy(nativePersonKeys = nativePersonKeys - key, excludedNativePersonKeys = excludedNativePersonKeys + key))
        .normalizedPeopleMode()

internal fun LocalSearchFacets.withoutPerson(key: String): LocalSearchFacets =
    copy(nativePersonKeys = nativePersonKeys - key, excludedNativePersonKeys = excludedNativePersonKeys - key)
        .normalizedPeopleMode()

/** Somebody or an album that is asked for is not left out any more: nothing could be both. */
internal fun LocalSearchFacets.chosenNotLeftOut(): LocalSearchFacets =
    if (nativePersonKeys.none { it in excludedNativePersonKeys } && albumLocations.none { it in excludedAlbumLocations }) this
    else copy(excludedNativePersonKeys = excludedNativePersonKeys - nativePersonKeys,
        excludedAlbumLocations = excludedAlbumLocations - albumLocations)

/** In a row that scrolls sideways a long name ends in an ellipsis here; where chips wrap the page is the limit. */
internal val WIDEST_CHIP_LABEL = 280.dp

/**
 * A chip that can be turned: a tap on its words opens the choice, the cross takes it away at once.
 * [spoken] names what it is for TalkBack, such as "Album Harbour".
 */
@Composable
internal fun LeaveOutChip(
    label: String, spoken: String, leftOut: Boolean, onTurn: () -> Unit, onRemove: () -> Unit, tag: String,
    modifier: Modifier = Modifier, shape: Shape = InputChipDefaults.shape,
    widestLabel: Dp = Dp.Unspecified,
    avatar: (@Composable () -> Unit)? = null
) {
    var open by remember { mutableStateOf(false) }
    val says = if (leftOut) "$spoken, left out" else spoken
    Box(modifier) {
        InputChip(
            selected = true,
            onClick = { open = true },
            // A short name keeps a whole finger's width, or the cross next to it takes the tap.
            label = { Text(if (leftOut) notLabel(label) else label, Modifier.widthIn(min = 48.dp, max = widestLabel),
                maxLines = 1, overflow = TextOverflow.Ellipsis) },
            avatar = avatar,
            trailingIcon = {
                Box(Modifier.size(32.dp).clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = "$says, remove filter" }.testTag("$tag-remove"),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, null, Modifier.size(InputChipDefaults.IconSize))
                }
            },
            shape = shape,
            modifier = Modifier.semantics {
                contentDescription = says
                onClick(label = if (leftOut) "show only these, or remove" else "leave out, or remove") { open = true; true }
            }.testTag(tag)
        )
        DropdownMenu(open, onDismissRequest = { open = false }, modifier = Modifier.testTag("atlas-leave-out-menu")) {
            DropdownMenuItem(text = { Text(if (leftOut) "Show only" else "Leave out") },
                onClick = { open = false; onTurn() }, modifier = Modifier.testTag("atlas-leave-out-turn"))
            DropdownMenuItem(text = { Text("Remove") },
                onClick = { open = false; onRemove() }, modifier = Modifier.testTag("atlas-leave-out-remove"))
        }
    }
}
