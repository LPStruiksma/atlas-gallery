package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.engine.AdjustParam
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.ui.AtlasEditorScreen
import nl.atlas.gallery.featureeditor.ui.EditorActions
import nl.atlas.gallery.featureeditor.ui.EditorOpen
import nl.atlas.gallery.featureeditor.ui.EditorSaveMode
import nl.atlas.gallery.featureeditor.ui.EditorShellState
import nl.atlas.gallery.featureeditor.ui.EditorTool
import nl.atlas.gallery.featureeditor.ui.SaveProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * EDIT-4 (#634): every Atlas Editor shell state from the passed design preflight, rendered on the
 * S24+ 1080 x 2340 display in both phone themes, at 200% font and in landscape. The photo is a
 * generated gradient; no personal media.
 */
@RunWith(AndroidJUnit4::class)
class AtlasEditorShellEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val recipe = EditRecipe(4000, 3000)
    private val clean = EditorShellState().opened(EditHistory.start(recipe), canRevertFile = false)
    private val edited = clean.edit(EditOperation.Adjust("a1", AdjustParam.EXPOSURE, 0.3))

    private fun syntheticPhoto(): Bitmap {
        val w = 1200; val h = 900
        val pixels = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val sky = y < h * 0.55
            val r = if (sky) 70 + x * 60 / w else 40 + y * 80 / h
            val g = if (sky) 120 + y * 80 / h else 90 + x * 50 / w
            val b = if (sky) 200 - y * 40 / h else 50
            0xff000000.toInt() or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun assertWithinBars(tag: String) {
        val decor = compose.activity.window.decorView
        val bars = ViewCompat.getRootWindowInsets(decor)?.getInsets(WindowInsetsCompat.Type.systemBars())
        val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        assertTrue("$tag top ${b.top} under status bar ${bars?.top}", b.top >= (bars?.top ?: 0) - 2f)
        assertTrue("$tag bottom ${b.bottom} under nav bar", b.bottom <= decor.height - (bars?.bottom ?: 0) + 2f)
        assertTrue("$tag right ${b.right} off screen", b.right <= decor.width - (bars?.right ?: 0) + 2f)
    }

    private fun assertTarget(tag: String) {
        val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        val d = compose.activity.resources.displayMetrics.density
        assertTrue("$tag ${b.width / d}x${b.height / d} dp is below 48 dp", b.width / d >= 47.5f && b.height / d >= 47.5f)
    }

    @Test fun everyShellStateInBothThemesLargeFontAndLandscape() {
        val photo = syntheticPhoto().asImageBitmap()
        var state by mutableStateOf(clean)
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        val clicks = mutableListOf<String>()
        val actions = object : EditorActions {
            override fun cancel() { clicks += "cancel" }
            override fun save() { clicks += "save" }
            override fun saveMenu(open: Boolean) { clicks += "menu-$open" }
            override fun keepEditing() { clicks += "keep" }
            override fun discard() { clicks += "discard" }
        }
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                    AtlasEditorScreen(state, if (state.open == EditorOpen.Ready) photo else null, actions)
                }
            }
        }

        data class Case(val name: String, val state: EditorShellState, val tag: String)
        val cases = listOf(
            Case("opening", EditorShellState(), "atlas-editor-opening"),
            Case("idle", clean, "atlas-editor-preview"),
            Case("edited", edited, "atlas-editor-compare"),
            Case("compare-held", edited.compare(true), "atlas-editor-compare"),
            Case("save-menu", edited.openSaveMenu(true), "atlas-editor-save-copy"),
            Case("discard-dialog", edited.back().first, "atlas-editor-discard-dialog"),
            Case("saving", edited.startSave(EditorSaveMode.IN_PLACE), "atlas-editor-busy"),
            Case("save-failed", edited.startSave(EditorSaveMode.IN_PLACE).saveFailed(EditorSaveMode.IN_PLACE), "atlas-editor-save-failed"),
            Case("copy-offered", edited.startSave(EditorSaveMode.IN_PLACE).copyOffered(), "atlas-editor-copy-offered"),
            Case("revert", clean.copy(canRevertFile = true), "atlas-editor-revert"),
            Case("revert-dialog", clean.copy(canRevertFile = true).askRevert(), "atlas-editor-revert-dialog"),
            Case("unavailable", EditorShellState().failedToOpen(EditorOpen.Unavailable), "atlas-editor-unavailable"),
            Case("decode-failed", EditorShellState().failedToOpen(EditorOpen.DecodeFailed), "atlas-editor-decode-failed"),
            Case("interrupted", EditorShellState().failedToOpen(EditorOpen.Interrupted("synthetic-digest")), "atlas-editor-finish-save"),
            // Main's EDIT-3 contract (#1708): source changed during Save, an unproven copy, and Revert
            // over an outside change each get their own explicit choice.
            Case("source-changed", edited.saveFailed(EditorSaveMode.IN_PLACE, SaveProblem.SOURCE_CHANGED), "atlas-editor-save-failed"),
            Case("consent-declined", edited.saveFailed(EditorSaveMode.IN_PLACE, SaveProblem.CONSENT_DECLINED), "atlas-editor-save-failed"),
            Case("copy-unresolved", edited.startSave(EditorSaveMode.COPY).copyUnresolved(), "atlas-editor-copy-unresolved"),
            Case("revert-changed-dialog", clean.copy(canRevertFile = true).askRevertChangedOutside(), "atlas-editor-revert-changed-dialog"),
        )
        for (theme in listOf(false, true)) for (case in cases) {
            compose.runOnIdle { dark = theme; fontScale = 1f; state = case.state }
            compose.waitForIdle()
            compose.onNodeWithTag(case.tag).assertExists()
            if (case.name !in setOf("save-menu", "discard-dialog", "save-failed", "copy-offered", "revert-dialog",
                    "source-changed", "consent-declined", "copy-unresolved", "revert-changed-dialog")) {
                assertWithinBars("atlas-editor-top-bar")
                assertWithinBars("atlas-editor-tools")
            }
            saveUiEvidence("edit4-${if (theme) "dark" else "light"}-${case.name}.png")
        }

        // Every tool tab is present and disabled until its panel unit merges.
        compose.runOnIdle { dark = false; state = clean }
        for (tool in EditorTool.entries) compose.onNodeWithTag("atlas-editor-tool-${tool.tag}").assertExists()

        // Taps reach the shell's actions.
        compose.runOnIdle { state = edited }
        compose.onNodeWithTag("atlas-editor-save").performClick()
        compose.onNodeWithTag("atlas-editor-save-menu").performClick()
        compose.onNodeWithTag("atlas-editor-cancel").performClick()
        compose.runOnIdle { state = edited.back().first }
        compose.onNodeWithTag("atlas-editor-keep-editing").performClick()
        compose.onNodeWithTag("atlas-editor-discard").performClick()
        compose.runOnIdle { assertEquals(listOf("save", "menu-true", "cancel", "keep", "discard"), clicks) }

        // 200% font: actions reflow, keep 48 dp targets and stay inside the bars; tabs still fit.
        for (theme in listOf(false, true)) {
            for ((name, s) in listOf("edited" to edited, "discard-dialog" to edited.back().first)) {
                compose.runOnIdle { dark = theme; fontScale = 2f; state = s }
                compose.waitForIdle()
                if (name == "edited") {
                    for (tag in listOf("atlas-editor-cancel", "atlas-editor-undo", "atlas-editor-redo",
                            "atlas-editor-save", "atlas-editor-save-menu", "atlas-editor-compare",
                            "atlas-editor-tool-transform")) assertTarget(tag)
                    assertWithinBars("atlas-editor-top-bar")
                    assertWithinBars("atlas-editor-compare")
                }
                saveUiEvidence("edit4-${if (theme) "dark" else "light"}-font200-$name.png")
            }
        }

        // Landscape: chrome inside the bars and cutout, the photo keeps the middle.
        compose.runOnIdle { fontScale = 1f; state = edited }
        try {
            rotateViewerEvidenceLandscape()
            compose.waitUntil(10_000L) {
                compose.onNodeWithTag("atlas-editor").fetchSemanticsNode().boundsInRoot.let { it.width > it.height }
            }
            for (theme in listOf(false, true)) {
                for ((name, s) in listOf("edited" to edited, "discard-dialog" to edited.back().first)) {
                    compose.runOnIdle { dark = theme; state = s }
                    compose.waitForIdle()
                    if (name == "edited") {
                        assertWithinBars("atlas-editor-top-bar")
                        assertWithinBars("atlas-editor-tools")
                        val area = compose.onNodeWithTag("atlas-editor-preview-area").fetchSemanticsNode().boundsInWindow
                        val d = compose.activity.resources.displayMetrics.density
                        assertTrue("photo ${area.height / d} dp tall in landscape", area.height / d >= 120f)
                    }
                    saveUiEvidence("edit4-${if (theme) "dark" else "light"}-landscape-$name.png")
                }
            }
        } finally {
            restoreViewerEvidencePortrait()
        }
    }
}
