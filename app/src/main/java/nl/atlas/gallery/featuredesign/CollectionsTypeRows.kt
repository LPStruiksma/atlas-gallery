package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.FileMarkProgress

/** One type with at least one photo or video. */
internal class CollectionTypeRow(val tag: String, val member: CollectionLandingMember)

/** COLLECT-1 (#576): the "By type" part of Collections. [failed] is tag to name of a type that could not load. */
internal class CollectionTypeBand(
    val rows: List<CollectionTypeRow>,
    val failed: List<Pair<String, String>>,
    val allFailed: Boolean,
    /** Photos are still being looked through for more; [progress] says how far. */
    val reading: Boolean,
    val progress: State<FileMarkProgress?>
)

/** The rows look like the ones above them. A type with nothing in it has no row, and no row at all no heading. */
internal fun LazyListScope.typeRows(
    band: CollectionTypeBand?, onRetry: () -> Unit, preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    if (band == null || band.rows.isEmpty() && band.failed.isEmpty() && !band.allFailed && !band.reading) return
    item(key = "collections-types") {
        Text("By type", style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = AtlasSpace.Section, bottom = 4.dp)
                .semantics { heading() }.testTag("atlas-collections-types"))
    }
    if (band.allFailed) item(key = "collections-source-types") {
        CollectionsSourceFailed("types", "Photos by type", onRetry)
    }
    items(band.rows, key = { "collections-type-" + it.tag }) { row ->
        CollectionMixedRow(row.member, Modifier.testTag("atlas-collections-type-" + row.tag), preview)
    }
    items(band.failed, key = { "collections-source-" + it.first }) { (tag, name) ->
        CollectionsSourceFailed(tag, name, onRetry)
    }
    if (band.reading) item(key = "collections-types-reading") {
        val at = band.progress.value
        val line = atlasLoadingLine("Looking for selfies and panoramas", atlasLoadingCount(at?.done, at?.total))
        Row(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
            .semantics(mergeDescendants = true) { stateDescription = line }
            .testTag("atlas-collections-types-reading"),
            verticalAlignment = Alignment.CenterVertically) {
            AtlasLoadingArc(at?.let { if (it.total == 0) null else it.done.toFloat() / it.total }, size = 28.dp,
                tag = "atlas-collections-types-arc")
            Spacer(Modifier.width(10.dp))
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
