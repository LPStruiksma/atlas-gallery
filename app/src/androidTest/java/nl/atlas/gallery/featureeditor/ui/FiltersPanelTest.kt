package nl.atlas.gallery.featureeditor.ui

import android.graphics.Bitmap
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RenderPlan
import nl.atlas.gallery.featureeditor.filter.CustomFilterStore
import nl.atlas.gallery.featureeditor.render.BitmapSource
import nl.atlas.gallery.featureeditor.render.FilterEditorAssets
import nl.atlas.gallery.featureeditor.render.IntRect
import nl.atlas.gallery.featureeditor.render.PlanRenderer
import nl.atlas.gallery.featureeditor.render.RenderBitmaps
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.abs

/**
 * EDIT-15 (#916): the Filters panel in the Atlas Editor shell on the emulator. Synthetic gradient
 * photo and a synthetic reference only. The reference picker and clipboard are fakes so cancel,
 * a corrupt reference and an invalid paste are deterministic; the shipped LUTs and the user-look
 * store are the real ones.
 */
@RunWith(AndroidJUnit4::class)
class FiltersPanelTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val storeDir = File(context.cacheDir, "edit15-filters-" + UUID.randomUUID())
    private val recipe = EditRecipe(1200, 900)

    @After fun cleanup() { storeDir.deleteRecursively() }

    private fun photo(w: Int = 1200, h: Int = 900): Bitmap {
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val sky = y < h * 0.55
            val r = if (sky) 70 + x * 60 / w else 40 + y * 80 / h
            val g = if (sky) 120 + y * 80 / h else 90 + x * 50 / w
            val b = if (sky) 200 - y * 40 / h else 50
            0xff000000.toInt() or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** A warm synthetic "sunset" reference: orange top to deep red bottom. */
    private fun reference(): Bitmap {
        val w = 300; val h = 200
        val px = IntArray(w * h) { i ->
            val y = i / w
            0xff000000.toInt() or ((240 - y / 4) shl 16) or ((150 - y / 2) shl 8) or (60 + y / 8)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private val corruptUri = Uri.parse("content://edit15.synthetic/corrupt")
    private val goodUri = Uri.parse("content://edit15.synthetic/sunset")

    private fun environment() = FiltersEnvironment({ context.assets.open(it) }, storeDir) { uri ->
        if (uri == corruptUri) throw IOException("synthetic corrupt reference: not a decodable image ($uri)")
        reference()
    }

    private class FakeClipboard(var text: String? = null) : RecipeClipboard {
        override fun hasText() = text != null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private val renderAssets by lazy { FilterEditorAssets({ context.assets.open(it) }, CustomFilterStore(storeDir)) }

    /** The editor's own proxy render of [r] (EditorPhotoLoader.renderPreview's call). */
    private fun render(source: Bitmap, r: EditRecipe): Bitmap {
        val plan = RenderPlan.build(r, maxOf(source.width, source.height))
        return PlanRenderer(renderAssets).use {
            it.renderTile(plan, BitmapSource(source, source.width, source.height), IntRect.size(plan.outputWidth, plan.outputHeight),
                RenderBitmaps.spaceOf(RenderBitmaps.normalized(source)), strict = true)
        }
    }

    private fun maxChannelDifference(a: Bitmap, b: Bitmap): Int {
        assertEquals(a.width, b.width); assertEquals(a.height, b.height)
        var worst = 0
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        for (i in pa.indices) for (shift in intArrayOf(0, 8, 16)) {
            worst = maxOf(worst, abs(((pa[i] shr shift) and 0xff) - ((pb[i] shr shift) and 0xff)))
        }
        return worst
    }

    private var state by mutableStateOf(EditorShellState())
    private var pickerResults = ArrayDeque<Uri?>()
    private var picks = 0
    private val clipboard = FakeClipboard()

    // One setContent per test (the rule refuses a second); a new [session] starts a fresh panel.
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var session by mutableIntStateOf(0)
    private var loadingOnly by mutableStateOf(false)
    private var contentSet = false

    private fun open(dark: Boolean = false, fontScale: Float = 1f, loading: Boolean = false) {
        val reset = {
            this.dark = dark
            this.fontScale = fontScale
            loadingOnly = loading
            state = EditorShellState().opened(EditHistory.start(recipe), canRevertFile = false)
            session++
        }
        if (contentSet) compose.runOnIdle { reset() } else reset()
        if (!contentSet) {
            contentSet = true
            val source = photo()
            val image = source.asImageBitmap()
            val env = environment()
            val picker = ReferencePicker { onResult -> picks++; onResult(pickerResults.removeFirstOrNull()) }
            val actions = object : EditorActions {
                override fun undo() { state = state.undo() }
                override fun redo() { state = state.redo() }
                override fun selectTool(tool: EditorTool) { state = state.selectTool(tool) }
            }
            compose.setContent {
                AtlasGalleryTheme(dark = this.dark) {
                    val d = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(d.density, this.fontScale)) {
                        key(session) {
                            AtlasEditorScreen(state, image, actions, toolPanel = { tool ->
                                val h = state.history
                                when {
                                    // Thumbnails loading: the stateless panel before any preview is ready.
                                    loadingOnly -> FiltersPanel(FiltersPanelUi(looks = FilterLooks.catalogue), object : FiltersPanelActions {})
                                    tool == EditorTool.FILTERS && h != null -> FiltersPanelHost(
                                        history = h, photo = source, enabled = !state.isBusy,
                                        commit = { op -> state = state.edit(op) },
                                        preview = { op -> state = state.previewEdit(op) },
                                        commitPending = { state = state.commitEdit() },
                                        environment = env, picker = picker, clipboard = clipboard,
                                    )
                                }
                            })
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("atlas-editor-tool-filters").performClick()
        compose.onNodeWithTag("atlas-filters-panel").assertExists()
        if (loading) return
        // Every shipped look's thumbnail is ready (a real render, not a placeholder).
        // They are made one after another, so each gets its own time: a slow machine took 1.6 s for
        // each and passed 20 s for all of them while it was still going on steadily.
        for (look in FilterLooks.catalogue) compose.waitUntil("the thumbnail of ${look.id}", 20_000L) {
            compose.onNodeWithTag("atlas-filters-tile-${look.id}").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.StateDescription)?.contains("loading") == false
        }
    }

    /** Back closes the overflow popup (a tap on its anchor would land on the popup's outside-touch). */
    private fun closeMenu() {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000L) { compose.onAllNodes(hasTestTag("atlas-filters-copy")).fetchSemanticsNodes().isEmpty() }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    private fun stateOf(tag: String) =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun filter() = activeFilter(state.history!!.current)

    @Test fun lutPickChangesTheStageStrengthZeroEqualsOriginalAndUndoRestores() {
        open()
        val source = photo()
        // Tools without a merged panel stay disabled exactly as before (EDIT-16 made Decorate available).
        for (t in EditorTool.entries.filter { !it.available }) compose.onNodeWithTag("atlas-editor-tool-${t.tag}").assertIsNotEnabled()
        compose.onNodeWithTag("atlas-filters-hint").assertExists()

        tap("atlas-filters-tile-atlas-coast")
        compose.runOnIdle {
            assertEquals("atlas-coast", filter()!!.lutId)
            assertEquals(0.64, filter()!!.strength, 0.0)
            assertEquals(1, state.history!!.applied.size)
            assertTrue(state.canUndo && state.canSave)
        }
        assertEquals("selected, strength 64 percent", stateOf("atlas-filters-tile-atlas-coast"))
        val coast = render(source, state.history!!.current)
        assertTrue("Quiet Coast at 64 changes the photo", maxChannelDifference(coast, render(source, recipe)) > 3)

        // Strength to 0 through the slider: one history entry, renders identical to Original.
        compose.onNodeWithTag("atlas-filters-strength").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.runOnIdle { state = state.commitEdit() }
        compose.runOnIdle {
            assertEquals(0.0, activeFilter(state.history!!.committed)!!.strength, 0.0)
            assertEquals(2, state.history!!.applied.size)
        }
        val zero = render(source, state.history!!.current)
        val original = render(source, recipe)
        assertEquals("strength 0 renders identical to Original", 0, maxChannelDifference(zero, original))
        compose.onNodeWithTag("atlas-filters-reset").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(0.64, filter()!!.strength, 0.0) }

        // Undo walks back one entry at a time: Reset, then the strength step, then the pick.
        compose.onNodeWithTag("atlas-editor-undo").performClick()
        compose.runOnIdle { assertEquals(0.0, filter()!!.strength, 0.0) }
        compose.onNodeWithTag("atlas-editor-undo").performClick()
        compose.onNodeWithTag("atlas-editor-undo").performClick()
        compose.runOnIdle { assertNull(filter()); assertTrue(!state.isDirty) }
        compose.onNodeWithTag("atlas-editor-redo").performClick()
        compose.runOnIdle { assertEquals("atlas-coast", filter()!!.lutId) }
        tap("atlas-filters-tile-original")
        compose.runOnIdle { assertNull(filter()!!.lutId) }
    }

    @Test fun cancelledPickerChangesNothingAndCorruptReferenceOffersAnotherPhoto() {
        open()
        tap("atlas-filters-tile-atlas-linen")
        val before = compose.runOnIdle { state.history }

        // Cancelled system picker: no message, no history entry.
        pickerResults.addLast(null)
        tap("atlas-filters-from-photo")
        compose.runOnIdle { assertEquals(1, picks); assertEquals(before, state.history) }
        compose.onNodeWithTag("atlas-filters-message").assertDoesNotExist()

        // Corrupt reference: inline error with Choose another photo; the working edit is untouched.
        pickerResults.addLast(corruptUri)
        tap("atlas-filters-from-photo")
        compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-filters-choose-another")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(before, state.history) }

        // Retry with a readable reference: name it, keep it, it is applied as one step and stays in the film.
        pickerResults.addLast(goodUri)
        compose.onNodeWithTag("atlas-filters-choose-another").performClick()
        compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-filters-name-dialog")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("atlas-filters-name-save").performClick()
        compose.waitUntil(10_000L) { filter()?.lutId?.startsWith("custom-") == true }
        val custom = filter()!!
        compose.runOnIdle {
            assertEquals(before!!.applied.size + 1, state.history!!.applied.size)
            assertEquals(1.0, custom.strength, 0.0)
            assertNotNull(CustomFilterStore(storeDir).read(custom.lutHash!!))
            assertEquals("My filter 1", CustomFilterStore(storeDir).readName(custom.lutHash!!))
        }
        compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-filters-tile-${custom.lutId}")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("atlas-filters-message").assertDoesNotExist()
        val source = photo()
        assertTrue("the user look changes the photo",
            maxChannelDifference(render(source, state.history!!.current), render(source, recipe)) > 3)
    }

    @Test fun invalidPasteIsRefusedAndCopyThenPasteReappliesTheRecipe() {
        open()
        // Nothing copied: Paste is disabled and says why.
        compose.onNodeWithTag("atlas-filters-more").performClick()
        compose.onNodeWithTag("atlas-filters-paste").assertIsNotEnabled()
        compose.onNodeWithTag("atlas-filters-copy").assertIsNotEnabled()
        closeMenu()

        clipboard.text = "{\"not\": \"an atlas recipe\"}"
        compose.onNodeWithTag("atlas-filters-more").performClick()
        compose.onNodeWithTag("atlas-filters-paste").assertIsEnabled().performClick()
        compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-filters-message")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertTrue("history unchanged", state.history!!.applied.isEmpty()) }
        compose.onNodeWithTag("atlas-filters-dismiss").performClick()

        tap("atlas-filters-tile-atlas-amber")
        compose.onNodeWithTag("atlas-filters-more").performClick()
        compose.onNodeWithTag("atlas-filters-copy").assertIsEnabled().performClick()
        assertTrue(clipboard.text!!.contains("atlas-amber"))
        tap("atlas-filters-tile-original")
        compose.onNodeWithTag("atlas-filters-more").performClick()
        compose.onNodeWithTag("atlas-filters-paste").performClick()
        compose.waitUntil(10_000L) { filter()?.lutId == "atlas-amber" }
        compose.runOnIdle {
            assertEquals(0.48, filter()!!.strength, 0.0)
            assertEquals(3, state.history!!.applied.size)
        }
    }

    private fun assertWithinBars(tag: String) {
        val decor = compose.activity.window.decorView
        val bars = ViewCompat.getRootWindowInsets(decor)?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        assertTrue("$tag top ${b.top} under status bar", b.top >= (bars?.top ?: 0) - 2f)
        assertTrue("$tag bottom ${b.bottom} under nav bar", b.bottom <= decor.height - (bars?.bottom ?: 0) + 2f)
    }

    private fun assertTarget(tag: String) {
        val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        val d = compose.activity.resources.displayMetrics.density
        assertTrue("$tag ${b.width / d}x${b.height / d} dp is below 48 dp", b.width / d >= 47.5f && b.height / d >= 47.5f)
    }

    /**
     * Rendered evidence on the S24+ 1080 x 2340 display: default, look selected, a saved user look,
     * reference error, invalid paste, overflow with Paste unavailable, the name dialog, and 200 %
     * font, in light and dark; thumbnails loading on a fresh panel.
     */
    @Test fun filtersPanelEvidenceInBothThemesAndLargeFont() {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            storeDir.deleteRecursively()
            clipboard.text = null
            open(dark = dark)
            assertWithinBars("atlas-filters-panel")
            assertWithinBars("atlas-editor-tools")
            for (tag in listOf("atlas-filters-from-photo", "atlas-filters-tile-original", "atlas-filters-more",
                    "atlas-editor-tool-filters")) assertTarget(tag)
            saveUiEvidence("edit15-$theme-default.png")

            tap("atlas-filters-tile-atlas-coast")
            assertTarget("atlas-filters-reset")
            saveUiEvidence("edit15-$theme-selected.png")

            compose.onNodeWithTag("atlas-filters-more").performClick()
            compose.onNodeWithTag("atlas-filters-paste").assertIsNotEnabled()
            saveUiEvidence("edit15-$theme-menu-paste-unavailable.png")
            closeMenu()

            pickerResults.addLast(corruptUri)
            tap("atlas-filters-from-photo")
            compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-filters-choose-another")).fetchSemanticsNodes().isNotEmpty() }
            assertTarget("atlas-filters-choose-another")
            saveUiEvidence("edit15-$theme-reference-error.png")

            pickerResults.addLast(goodUri)
            compose.onNodeWithTag("atlas-filters-choose-another").performClick()
            compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-filters-name-dialog")).fetchSemanticsNodes().isNotEmpty() }
            saveUiEvidence("edit15-$theme-name-dialog.png")
            compose.onNodeWithTag("atlas-filters-name-save").performClick()
            compose.waitUntil(10_000L) { filter()?.lutId?.startsWith("custom-") == true }
            // The edit names the new look before the panel has drawn its tile (#2214).
            val savedTile = "atlas-filters-tile-${filter()!!.lutId}"
            compose.awaitThat("the saved look's tile with its preview") {
                compose.exists(hasTestTag(savedTile)) && stateOf(savedTile)?.contains("loading") == false
            }
            saveUiEvidence("edit15-$theme-saved-look.png")

            clipboard.text = "synthetic text that is not a recipe"
            compose.onNodeWithTag("atlas-filters-more").performClick()
            compose.onNodeWithTag("atlas-filters-paste").performClick()
            compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-filters-message")).fetchSemanticsNodes().isNotEmpty() }
            saveUiEvidence("edit15-$theme-paste-error.png")

            storeDir.deleteRecursively()
            open(dark = dark, fontScale = 2f)
            assertWithinBars("atlas-filters-panel")
            assertTarget("atlas-filters-from-photo")
            saveUiEvidence("edit15-$theme-font200-original.png")
            tap("atlas-filters-tile-atlas-coast")
            assertWithinBars("atlas-filters-panel")
            assertTarget("atlas-filters-reset")
            saveUiEvidence("edit15-$theme-font200-selected.png")
        }

        // Thumbnails loading: the stateless panel before any preview is ready.
        for (dark in listOf(false, true)) {
            open(dark = dark, loading = true)
            assertEquals("not selected, preview loading", stateOf("atlas-filters-tile-atlas-coast"))
            saveUiEvidence("edit15-${if (dark) "dark" else "light"}-loading.png")
        }
    }
}

