package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.Locale
import nl.atlas.gallery.featurealbums.MediaTypeCollections
import nl.atlas.gallery.featurealbums.MediaTypeRow
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionSourceState
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuremedia.FileMarkProgress
import nl.atlas.gallery.featuresearch.UtilityType
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * COLLECT-1 (#576): JVM renders (1080 x 2340, light and dark, 100% and 200% text) of the rows "By
 * type" in a large and a small library, while photos are still being looked through, and when
 * something could not load; from the production composables. Record only. MediaTypesFramesJvmTest
 * renders the real app.
 *
 * Photos are the licence-clean stock copies of the reviewed design frames
 * (docs/design/org-live/photos, Unsplash licence); names and counts are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class MediaTypesJvmScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val files = listOf("s-fjord.jpg", "daan.jpg", "s-coast.jpg", "s-shore.jpg", "s-waves.jpg", "s-bay.jpg",
        "s-river.jpg", "daan-lake.jpg", "s-falls.jpg", "s-pebbles.jpg", "daan-dusk.jpg", "daan-mist.jpg")
    private val bitmaps: List<ImageBitmap> by lazy {
        files.map { name ->
            BitmapFactory.decodeFile(File("../docs/design/org-live/photos", name).path,
                BitmapFactory.Options().apply { inSampleSize = 4 }).asImageBitmap()
        }
    }

    private fun record(index: Int, video: Boolean = false) = MediaRecord(index + 1L,
        "content://media/external/images/media/${index + 1}", "Synthetic_$index", "DCIM/Camera/", 3_000_000L,
        1_763_000_000_000L - index * 86_400_000L, video, durationMillis = if (video) 14_000L + index * 61_000L else 0L,
        widthPixels = bitmaps[index].width, heightPixels = bitmaps[index].height)

    private fun row(type: UtilityType, photos: Int, videos: Int, vararg strip: MediaRecord) =
        MediaTypeRow(type, photos, videos, strip.toList(), 1_763_000_000_000L)

    private val all get() = listOf(
        row(UtilityType.VIDEO, 0, 1_204, record(2, true), record(6, true), record(5, true), record(9, true)),
        row(UtilityType.SCREENSHOT, 18_902, 0, record(4), record(8), record(3)),
        row(UtilityType.RECENTLY_ADDED, 1_310, 24, record(0), record(2, true), record(7), record(11)),
        row(UtilityType.SELFIE, 2_048, 0, record(1), record(7), record(10), record(11)),
        row(UtilityType.PANORAMA, 96, 0, record(5), record(3)),
        row(UtilityType.SLOW_MOTION, 0, 12, record(4, true), record(8, true)),
        row(UtilityType.LARGE_FILE, 3, 218, record(6, true), record(0), record(9, true)))

    private fun types(
        rows: List<MediaTypeRow>, state: CollectionSourceState = CollectionSourceState.READY,
        failed: Set<UtilityType> = emptySet(), progress: FileMarkProgress? = null
    ) = MediaTypeCollections(null, rows, state, failed, mutableStateOf(progress != null), mutableStateOf(progress))

    @Composable
    private fun Landing(types: MediaTypeCollections, first: Int) {
        val album = CollectionLandingMember("Coastal weekend", "Album", "84 items", "12 Nov 2025",
            listOf(record(3), record(4), record(6)), onOpen = {})
        CollectionsLanding(
            members = listOf(album), access = CollectionAccess.FULL, load = CollectionLoad.READY,
            listState = rememberLazyListState(first), onCategory = {}, onSettings = {}, onPhotoDna = {}, onHideAlbums = {},
            onRetry = {}, hiddenCount = 3, onOpenHidden = {}, onOpenTrash = {},
            types = types.band({ "13 Nov 2025" }) {}
        ) { media, modifier -> Image(bitmaps[(media.id - 1).toInt()], null, modifier, contentScale = ContentScale.Fit) }
    }

    private fun render(name: String, content: @Composable () -> Unit) {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            for (scale in listOf(1f, 2f)) {
                val pair = jvmScreenshot("types-576-$name-${(scale * 100).toInt()}") {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Box(Modifier.statusBarsPadding()) { content() }
                    }
                }
                assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
            }
        } finally {
            Locale.setDefault(was)
        }
    }

    @Test fun manyItems() = render("many") { Landing(types(all), first = 1) }
    @Test fun manyItemsToTheEnd() = render("many-end") { Landing(types(all), first = 8) }
    @Test fun fewItems() = render("few") {
        Landing(types(listOf(row(UtilityType.SCREENSHOT, 1, 0, record(4)), row(UtilityType.RECENTLY_ADDED, 1, 0, record(4)))), 0)
    }
    @Test fun stillLooking() = render("looking") {
        Landing(types(all.filter { it.type != UtilityType.PANORAMA && it.type != UtilityType.LARGE_FILE },
            progress = FileMarkProgress(61_200, 243_118)), first = 8)
    }
    @Test fun nothingYet() = render("looking-first") { Landing(types(emptyList(), progress = FileMarkProgress(200, 243_118)), 0) }
    @Test fun someFailed() = render("one-failed") {
        Landing(types(all.filter { it.type != UtilityType.RECENTLY_ADDED && it.type != UtilityType.SLOW_MOTION },
            failed = setOf(UtilityType.RECENTLY_ADDED, UtilityType.SLOW_MOTION)), first = 6)
    }
    @Test fun allFailed() = render("all-failed") { Landing(types(emptyList(), CollectionSourceState.FAILED), 0) }

    /** A page without a photo: the grid's place under the page's own header. */
    @Composable
    private fun Page(type: UtilityType, types: MediaTypeCollections) = Column(Modifier.fillMaxSize()) {
        AtlasGalleryHeader(title = type.label, subtitle = null, headline = AtlasHeadline.Page,
            onBack = {}, backDescription = "Collections")
        types.EmptyPage(type) {}
    }

    private fun page(name: String, type: UtilityType, types: MediaTypeCollections) = render(name) { Page(type, types) }

    /** A loading line is not there in its first moments: this one needs a clock. */
    @Test fun pageStillLooking() {
        var look by mutableStateOf(1f to false)
        compose.setContent {
            val (scale, dark) = look
            key(look) {
                AtlasGalleryTheme(dark = dark) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            Page(UtilityType.SELFIE, types(emptyList(), progress = FileMarkProgress(61_200, 243_118)))
                        }
                    }
                }
            }
        }
        for (scale in listOf(1f, 2f)) for (dark in listOf(false, true)) {
            look = scale to dark
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_000L)
            compose.onNodeWithText("Looking for selfies", substring = true).assertExists()
            val file = File(JVM_SCREENSHOT_DIR,
                "types-576-page-looking-${(scale * 100).toInt()}-${if (dark) "dark" else "light"}.png")
            compose.onRoot().captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue(file.length() > 0)
        }
    }

    @Test fun pageFailed() = page("page-failed", UtilityType.SLOW_MOTION, types(all, failed = setOf(UtilityType.SLOW_MOTION)))
    @Test fun pageEmpty() = page("page-empty", UtilityType.LARGE_FILE, types(emptyList()))
}
