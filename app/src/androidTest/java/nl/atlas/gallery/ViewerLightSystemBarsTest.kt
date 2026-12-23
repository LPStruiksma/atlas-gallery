package nl.atlas.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** #680: the viewer must own dark system bars even when entered from a light gallery. */
@RunWith(AndroidJUnit4::class)
class ViewerLightSystemBarsTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(rule)

    @Test fun lightViewerAndDetailsHaveDarkBarsThenRestoreGalleryBars() =
        verifyViewerAndDetails(dark = false)

    @Test fun darkViewerAndDetailsHaveDarkBarsThenRestoreGalleryBars() =
        verifyViewerAndDetails(dark = true)

    private fun verifyViewerAndDetails(dark: Boolean) {
        val mode = if (dark) "dark" else "light"
        val photo = MediaRecord(
            id = 680L, uri = "content://synthetic-atlas-test/images/680",
            name = "Fictional-680.jpg", relativePath = "DCIM/ATLAS-680/",
            sizeBytes = 1_234_567L, takenAtMillis = 1_600_000_000_000L,
            isVideo = false
        )
        val photos = listOf(photo)
        val viewerOpen = mutableStateOf(false)
        var window: Window? = null
        var originalContrast: Boolean? = null

        rule.setContent {
            val view = LocalView.current
            SideEffect {
                val activity = view.context.testActivity()
                window = activity?.window
                if (!viewerOpen.value) activity?.window?.let {
                    applyAtlasSystemBars(it, dark = dark)
                }
            }
            AtlasGalleryTheme(dark = dark) {
                if (viewerOpen.value) {
                    // Real routes paint a dark edge-to-edge Surface behind transparent
                    // Android 15+ system bars. Exercise that path, not a white test root.
                    AtlasDarkRoute {
                        GalleryViewer(photos, photo.uri, onBack = { viewerOpen.value = false })
                    }
                } else {
                    Box(Modifier.fillMaxSize().background(
                        if (dark) androidx.compose.ui.graphics.Color(0xFF0B0D10)
                        else androidx.compose.ui.graphics.Color.White
                    ).testTag("test-light-gallery"))
                }
            }
        }

        rule.onNodeWithTag("test-light-gallery").assertExists()
        rule.runOnIdle {
            val w = requireNotNull(window)
            originalContrast = w.isNavigationBarContrastEnforced
            // Target 36 uses enforced edge-to-edge on API 35+: the Window
            // color getters can return transparent even while the real pixels
            // behind navigation are correct. Inspect those pixels below.
            if (Build.VERSION.SDK_INT < 35) {
                assertEquals(if (dark) Color.rgb(11, 13, 16) else Color.WHITE, w.navigationBarColor)
            }
            assertEquals(!dark, WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars)
            viewerOpen.value = true
        }
        rule.onNodeWithTag("atlas-viewer").assertExists()
        rule.runOnIdle {
            val w = requireNotNull(window)
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            if (Build.VERSION.SDK_INT < 35) {
                assertEquals("status backdrop", Color.BLACK, w.statusBarColor)
                assertEquals("3-button nav backdrop", Color.BLACK, w.navigationBarColor)
            }
            assertFalse("no grey system contrast scrim", w.isNavigationBarContrastEnforced)
            assertFalse("status icons stay white", controller.isAppearanceLightStatusBars)
            assertFalse("navigation icons stay white", controller.isAppearanceLightNavigationBars)
        }
        rule.waitForIdle()
        assertNavigationPixels("viewer $mode", light = false)
        saveUiEvidence("680-viewer-$mode.png")

        try {
            rotateViewerEvidenceLandscape()
            rule.waitUntil(10_000L) {
                rule.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot
                    .let { it.width > it.height }
            }
            assertViewerChromeClearsLandscapeCutout(requireNotNull(window), rule)
            saveUiEvidence("viewer-142-photo-landscape-cutout-$mode.png")
        } finally {
            restoreViewerEvidencePortrait()
        }
        rule.waitUntil(10_000L) {
            rule.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot
                .let { it.height > it.width }
        }

        rule.onNodeWithTag("atlas-viewer-details-open").performClick()
        rule.onNodeWithTag("atlas-viewer-details").assertExists()
        // This synthetic item has no modified timestamp, so Album is the final row.
        // Scroll its value (below Type / Photo), not Resolution a few rows above.
        val facts = viewerDetailsFacts(photo)
        assertTrue("fixture must end at Album", facts.modifiedAtMillis == null)
        // The final-row value can be unplaced before the sheet scrolls.
        // Bring its label into view first; still assert the value itself.
        assertEquals("ATLAS-680", facts.album)
        // The sheet covers the lower half; scroll it as a person does
        // before bringing the final value into view.
        rule.onNodeWithTag("atlas-details-content").performTouchInput { swipeUp() }
        rule.waitForIdle()
        rule.onNodeWithText("Album", substring = false).performScrollTo()
        val albumValue = rule.onNodeWithText(facts.album, substring = false)
        albumValue.performScrollTo()
        albumValue.assertIsDisplayed()
        rule.waitForIdle()
        // Bounds include the actual value, not just its label. The last row
        // must clear Android's 3-button navigation area before the PNG is saved.
        val albumBottom = albumValue.fetchSemanticsNode().boundsInWindow.bottom
        // The sheet semantics tag is a layout node, not the window's bottom edge.
        // On an expanded sheet its local bounds can end well above the viewport,
        // falsely failing an otherwise visible Album value. Compare against
        // the actual window edge and preserve the full navigation-bar inset.
        val decor = requireNotNull(window).decorView
        val navBottom = ViewCompat.getRootWindowInsets(decor)
            ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars())?.bottom ?: -1
        assertTrue("navigation inset unavailable: $navBottom", navBottom > 0)
        val safeBottom = decor.height - navBottom
        assertTrue("Album value overlaps navigation: album=$albumBottom safe=$safeBottom nav=$navBottom",
            albumBottom <= safeBottom)
        // #142: the sheet is a page in the theme's own ground, down to the screen's
        // edge, so a light phone gets a light navigation band with dark icons on it.
        assertNavigationPixels("details $mode", light = !dark)
        rule.runOnIdle {
            val w = requireNotNull(window)
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            assertEquals("navigation icons follow the sheet", !dark, controller.isAppearanceLightNavigationBars)
            assertFalse("status icons stay white over the photo", controller.isAppearanceLightStatusBars)
        }
        saveUiEvidence("680-details-$mode.png")

        rule.runOnIdle { viewerOpen.value = false }
        rule.onNodeWithTag("test-light-gallery").assertExists()
        rule.runOnIdle {
            val w = requireNotNull(window)
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            if (Build.VERSION.SDK_INT < 35) {
                assertEquals(if (dark) Color.rgb(11, 13, 16) else Color.WHITE, w.statusBarColor)
                assertEquals(if (dark) Color.rgb(11, 13, 16) else Color.WHITE, w.navigationBarColor)
            }
            assertEquals(originalContrast, w.isNavigationBarContrastEnforced)
            assertEquals("gallery restores status icon contrast", !dark, controller.isAppearanceLightStatusBars)
            assertEquals("gallery restores nav icon contrast", !dark, controller.isAppearanceLightNavigationBars)
        }
    }

    /**
     * Pixel proof of the actual 3-button band on edge-to-edge Android.
     * Compose idle does not mean SurfaceFlinger has composited the new route:
     * one CI shot right after opening the viewer still showed the white
     * gallery (#82, mean 0.977). Poll for up to 5 s; the threshold is unchanged.
     */
    private fun assertNavigationPixels(phase: String, light: Boolean) {
        val deadline = android.os.SystemClock.uptimeMillis() + 5_000L
        fun matches(mean: Double) = if (light) mean > 0.65 else mean < 0.35
        var mean = navigationBandMean(phase)
        while (!matches(mean) && android.os.SystemClock.uptimeMillis() < deadline) {
            Thread.sleep(250L)
            mean = navigationBandMean(phase)
        }
        assertTrue("$phase: navigation area is ${if (light) "dark" else "light"} (mean $mean)", matches(mean))
    }

    private fun navigationBandMean(phase: String): Double {
        val shot = requireNotNull(
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        ) { "No screenshot for $phase" }
        try {
            var total = 0.0
            var samples = 0
            for (y in shot.height - 48 until shot.height step 4) {
                for (x in 0 until shot.width step 8) {
                    val c = shot.getPixel(x, y)
                    total += (0.2126 * Color.red(c) + 0.7152 * Color.green(c) +
                        0.0722 * Color.blue(c)) / 255.0
                    samples++
                }
            }
            return total / samples
        } finally {
            shot.recycle()
        }
    }
}

