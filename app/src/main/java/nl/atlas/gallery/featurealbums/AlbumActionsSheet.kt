package nl.atlas.gallery.featurealbums

import androidx.compose.runtime.Composable
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.AtlasViewChoice
import nl.atlas.gallery.featuredesign.AtlasViewSection
import nl.atlas.gallery.featuredesign.AtlasViewSheet

/** #1227: holding the card of an album or a folder: the ⋮ of its page, as a sheet under its name. */
@Composable
internal fun AlbumActionsSheet(name: String, actions: List<AtlasHeaderMenuItem>, onDismiss: () -> Unit) =
    AtlasViewSheet(listOf(AtlasViewSection(null, actions.map { action ->
        AtlasViewChoice.Command(action.testTag, action.label, action.subtitle, action.enabled) {
            onDismiss()
            action.onClick()
        }
    })), onDismiss, name)
