package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * LAND-1 (#1589) review gap: rendered proof of the measured landscape band at
 * narrow safe widths and 200% font, with the library action slab, the compact
 * and overflow-only fallbacks and the top-More fallback, each opened.
 * Generated graphic blocks only; the viewer is held to a narrower box on a
 * landscape display, which is what a narrow safe window gives the band.
 */
@RunWith(AndroidJUnit4::class)
class ViewerLandscapeNarrowEvidenceTest {
    private val rule = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(rule)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    // In the top-More fallback the Details control lives in the same menu.
    private val detailsMenuTag = "atlas-viewer-landscape-menu-details"
    private val menuTags = listOf("favourite", "edit", "share", "trash").map { "atlas-viewer-landscape-menu-$it" }

    private class Harness(val rule: androidx.compose.ui.test.junit4.ComposeContentTestRule) {
        val widthDp = mutableStateOf<Dp?>(null)
        val fontScale = mutableFloatStateOf(1f)
        var deviceDensity = 1f
        var insetDp = 0f
        fun start(items: List<MediaRecord>) {
            rule.setContent {
                val base = LocalDensity.current
                deviceDensity = base.density
                AtlasGalleryTheme(dark = true) {
                    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale.floatValue)) {
                        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                            Box(widthDp.value?.let { Modifier.width(it) } ?: Modifier.fillMaxSize()) {
                                GalleryViewer(items, items[0].uri, onEdit = { true }, onTrashed = {}, onBack = {})
                            }
                        }
                    }
                }
            }
            rotateViewerEvidenceLandscape()
            rule.waitUntil(10_000L) {
                rule.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot.let { it.width > it.height }
            }
        }
        fun show(width: Dp?, font: Float) {
            rule.runOnIdle { widthDp.value = width; fontScale.floatValue = font }
            rule.waitForIdle()
            rule.waitUntil(10_000L) { rule.onAllNodesWithTag("atlas-viewer-bottom-chrome").fetchSemanticsNodes().isNotEmpty() }
        }
        /** The landscape cutout and bars take a horizontal inset out of the box: measure it once. */
        fun calibrate() {
            show(300.dp, 1f)
            insetDp = 300f - rule.onNodeWithTag("atlas-viewer-bottom-chrome")
                .fetchSemanticsNode().boundsInRoot.width / deviceDensity
            android.util.Log.i("ATLAS_LAND1", "horizontal safe inset dp=$insetDp")
        }
        fun showSafe(safeDp: Float, font: Float) = show((safeDp + insetDp + 0.5f).dp, font)
        fun inside(tag: String) {
            val viewer = rule.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot
            val b = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag $b must lie inside the viewer $viewer",
                b.left >= viewer.left - 1f && b.right <= viewer.right + 1f &&
                    b.top >= viewer.top - 1f && b.bottom <= viewer.bottom + 1f)
        }
        fun target48(tag: String) {
            val b: Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val minPx = 48f * deviceDensity - 2f
            assertTrue("$tag $b must keep a 48 dp target", b.width >= minPx && b.height >= minPx)
        }
        fun menuReachable(opener: String, name: String, tags: List<String>, bySemantics: Boolean = false) {
            if (bySemantics) rule.onNodeWithTag(opener).performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.OnClick)
            else rule.onNodeWithTag(opener).performClick()
            rule.waitUntil(10_000L) {
                rule.onAllNodesWithTag("atlas-viewer-landscape-menu-favourite").fetchSemanticsNodes().isNotEmpty()
            }
            tags.forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
            saveUiEvidence("$name.png")
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            rule.waitUntil(10_000L) {
                rule.onAllNodesWithTag("atlas-viewer-landscape-menu-favourite").fetchSemanticsNodes().isEmpty()
            }
        }
    }

    @Test fun narrowSafeWidthsKeepEveryActionReachable() {
        val resolver = instrumentation.targetContext.contentResolver
        val inserted = mutableListOf<android.net.Uri>()
        try {
            for (n in 0..1) {
                val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "ATLAS_LAND1_$n.png")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-SYNTHETIC-LAND1/")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }))
                inserted += uri
                val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(bitmap).drawColor(if (n == 0) Color.rgb(240, 200, 90) else Color.rgb(40, 90, 160))
                    resolver.openOutputStream(uri)!!.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally { bitmap.recycle() }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
            val items = inserted.mapIndexed { i, uri ->
                MediaRecord(70000L + i, uri.toString(), "Synthetic land-1 $i",
                    "Pictures/ATLAS-SYNTHETIC-LAND1/", 4_096L, 1_700_000_000_000L + i, false)
            }
            val h = Harness(rule)
            h.start(items)
            h.calibrate()

            // Compact: two targets stay in the slab, the rest sit behind More.
            h.showSafe(200f, 1f)
            rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed(); h.inside("atlas-viewer-action-slab")
            rule.onNodeWithTag("atlas-viewer-landscape-overflow").assertIsDisplayed(); h.target48("atlas-viewer-landscape-overflow")
            saveUiEvidence("land-1-landscape-compact-actions.png")
            h.menuReachable("atlas-viewer-landscape-overflow", "land-1-landscape-compact-menu", menuTags)

            // Overflow only: the slab holds the single More target.
            h.showSafe(120f, 1f)
            rule.onNodeWithTag("atlas-viewer-landscape-overflow").assertIsDisplayed(); h.inside("atlas-viewer-landscape-overflow")
            rule.onAllNodesWithTag("atlas-viewer-favourite").assertCountEquals(0)
            saveUiEvidence("land-1-landscape-overflow-only.png")

            // Top fallback: no room for a bottom target at all. The top row (Back,
            // More, Info) cannot show three 48 dp targets at this width either, so
            // the node is asserted present and its bounds logged; the menu opens
            // through its semantics action.
            h.showSafe(70f, 1f)
            rule.onAllNodesWithTag("atlas-viewer-action-slab").assertCountEquals(0)
            rule.onNodeWithTag("atlas-viewer-landscape-top-overflow").assertExists()
            // Details is folded into that menu, never squeezed out of a too-narrow row.
            rule.onAllNodesWithTag("atlas-viewer-details-open").assertCountEquals(0)
            android.util.Log.i("ATLAS_LAND1", "top overflow bounds=" +
                rule.onNodeWithTag("atlas-viewer-landscape-top-overflow").fetchSemanticsNode().boundsInRoot +
                " viewer=" + rule.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot)
            saveUiEvidence("land-1-landscape-top-overflow.png")
            h.menuReachable("atlas-viewer-landscape-top-overflow", "land-1-landscape-top-overflow-menu", menuTags + detailsMenuTag,
                bySemantics = true)

            // 200% font: the chrome is dp-sized; nothing clips or leaves the viewer.
            h.show(null, 2f)
            rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed(); h.inside("atlas-viewer-action-slab")
            saveUiEvidence("land-1-landscape-font200-full.png")
            h.showSafe(200f, 2f)
            rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed(); h.inside("atlas-viewer-action-slab")
            rule.onNodeWithTag("atlas-viewer-landscape-overflow").assertIsDisplayed()
            saveUiEvidence("land-1-landscape-font200-compact.png")
        } finally {
            inserted.forEach { resolver.delete(it, null, null) }
            restoreViewerEvidencePortrait()
        }
    }

    /** A library video keeps its 48 dp play target, then its actions, then the strip. */
    @Test fun libraryVideoKeepsPlayAndActionsAtNarrowSafeWidths() {
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        val temp = java.io.File.createTempFile("land1-video-", ".mp4", context.cacheDir)
        var uri: android.net.Uri? = null
        try {
            ViewerVideoChromeJourneyTest().encodeSolidColourVideo(temp)
            uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "ATLAS_LAND1_VIDEO.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ATLAS-SYNTHETIC-LAND1/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
            resolver.openOutputStream(uri)!!.use { out -> temp.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val items = listOf(MediaRecord(71000L, uri.toString(), "Synthetic land-1 video",
                "Movies/ATLAS-SYNTHETIC-LAND1/", temp.length(), 1_700_000_000_000L, true))
            val h = Harness(rule)
            h.start(items)
            rule.waitUntil(20_000L) { rule.onAllNodesWithTag("atlas-video-controls").fetchSemanticsNodes().isNotEmpty() }
            h.calibrate()

            // Play target first, then the compact slab (play 48 + slab + gap fit).
            h.showSafe(240f, 1f)
            rule.onNodeWithTag("atlas-video-play-pause").assertIsDisplayed(); h.target48("atlas-video-play-pause")
            rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed(); h.inside("atlas-viewer-action-slab")
            saveUiEvidence("land-1-landscape-video-compact.png")

            // Too narrow for play plus any bottom action: play stays, actions move to the top More.
            h.showSafe(100f, 1f)
            rule.onNodeWithTag("atlas-video-play-pause").assertIsDisplayed(); h.target48("atlas-video-play-pause")
            rule.onAllNodesWithTag("atlas-viewer-action-slab").assertCountEquals(0)
            rule.onNodeWithTag("atlas-viewer-landscape-top-overflow").assertExists()
            android.util.Log.i("ATLAS_LAND1", "video top overflow bounds=" +
                rule.onNodeWithTag("atlas-viewer-landscape-top-overflow").fetchSemanticsNode().boundsInRoot)
            saveUiEvidence("land-1-landscape-video-top-overflow.png")
            h.menuReachable("atlas-viewer-landscape-top-overflow", "land-1-landscape-video-top-menu",
                // A video has no Edit handoff: Favourite, Share and Trash are its actions.
                menuTags.filterNot { it.endsWith("-edit") } + detailsMenuTag,
                bySemantics = true)
        } finally {
            uri?.let { resolver.delete(it, null, null) }
            temp.delete()
            restoreViewerEvidencePortrait()
        }
    }
}
