package nl.atlas.gallery

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import nl.atlas.gallery.featuredesign.drawDarkInParts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2684: the dark under the large photo's words is drawn in parts of two colours, because one gradient of
 * five parts crashes the test emulator. It has to look like that one gradient, without a line where
 * two parts meet.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class HeroDarkJvmTest {
    /** The red of every pixel row, drawn over white. */
    private fun rows(height: Int, dark: DrawScope.() -> Unit): List<Int> {
        val picture = ImageBitmap(3, height)
        CanvasDrawScope().draw(Density(2.8125f), LayoutDirection.Ltr, Canvas(picture), Size(3f, height.toFloat())) {
            drawRect(Color.White)
            dark()
        }
        val pixels = picture.toPixelMap()
        return (0 until height).map { Math.round(pixels[1, it].red * 255) }
    }

    @Test fun thePartsLookLikeOneGradient() {
        // The words' block from one short line to a name of two lines at the largest font.
        for (height in listOf(271, 333, 358, 401, 517, 640, 903)) {
            val words = (80 * 2.8125f / height).coerceAtMost(1f)
            val stops = arrayOf(0f to 0f, words * .25f to .06f, words * .5f to .22f, words * .75f to .42f,
                words to .54f, 1f to .72f)
            val one = rows(height) {
                drawRect(Brush.verticalGradient(*stops.map { it.first to Color.Black.copy(alpha = it.second) }
                    .toTypedArray()))
            }
            val parts = rows(height) { drawDarkInParts(*stops) }
            assertEquals("height $height", one, parts)
            assertTrue("height $height: the dark grows from clear (${parts.first()}) to .72 (${parts.last()})",
                parts.first() >= 254 && parts.last() in 70..73 )
        }
    }

    @Test fun aNameThatFillsTheWholeFadeHasNoEmptyPart() {
        val parts = rows(200) { drawDarkInParts(0f to 0f, .25f to .06f, .5f to .22f, .75f to .42f, 1f to .54f, 1f to .72f) }
        assertTrue("ends at .54 (${parts.last()})", parts.last() in 116..119)
    }
}
