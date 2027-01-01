package nl.atlas.gallery.featuresearch

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

/* PLACE-SEARCH (#2553): a place in Search: the row that offers it, its chip, and where it is asked for. */

/** "Paris", and under it "Île-de-France, France · 132 photos". */
@Composable
internal fun PlaceRow(place: LibraryPlace, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp).testTag("atlas-search-place-suggestion"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Place, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Text(place.label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${place.detail} · ${placeCount(place)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun placeCount(place: LibraryPlace): String =
    NumberFormat.getInstance(LocalConfiguration.current.locales[0]).format(place.count) + if (place.count == 1) " photo" else " photos"

@Composable
internal fun PlaceChip(label: String, onRemove: () -> Unit) {
    InputChip(
        selected = true, onClick = onRemove,
        label = { Text(label, Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Outlined.Place, null, Modifier.size(InputChipDefaults.IconSize)) },
        trailingIcon = { Icon(Icons.Filled.Close, "Remove $label", Modifier.size(InputChipDefaults.IconSize)) },
        shape = SearchChipShape,
        modifier = Modifier.testTag("atlas-search-place-chip")
    )
}

/** On the page Search opens with: where the latest photos were taken, or the way to let Atlas see that. */
@Composable
internal fun PlacesAtStart(places: SearchPlaces, onPick: (LibraryPlace) -> Unit) {
    val ask = places.known == PlacesKnown.NoAccess
    if (!ask && places.lately.isEmpty()) return
    SearchSectionHeader("Places")
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("atlas-search-start-places"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ask) {
            val allow = rememberPlaceAccessQuestion()
            AssistChip(onClick = allow, label = { Text("Find photos by place") },
                leadingIcon = { Icon(Icons.Outlined.Place, null, Modifier.size(InputChipDefaults.IconSize)) },
                shape = SearchChipShape, modifier = Modifier.testTag("atlas-search-places-allow"))
        } else places.lately.forEach { place ->
            val count = placeCount(place)
            // Paris and the Paris of Texas.
            val same = places.lately.filter { it.label == place.label }
            val country = place.within?.substringAfterLast(", ")
            val more = if (same.size < 2) null else country.takeIf { same.count { it.within?.substringAfterLast(", ") == country } == 1 } ?: place.within
            val name = listOfNotNull(place.label, more).joinToString(", ")
            AssistChip(onClick = { onPick(place) },
                label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                shape = SearchChipShape,
                modifier = Modifier.semantics { contentDescription = "Photos from $name, $count" }
                    .testTag("atlas-search-start-place"))
        }
    }
}

/**
 * What stands between these filters and all photos of a place: Atlas may not see where photos were taken
 * while "in Paris" is typed, or it is still looking. Nothing otherwise.
 */
@Composable
internal fun PlaceNote(places: SearchPlaces, filters: LocalSearchFacets) {
    when (val known = places.known) {
        PlacesKnown.NoAccess -> if (filters.placeIds.isNotEmpty() || places.mayAskFor(filters.text)) Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).testTag("atlas-search-place-access"),
            verticalAlignment = Alignment.CenterVertically) {
            val allow = rememberPlaceAccessQuestion()
            Text("To find photos by place, let Atlas see where they were taken.", Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = allow, modifier = Modifier.testTag("atlas-search-place-access-allow")) { Text("Allow") }
        }
        is PlacesKnown.Reading -> if (filters.placeIds.isNotEmpty()) Text(
            "${known.sentence} More may follow.", Modifier.padding(horizontal = 16.dp).testTag("atlas-search-places-reading"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PlacesKnown.Starting, PlacesKnown.All -> Unit
    }
}

/**
 * Asks Android for the positions in photos. Where Android no longer shows its question it opens Atlas's page
 * in Settings instead; [nl.atlas.gallery.rememberSearchPlaces] sees the answer when Atlas is back in front.
 */
@Composable
private fun rememberPlaceAccessQuestion(): () -> Unit {
    val context = LocalContext.current
    fun explains() = context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_MEDIA_LOCATION) == true
    val before = remember { booleanArrayOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !before[0] && !explains()) try {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        } catch (failure: ActivityNotFoundException) {
            Log.w("AtlasPlaces", "Android Settings did not open", failure)
        }
    }
    return {
        before[0] = explains()
        launcher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }
}

private fun Context.activity(): Activity? {
    var at: Context? = this
    while (at is ContextWrapper) {
        if (at is Activity) return at
        at = at.baseContext
    }
    return null
}
