package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.request.SuccessResult
import kotlin.math.abs
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The strip caught in mid-fling and thrown back the other way, in a shuffled order. On every frame
 * the photo that is shown is the one in the middle of the strip; it lands on that one, and Back
 * hands over the same photo. The other strip tests let each fling come to rest first.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
class ViewerStripInterruptedFlingJvmTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pixel = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888)
    private val shuffled = sortMedia(List(200) { id ->
        MediaRecord(id.toLong(), "content://media/external/images/media/$id", "IMG_$id.jpg", "DCIM/ATLAS-SYNTHETIC/",
            1_000L + id, 1_790_000_000_000L + id, isVideo = false, widthPixels = 60, heightPixels = 40)
    }, MediaSort(MediaSortKey.RANDOM, SortDirection.DESCENDING), 23L)
    private var closedOn: String? = null

    @Before fun images() = SingletonImageLoader.setUnsafe(ImageLoader.Builder(RuntimeEnvironment.getApplication())
        .components { add(coil3.intercept.Interceptor { chain ->
            SuccessResult(pixel.asImage(), chain.request, DataSource.MEMORY)
        }) }.build())

    @After fun restore() = SingletonImageLoader.reset()

    @Test fun caughtAndThrownBack() = catchAndThrowBack(withoutAnimations = false)
    @Test fun caughtAndThrownBackWithoutAnimations() = catchAndThrowBack(withoutAnimations = true)

    private fun catchAndThrowBack(withoutAnimations: Boolean) {
        rule.setContent {
            AtlasGalleryTheme {
                CompositionLocalProvider(LocalViewerAnimationsDisabled provides { withoutAnimations }) {
                    GalleryViewer(shuffled, shuffled[START].uri, onExitSettledUri = { closedOn = it }) {}
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val strip = rule.onNodeWithTag("atlas-filmstrip")
        var frame = 0
        val wrong = mutableListOf<String>()
        fun step() {
            rule.mainClock.advanceTimeByFrame()
            frame++
            val shown = shown()
            val off = distanceFromMiddle(shown)
            // Half a place plus a pixel: the shown photo is the nearest one to the middle.
            if (off > place / 2 + 1) wrong += "frame $frame: photo $shown is $off px from the middle"
        }
        fun throwStrip(from: Float, by: Float) {
            strip.performTouchInput { down(Offset(width * from, centerY)) }
            repeat(6) { strip.performTouchInput { moveBy(Offset(width * by / 6, 0f), delayMillis = 0) }; step() }
            strip.performTouchInput { up() }
        }
        throwStrip(from = .85f, by = -.6f)
        repeat(6) { step() }
        val caught = shown()
        val before = position()
        step()
        assertTrue("still gliding when it is caught", position() != before)
        throwStrip(from = .2f, by = .6f)
        val back = mutableListOf(shown())
        repeat(6) { step(); back += shown() }
        val turned = shown()
        repeat(240) { step(); back += shown() }
        val rest = position()
        repeat(10) { step() }
        assertEquals("it came to rest", rest, position())
        assertEquals("frames with another photo than the middle one", emptyList<String>(), wrong)
        assertEquals("on the way back no photo comes after an earlier one", back.sortedDescending(), back)
        assertTrue("thrown on: $caught", caught > START)
        assertTrue("and back: $caught, $turned, ${shown()}", turned < caught && shown() < turned)
        assertTrue("in the middle", distanceFromMiddle(shown()) < 2f)
        rule.mainClock.autoAdvance = true
        val last = shown()
        rule.onNodeWithTag("atlas-back").performClick()
        rule.waitForIdle()
        assertEquals("Back hands over the photo that was shown", shuffled[last].uri, closedOn)
    }

    private val place get() = 48 * rule.density.density

    private fun shown() = rule.onNodeWithTag("atlas-photo-counter").fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString("") { it.text }.substringBefore(" of ").toInt() - 1

    private fun distanceFromMiddle(index: Int): Float {
        val middle = rule.onNodeWithTag("atlas-filmstrip").fetchSemanticsNode().boundsInRoot.center.x
        val tile = rule.onAllNodesWithTag("atlas-thumbnail-$index").fetchSemanticsNodes().firstOrNull() ?: return Float.MAX_VALUE
        return abs(tile.positionInRoot.x + tile.size.width / 2f - middle)
    }

    /** Where the strip stands, in pixels from its start. */
    private fun position(): Float = shown().let { index ->
        index * place - rule.onNodeWithTag("atlas-thumbnail-$index").fetchSemanticsNode().positionInRoot.x
    }

    private companion object { const val START = 100 }
}
