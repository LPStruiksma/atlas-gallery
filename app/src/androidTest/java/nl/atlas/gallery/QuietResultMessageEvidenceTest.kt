package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferResult
import nl.atlas.gallery.featureorganization.SamsungSelectionBottomBar
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featureorganization.albumTransferMessage
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.captureWhole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * BRAND-V10 Phase A (#794): the selection result message in Quiet Frame v3 at the
 * S24+ size, light and dark, 100% and 200% font. Synthetic tiles and copy only.
 * States: a plain result, a result with the album Undo (the only action the app
 * offers), a long partial Move with failures, and a refused Trash. Checks the mist
 * surface colour in the render, text/action contrast, the 48 dp Undo node, and
 * that Undo runs once and clears the message.
 */
@RunWith(AndroidJUnit4::class)
class QuietResultMessageLightEvidenceTest : QuietResultMessageEvidence(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class QuietResultMessageDarkEvidenceTest : QuietResultMessageEvidence(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class QuietResultMessageLightLargeFontEvidenceTest : QuietResultMessageEvidence(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class QuietResultMessageDarkLargeFontEvidenceTest : QuietResultMessageEvidence(dark = true, fontScale = 2f)

abstract class QuietResultMessageEvidence(private val dark: Boolean, private val fontScale: Float) {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    private val variant = (if (dark) "dark" else "light") + if (fontScale > 1f) "-font200" else "-font100"
    private fun capture(state: String) = saveUiEvidence("quiet-result-794-$variant-$state.png")

    @Test fun quietMessageStates() {
        val messages = SelectionResultMessages()
        var surface = Color.Unspecified
        var ink = Color.Unspecified
        var action = Color.Unspecified
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                surface = MaterialTheme.colorScheme.surfaceContainerHigh
                ink = MaterialTheme.colorScheme.onSurface
                action = MaterialTheme.colorScheme.primary
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SelectionResultSnackbarHost(messages) },
                    bottomBar = {
                        SamsungSelectionBottomBar(count = 3, enabled = true, allFavourite = false,
                            onShare = {}, onTrash = {}, onFavourite = {})
                    }
                ) { insets ->
                    // Photos draw under the message: alternate near-white and near-black tiles.
                    LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = insets.calculateTopPadding())) {
                        items(64) { i ->
                            val bright = (i / 4 + i) % 2 == 0
                            Box(Modifier.padding(1.dp).aspectRatio(1f).background(
                                if (bright) Color(0xFFF7F4EC) else Color(0xFF0E1214)))
                        }
                    }
                }
            }
        }

        // Text and the lapis action meet 4.5:1 on the mist surface (Quiet Frame v3).
        compose.waitForIdle()
        assertTrue("ink contrast ${contrast(ink, surface)}", contrast(ink, surface) >= 4.5)
        assertTrue("action contrast ${contrast(action, surface)}", contrast(action, surface) >= 4.5)

        val plain = "Moved selected items to Android Trash"
        compose.runOnIdle { messages.show(plain) }
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText(plain))
        assertSurfaceIsMist(surface)
        capture("plain")

        var undone = 0
        compose.runOnIdle {
            messages.show("Added 3 photos to Summer holiday",
                action = SelectionResultAction("Undo", "atlas-album-undo") { undone++ })
        }
        compose.waitForNode(hasTestTag("atlas-album-undo"))
        val undo = compose.onNodeWithTag("atlas-album-undo").getUnclippedBoundsInRoot()
        assertTrue("Undo height ${undo.height}", undo.height >= 48.dp)
        assertTrue("Undo width ${undo.width}", undo.width >= 48.dp)
        assertSurfaceIsMist(surface)
        capture("undo")
        compose.onNodeWithTag("atlas-album-undo").performClick()
        compose.waitForIdle()
        assertEquals(1, undone)
        compose.onNodeWithTag("atlas-selection-result").assertDoesNotExist()

        val partial = albumTransferMessage(AlbumTransferMode.MOVE, "Summer holiday Friesland 2026",
            AlbumTransferResult(done = 37, failed = 3, skipped = 5))
        compose.runOnIdle { messages.show(partial) }
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText(partial))
        assertSurfaceIsMist(surface)
        capture("failed-move-long")

        val refused = "Selected files changed or became inaccessible. Select again; nothing was trashed."
        compose.runOnIdle { messages.show(refused) }
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText(refused))
        compose.onAllNodes(hasTestTag("atlas-selection-result")).fetchSemanticsNodes().let {
            assertEquals("one message at a time", 1, it.size)
        }
        capture("refused-trash")
    }

    /** Sample the surface just inside its top edge, clear of text and the rounded corners. */
    private fun assertSurfaceIsMist(expected: Color) {
        val pixels = compose.onNodeWithTag("atlas-selection-result").captureWhole().toPixelMap()
        val sample = pixels[pixels.width / 2, min(pixels.height - 1, 6)]
        val delta = max(abs(sample.red - expected.red), max(abs(sample.green - expected.green),
            abs(sample.blue - expected.blue)))
        assertTrue("surface $sample is not mist $expected", delta <= 0.03f)
    }
}

private fun contrast(a: Color, b: Color): Double {
    val la = a.luminance() + 0.05
    val lb = b.luminance() + 0.05
    return (max(la, lb) / min(la, lb)).toDouble()
}
