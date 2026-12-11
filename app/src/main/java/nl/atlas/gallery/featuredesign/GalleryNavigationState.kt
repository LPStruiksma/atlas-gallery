package nl.atlas.gallery.featuredesign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * Save the committed semantic stack, not mutable media lists, Android grants
 * or Compose scroll holders. The Activity must resolve restored keys against
 * its current permission-gated publication before rendering their contents.
 */
private val SavedGalleryStack = Saver<MutableState<GalleryNavigation>, List<String>>(
    save = { state -> GalleryNavigationCodec.encode(state.value) },
    restore = { encoded -> mutableStateOf(GalleryNavigationCodec.decode(encoded)) }
)

@Composable
fun rememberGalleryNavigation(
    root: GalleryTab = GalleryTab.PICTURES,
    underlayId: String = "pictures-root"
): MutableState<GalleryNavigation> =
    rememberSaveable(saver = SavedGalleryStack) {
        mutableStateOf(GalleryNavigation.root(root, underlayId))
    }
