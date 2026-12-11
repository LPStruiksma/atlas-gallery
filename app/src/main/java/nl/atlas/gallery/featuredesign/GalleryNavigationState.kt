package nl.atlas.gallery.featuredesign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * The host owns one saveable semantic route stack. The saver stores stable route
 * keys only: never a media list, Bitmap, Compose scroll holder, or grant token.
 * The caller resolves saved media keys under the current permission publication.
 */
val GalleryNavigationSaver: Saver<GalleryNavigation, List<String>> =
    Saver(
        save = { GalleryNavigationCodec.encode(it) },
        restore = { GalleryNavigationCodec.decode(it) }
    )

@Composable
fun rememberGalleryNavigation(
    root: GalleryTab = GalleryTab.PICTURES,
    underlayId: String = "pictures-root"
): androidx.compose.runtime.MutableState<GalleryNavigation> =
    rememberSaveable(saver = androidx.compose.runtime.saveable.Saver(
        save = { state: androidx.compose.runtime.MutableState<GalleryNavigation> ->
            GalleryNavigationCodec.encode(state.value)
        },
        restore = { stored: List<String> ->
            androidx.compose.runtime.mutableStateOf(GalleryNavigationCodec.decode(stored))
        }
    )) {
        androidx.compose.runtime.mutableStateOf(GalleryNavigation.root(root, underlayId))
    }