// `wm set-user-rotation` is not a command on API 31+, so the shell form left the
// display at ROTATION_0 and the landscape wait timed out (run 43772085639).
// UiAutomation rotates the display directly; the debug manifest lets the test
// ComponentActivity take the change without being recreated, so the composed
// viewer stays on screen.
internal fun rotateViewerEvidenceLandscape() {
    InstrumentationRegistry.getInstrumentation().uiAutomation
        .setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
}

internal fun restoreViewerEvidencePortrait() {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
    automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
}

private fun assertViewerChromeClearsLandscapeCutout(window: Window, rule: androidx.compose.ui.test.junit4.ComposeTestRule) {
    val insets = ViewCompat.getRootWindowInsets(window.decorView)
        ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout())
        ?: error("Landscape display-cutout insets unavailable")
    assertTrue("Pixel emulator profile must expose a landscape cutout: $insets",
        insets.left > 0 || insets.right > 0)
    val back = rule.onNodeWithTag("atlas-back").fetchSemanticsNode().boundsInWindow
    val details = rule.onNodeWithTag("atlas-viewer-details-open").fetchSemanticsNode().boundsInWindow
    assertTrue("Back overlaps left cutout: $back / $insets", back.left >= insets.left)
    assertTrue("Details overlaps right cutout: $details / $insets",
        details.right <= window.decorView.width - insets.right)
}

private tailrec fun Context.testActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.testActivity()
    else -> null
}
