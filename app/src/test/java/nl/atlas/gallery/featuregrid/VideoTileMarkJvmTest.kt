package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * #2263: a video is recognisable as a video on every tile. The mark was the
 * text "▶" in the theme's ink, so in light mode it vanished on a dark photo.
 * Invented records only; the tiles have no picture, so the mark stands on the
 * theme's own tile colour, and on plain black and white in the last test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class VideoTileMarkJvmTest {
    @get:Rule val compose = createComposeRule()

    private val items = (0 until 24).map { i ->
        MediaRecord(i.toLong(), "content://atlas.test/2263/$i", "Item $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - i * 60_000L, isVideo = i == VIDEO, providerVersion = "synthetic-2263",
            generationModified = 1L, widthPixels = 1000, heightPixels = 1000)
    }

    private fun theme(dark: Boolean, content: @Composable () -> Unit) = compose.setContent {
        MaterialTheme(if (dark) darkColorScheme() else lightColorScheme()) {
            Surface(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 2263L) { content() }
            }
        }
    }

    private fun checkGrid(name: String, videoTag: String, photoTag: String) {
        compose.waitUntil(20_000L) {
            compose.mainClock.advanceTimeBy(100L)
            compose.onAllNodes(hasTestTag(videoTag)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(videoTag).assert(hasContentDescription("Video"), "$name: TalkBack says Video")
        assertEquals("$name: a photo is not called a video", 0,
            compose.onAllNodes(hasTestTag(photoTag).and(hasContentDescription("Video")))
                .fetchSemanticsNodes().size)
        checkMark(name, picture(name, compose.onNodeWithTag(videoTag)), 1f)
    }

    /** What the node looks like, also kept as a PNG for the reviewer. */
    private fun picture(name: String, node: SemanticsNodeInteraction): Bitmap {
        val path = "build/outputs/roborazzi/video-mark-2263-$name.png"
        node.captureRoboImage(path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return checkNotNull(BitmapFactory.decodeFile(path)) { "$name: no picture at $path" }
    }

    private fun SemanticsNodeInteraction.assert(matcher: SemanticsMatcher, label: String) =
        assertTrue(label, matcher.matches(fetchSemanticsNode()))

    /** The triangle's centre is white and what surrounds it is clearly darker (3 to 1 or more). */
    private fun checkMark(name: String, tile: Bitmap, scale: Float) {
        val dp = compose.density.density
        val right = tile.width - 6 * dp
        val bottom = tile.height - 6 * dp
        val middle = tile.getPixel((right - 6.5f * dp * scale).roundToInt(), (bottom - 6 * dp * scale).roundToInt())
        assertEquals("$name: the mark is white", 0xFFFFFFFF.toInt(), middle)
        val outline = tile.getPixel((right - 10 * dp * scale - .8f * dp).roundToInt(),
            (bottom - 6 * dp * scale).roundToInt())
        val contrast = 1.05 / (luminance(outline) + .05)
        assertTrue("$name: outline ${Integer.toHexString(outline)} has contrast $contrast", contrast >= 3.0)
    }

    private fun luminance(argb: Int): Double {
        fun part(value: Int): Double {
            val c = value / 255.0
            return if (c <= .03928) c / 12.92 else Math.pow((c + .055) / 1.055, 2.4)
        }
        return .2126 * part(argb shr 16 and 255) + .7152 * part(argb shr 8 and 255) + .0722 * part(argb and 255)
    }

    @Composable private fun Timeline() = AtlasTimelineGallery(items = items, sort = TimelineSort.NEWEST,
        gridState = rememberLazyGridState(), onOpen = {}, modifier = Modifier.fillMaxSize(),
        viewKey = "video-mark", catalogueEpoch = 2263L)

    @Test fun picturesShowsItInLight() {
        theme(dark = false) { Timeline() }
        checkGrid("pictures-light", "atlas-timeline-media-$VIDEO", "atlas-timeline-media-0")
    }

    @Test fun picturesShowsItInDark() {
        theme(dark = true) { Timeline() }
        checkGrid("pictures-dark", "atlas-timeline-media-$VIDEO", "atlas-timeline-media-0")
    }

    @Test fun searchAndPeopleGridShowsIt() {
        theme(dark = false) {
            AtlasFeatureGrid(items, rememberLazyGridState(), busy = false, onOpen = {},
                modifier = Modifier.fillMaxSize(), viewKey = "video-mark", catalogueEpoch = 2263L)
        }
        checkGrid("grid-light", "atlas-grid-media-$VIDEO-video", "atlas-grid-media-0-photo")
    }

    @Test fun originalShapesShowIt() {
        theme(dark = false) {
            AtlasRatioGallery(items = items, aspectRatioOf = { 1f }, onOpen = {},
                modifier = Modifier.fillMaxSize(), state = rememberLazyListState(), catalogueEpoch = 2263L,
                onCompactGridRequested = {})
        }
        checkGrid("shapes-light", "atlas-ratio-media-$VIDEO-video", "atlas-ratio-media-0-photo")
    }

    /** The picture drawn during a pinch must be the grid at rest, or the mark jumps when it ends. */
    @Test fun thePinchPictureDrawsTheSameMarkAtTheSamePlace() {
        val side = 90.dp
        theme(dark = false) {
            val px = with(LocalDensity.current) { side.roundToPx() }
            Column {
                Box(Modifier.size(side).testTag("tile").background(MaterialTheme.colorScheme.surfaceVariant)) {
                    VideoTileMark(Modifier.align(Alignment.BottomEnd))
                }
                PinchCrossLayer(listOf(CrossCell(VIDEO, false, 0, 0, px, px)), { items[it] }, { null },
                    intArrayOf(256), null, false, Modifier.size(side).testTag("layer"))
            }
        }
        val tile = picture("tile", compose.onNodeWithTag("tile"))
        val layer = picture("pinch", compose.onNodeWithTag("layer"))
        checkMark("pinch picture", layer, 1f)
        assertEquals(tile.width, layer.width)
        val half = tile.width / 2
        var differ = 0
        for (x in half until tile.width - 12) for (y in half until tile.height - 12)
            if (tile.getPixel(x, y) != layer.getPixel(x, y)) differ++
        assertEquals("pixels of the mark that differ", 0, differ)
    }

    @Test fun itStandsOutOnBlackAndWhiteAndGrowsWithLargeText() {
        theme(dark = false) {
            Column {
                for ((name, colour, font) in listOf(Triple("black", Color.Black, 1f), Triple("white", Color.White, 1f),
                    Triple("white-200", Color.White, 2f))) {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, font)) {
                        Box(Modifier.size(90.dp).background(colour).testTag(name)) {
                            VideoTileMark(Modifier.align(Alignment.BottomEnd))
                        }
                    }
                }
            }
        }
        for ((name, scale) in listOf("black" to 1f, "white" to 1f, "white-200" to 1.5f)) {
            checkMark("on $name", picture("on-$name", compose.onNodeWithTag(name)), scale)
        }
        assertEquals("never more than one and a half times", 1.5f, videoMarkScale(2f), 0f)
        assertEquals("never smaller", 1f, videoMarkScale(.85f), 0f)
    }

    private companion object { const val VIDEO = 5 }
}
