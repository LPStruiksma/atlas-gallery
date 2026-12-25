package nl.atlas.gallery.featuresearch.face

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.atlas.gallery.Quiet
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuresearch.ResultCorner
import nl.atlas.gallery.featuresearch.ResultsLoading
import nl.atlas.gallery.featuresearch.ResultsMessage
import nl.atlas.gallery.featuresearch.SearchResultsPage

/**
 * Standalone VS-F2a face picker; VS-F2b will bind this route to viewer/Search.
 * For one face it still asks for confirmation; multiple faces must be chosen
 * explicitly. Only [onFaceChosen] receives a versioned vector, never a bitmap.
 */
@Composable
fun QueryFacePickerScreen(
    source: QueryFaceSource,
    capture: QueryFaceCapture,
    onFaceChosen: (QueryFace) -> Unit,
    onBack: () -> Unit
) {
    val state by capture.state.collectAsState()
    // A selection belongs to one Ready snapshot, not merely a media source.
    // A new capture (including a retry) or source change must clear it.
    val readyForSelection = state as? QueryFaceCaptureState.Ready
    var selected by remember(capture, source, readyForSelection) {
        mutableIntStateOf(if (readyForSelection != null &&
            readyForSelection.source == source && readyForSelection.faces.size == 1) 0 else -1)
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(capture, source) { capture.capture(source) }
    DisposableEffect(capture) { onDispose { capture.clear() } }

    val again = { scope.launch { capture.capture(source) }; Unit }
    SearchResultsPage("Find this person", "atlas-query-face-back", { capture.clear(); onBack() }, rememberLazyGridState(),
        Modifier.testTag("atlas-query-face-picker"), folds = false) { top ->
        val current = state
        when {
            current is QueryFaceCaptureState.Empty ->
                ResultsMessage(top, "atlas-query-face-empty", "No faces detected in this photo.")
            current is QueryFaceCaptureState.Busy -> ResultsMessage(top, "atlas-query-face-busy",
                "Face scanning is busy.", "Try again shortly.", capture.failure, "Try again", onAction = again)
            current is QueryFaceCaptureState.Unavailable -> ResultsMessage(top, "atlas-query-face-unavailable",
                "This photo is no longer available.", "Select it again.", capture.failure)
            current is QueryFaceCaptureState.Failure -> ResultsMessage(top, "atlas-query-face-failure",
                "Unable to read faces from this photo.", null, capture.failure, "Try again", onAction = again)
            current !is QueryFaceCaptureState.Ready || current.source != source ->
                ResultsLoading(top, "atlas-query-face-loading", "Finding faces on this device…")
            else -> Column(Modifier.fillMaxSize().padding(horizontal = AtlasSpace.Gutter).padding(top = top)) {
                Quiet(if (current.faces.size == 1) "One face detected. Confirm it to search."
                    else "Choose which face to search for.", Modifier.padding(vertical = 8.dp))
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    modifier = Modifier.weight(1f).testTag("atlas-query-face-grid"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(current.faces.size) { index ->
                        FaceChoice(current.faces[index].preview, "Face ${index + 1}", index == selected,
                            Modifier.testTag("atlas-query-face-$index")) { selected = index }
                    }
                }
                AtlasQuietAction("Search with this face", {
                    // Do not apply a tap from an obsolete Ready snapshot.
                    if (capture.state.value === current && selected in current.faces.indices) {
                        capture.choose(selected)?.let(onFaceChosen)
                    }
                }, Modifier.fillMaxWidth().padding(vertical = 12.dp), enabled = selected in current.faces.indices,
                    tag = "atlas-query-face-confirm")
            }
        }
    }
}

/** One face on the photo; lapis stands around the chosen one only. */
@Composable
private fun FaceChoice(crop: Bitmap?, name: String, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) =
    Box(modifier.aspectRatio(1f).clip(ResultCorner).background(MaterialTheme.colorScheme.surfaceVariant)
        .then(if (chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, ResultCorner) else Modifier)
        .selectable(chosen, role = Role.RadioButton, onClick = onChoose), contentAlignment = Alignment.Center) {
        if (crop != null) Image(remember(crop) { crop.asImageBitmap() }, name,
            Modifier.fillMaxSize().padding(if (chosen) 5.dp else 0.dp).clip(ResultCorner), contentScale = ContentScale.Crop)
        else Quiet(name)
    }
