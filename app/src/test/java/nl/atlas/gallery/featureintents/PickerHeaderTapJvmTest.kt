package nl.atlas.gallery.featureintents

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An album of the picker opens while its photos are still read: a finger on its header is not lost when they come. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PickerHeaderTapJvmTest {
    @get:Rule val compose = createComposeRule()
    private var read by mutableStateOf<List<MediaRecord>?>(null)
    private val photos = List(20) { i ->
        MediaRecord(i + 1L, "content://atlas.test/800/${i + 1}", "Still $i", "Pictures/Lisbon/", 1_000L,
            1_760_000_000_000L - i * 86_400_000L, isVideo = false, modifiedAtSeconds = 1_760_000_000L,
            widthPixels = 800, heightPixels = 600)
    }

    private fun tapWhileThePhotosCome(tag: String): List<String> {
        val done = ArrayList<String>()
        compose.setContent {
            AtlasGalleryTheme(dark = false) { Box {
                PickerTimeline(read, "picker", 1L, emptyList(), true, {}, { _, _ -> }) {
                    PickerHeader("Lisbon", { done += ExternalPickerTags.CANCEL },
                        onBack = { done += ExternalPickerTags.ALBUM_BACK }, backTag = ExternalPickerTags.ALBUM_BACK)
                }
            } }
        }
        compose.onNodeWithTag(tag).performTouchInput { down(center) }
        compose.runOnIdle { read = photos }
        compose.waitUntil(20_000L) {
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag("atlas-timeline-media-1")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(tag).performTouchInput { up() }
        compose.waitForIdle()
        return done
    }

    @Test fun cancel() = assertEquals(listOf(ExternalPickerTags.CANCEL), tapWhileThePhotosCome(ExternalPickerTags.CANCEL))

    @Test fun backToTheAlbums() =
        assertEquals(listOf(ExternalPickerTags.ALBUM_BACK), tapWhileThePhotosCome(ExternalPickerTags.ALBUM_BACK))
}
