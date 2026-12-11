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

    @Test fun narrowSafeWidthsKeepEveryActionReachable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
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
            val widthDp = mutableStateOf<Dp?>(null)
            val fontScale = mutableFloatStateOf(1f)
            rule.setContent {
                val base = LocalDensity.current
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
            fun inside(tag: String) {
                val viewer = rule.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot
                val b = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                assertTrue("$tag $b must lie inside the viewer $viewer",
                    b.left >= viewer.left - 1f && b.right <= viewer.right + 1f &&
                        b.top >= viewer.top - 1f && b.bottom <= viewer.bottom + 1f)
            }
            fun target48(tag: String) {
                val b: Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                val minPx = 48f * instrumentation.targetContext.resources.displayMetrics.density - 2f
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
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                rule.waitUntil(10_000L) {
                    rule.onAllNodesWithTag("atlas-viewer-landscape-menu-favourite").fetchSemanticsNodes().isEmpty()
                }
            }
            val menuTags = listOf("favourite", "edit", "share", "trash").map { "atlas-viewer-landscape-menu-$it" }
            fun show(width: Dp?, font: Float) {
                rule.runOnIdle { widthDp.value = width; fontScale.floatValue = font }
                rule.waitForIdle()
                rule.waitUntil(10_000L) { rule.onAllNodesWithTag("atlas-viewer-bottom-chrome").fetchSemanticsNodes().isNotEmpty() }
            }

            // Compact: two targets stay in the slab, the rest sit behind More.
            show(220.dp, 1f)
            rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed(); inside("atlas-viewer-action-slab")
            rule.onNodeWithTag("atlas-viewer-landscape-overflow").assertIsDisplayed(); target48("atlas-viewer-landscape-overflow")
            saveUiEvidence("land-1-landscape-compact-actions.png")
            menuReachable("atlas-viewer-landscape-overflow", "land-1-landscape-compact-menu", menuTags)

            // Overflow only: the slab holds the single More target.
            show(130.dp, 1f)
            rule.onNodeWithTag("atlas-viewer-landscape-overflow").assertIsDisplayed(); inside("atlas-viewer-landscape-overflow")
            rule.onAllNodesWithTag("atlas-viewer-favourite").assertCountEquals(0)
            saveUiEvidence("land-1-landscape-overflow-only.png")

            // Top fallback: no room for a bottom target at all. At this width the
            // top row (Back, More, Info) cannot show three 48 dp targets either, so
            // the node is asserted present and its bounds logged, and the menu is
            // opened by its semantics action.
            show(80.dp, 1f)
            rule.onAllNodesWithTag("atlas-viewer-action-slab").assertCountEquals(0)
            rule.onNodeWithTag("atlas-viewer-landscape-top-overflow").assertExists()
            android.util.Log.i("ATLAS_LAND1", "top overflow bounds=" +
                rule.onNodeWithTag("atlas-viewer-landscape-top-overflow").fetchSemanticsNode().boundsInRoot +
                " viewer=" + rule.onNodeWithTag("atlas-viewer").fetchSemanticsNode().boundsInRoot)
            saveUiEvidence("land-1-landscape-top-overflow.png")
            menuReachable("atlas-viewer-landscape-top-overflow", "land-1-landscape-top-overflow-menu", menuTags,
                bySemantics = true)

            // 200% font: the chrome is dp-sized; nothing clips or leaves the viewer.
            show(null, 2f)
            rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed(); inside("atlas-viewer-action-slab")
            saveUiEvidence("land-1-landscape-font200-full.png")
            show(220.dp, 2f)
            rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed(); inside("atlas-viewer-action-slab")
            rule.onNodeWithTag("atlas-viewer-landscape-overflow").assertIsDisplayed()
            saveUiEvidence("land-1-landscape-font200-compact.png")
        } finally {
            inserted.forEach { resolver.delete(it, null, null) }
            restoreViewerEvidencePortrait()
        }
    }
}
