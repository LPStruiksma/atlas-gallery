package nl.atlas.gallery.featureeditor.ui.panels

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.FoldedRecipe
import nl.atlas.gallery.featureeditor.engine.Matrix3
import nl.atlas.gallery.featureeditor.engine.OverlayKind
import nl.atlas.gallery.featureeditor.engine.OverlayLayer
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import nl.atlas.gallery.featureeditor.engine.RenderStage
import nl.atlas.gallery.featureeditor.overlay.DecorationCodec
import nl.atlas.gallery.featureeditor.overlay.DecorationPlacement
import nl.atlas.gallery.featureeditor.overlay.DecorationRasterizer
import nl.atlas.gallery.featureeditor.overlay.EmojiLayer
import nl.atlas.gallery.featureeditor.overlay.StickerAssets
import nl.atlas.gallery.featureeditor.overlay.StrokeLayer
import nl.atlas.gallery.featureeditor.overlay.StrokeMode
import nl.atlas.gallery.featureeditor.overlay.TextLayer
import nl.atlas.gallery.featureeditor.ui.AtlasEditorScreen
import nl.atlas.gallery.featureeditor.ui.EditorActions
import nl.atlas.gallery.featureeditor.ui.EditorShellState
import nl.atlas.gallery.featureeditor.ui.EditorTool
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * EDIT-16 (#917): the Decorate panel on synthetic pixels. The host applies each panel batch to
 * ONE EditHistory (as the shell does) and Undo reverts one batch; the photo slot is the real
 * EDIT-9 CPU rasterizer over a generated image. Renders: scripts/ui-evidence.d/917-decorate.txt.
 */
@RunWith(AndroidJUnit4::class)
class DecoratePanelTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private val srcW = 4000
    private val srcH = 3000
    private var history by mutableStateOf(EditHistory.start(EditRecipe(srcW, srcH)))
    private val batches = ArrayList<Int>()
    private var reloads by mutableIntStateOf(0)
    private var dark by mutableStateOf(false)
    private var fontScale by mutableFloatStateOf(1f)
    private var error by mutableStateOf<String?>(null)

    private val stickerBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
        Canvas(this).drawCircle(32f, 32f, 28f, Paint().apply { color = Color.rgb(250, 160, 40) })
    }
    private val sticker = StickerAssets.fromBitmap(stickerBitmap)

    private fun edit(ops: List<EditOperation>) {
        history = ops.fold(history.cancelPending()) { h, op -> h.apply(op) }
        batches += ops.size
    }

    /** The shell's Undo applied to the last panel action. */
    private fun undo() = compose.runOnIdle {
        repeat(batches.removeAt(batches.lastIndex)) { history = history.undo() }
    }

    private fun overlays(): List<OverlayLayer> = compose.runOnIdle { FoldedRecipe.of(history.current).overlays }
    private fun decoded() = overlays().map { DecorationCodec.decode(it) }

    private fun basePhoto(): Bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this); val p = Paint()
        for (y in 0 until 600 step 20) { p.color = Color.rgb(40 + y / 5, 110 + y / 8, 170 - y / 6); c.drawRect(0f, y.toFloat(), 800f, y + 20f, p) }
        p.color = Color.rgb(240, 200, 60); c.drawCircle(600f, 140f, 60f, p)
        p.color = Color.rgb(40, 80, 50); for (k in 0 until 5) c.drawCircle(80f + k * 160f, 470f, 70f, p)
    }

    private fun render(h: EditHistory): Bitmap {
        val out = basePhoto()
        val layers = FoldedRecipe.of(h.displayed).overlays
        if (layers.isNotEmpty()) DecorationRasterizer.draw(Canvas(out),
            RenderStage.Overlays(layers, Matrix3.scale(800.0 / srcW, 600.0 / srcH)), srcW, srcH, 800, 600) {
            if (it == sticker.sha256) stickerBitmap else null
        }
        return out
    }

    private fun show() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            key(reloads) {
                                val h = history
                                DecoratePanel(
                                    history = h, onEdit = ::edit,
                                    stickers = listOf(DecorateSticker(sticker.sha256, "Sun sticker")),
                                    error = error, onRetry = { error = null }, onDismissError = { error = null },
                                    onPreview = { op -> history = if (op == null) history.cancelPending() else history.preview(op) },
                                ) {
                                    Image(render(h).asImageBitmap(), "Synthetic photo", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /**
     * Tool chips and the selected-layer actions sit in horizontally scrolling rows: on a 384 dp
     * wide S24+ the later tools (Emoji, Sticker) start off screen, so scroll them in first or the
     * click lands outside the row (the #2052 shard-1 failure: no `decorate-text-field`).
     */
    private val scrolledRows = listOf("decorate-tool-", "decorate-edit-layer", "decorate-forward", "decorate-back", "decorate-delete")

    private fun tap(tag: String) {
        if (scrolledRows.any { tag.startsWith(it) }) compose.onNodeWithTag(tag).performScrollTo()
        compose.onNodeWithTag(tag).performClick(); compose.waitForIdle()
    }

    private fun addText(text: String) {
        tap("decorate-tool-text")
        compose.onNodeWithTag("decorate-text-field").performTextInput(text)
        compose.onNodeWithTag("decorate-text-field").performImeAction()
        compose.hideKeyboard()
        compose.waitForIdle()
    }

    private fun selectRow(layerId: String) {
        if (!compose.onAllNodesExist("decorate-layers")) tap("decorate-layers-toggle")
        compose.onNodeWithTag("decorate-layers").performScrollToNode(hasTestTag("decorate-layer-row-$layerId"))
        tap("decorate-layer-row-$layerId")
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesExist(tag: String) =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun assertTarget48(tag: String) {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val density = compose.activity.resources.displayMetrics.density
        val w = node.size.width / density; val h = node.size.height / density
        assertTrue("$tag is ${w}x$h dp, needs 48", w >= 47.5f && h >= 47.5f)
    }

    /**
     * Review of #2089: with the keyboard open the whole photo stage stays inside the panel (not
     * squeezed under the status bar), is tall enough to read, and the selected layer's centre
     * handle lies inside it, above the keyboard.
     */
    private fun assertStageShowsSelection() {
        val density = compose.activity.resources.displayMetrics.density
        fun box(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            .let { androidx.compose.ui.geometry.Rect(it.positionInWindow, it.size.toSize()) }
        val panel = box("decorate-panel"); val stage = box("decorate-stage"); val handle = box("decorate-handle-move")
        assertTrue("stage $stage starts inside the panel $panel", stage.top >= panel.top - 1f)
        // A panned window keeps window-relative bounds intact, so check the screen: the stage
        // starts below the status bar.
        val stageOnScreen = compose.onNodeWithTag("decorate-stage", useUnmergedTree = true)
            .fetchSemanticsNode().positionOnScreen.y
        val statusBar = compose.runOnUiThread {
            androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top ?: 0
        }
        assertTrue("stage top $stageOnScreen px on screen is below the $statusBar px status bar (window panned?)",
            stageOnScreen >= statusBar - 1f)
        assertTrue("stage is ${stage.height / density} dp tall with the keyboard open", stage.height / density >= 120f)
        assertTrue("selected layer centre ${handle.center} inside the stage $stage", stage.contains(handle.center))
        compose.assertAboveKeyboard(hasTestTag("decorate-handle-move"))
    }

    @Test fun textImeDoneMoveReorderUndoReloadAndReEdit() {
        show()
        tap("decorate-empty-text")
        compose.onNodeWithTag("decorate-text-field").performTextInput("Memory")
        compose.onNodeWithTag("decorate-text-field").performImeAction()
        compose.hideKeyboard()
        compose.waitForIdle()
        val text = decoded().single() as TextLayer
        assertEquals("Memory", text.text)
        val textId = text.placement.layerId
        assertEquals(0.5, text.placement.centerX, 1e-9)
        compose.onNodeWithTag("decorate-selected").assertExists()
        // Text glyphs advance: "Memory" spans most of its box, not one stacked letter (tiny text
        // sizes in local units used to collapse every glyph onto the first).
        val photo = basePhoto(); val out = compose.runOnIdle { render(history) }
        val inked = (0 until 800).filter { x ->
            (250 until 350).any { y -> out.getPixel(x, y) != photo.getPixel(x, y) }
        }
        assertTrue("text ink spans ${inked.firstOrNull()}..${inked.lastOrNull()}", inked.size >= 2 && inked.last() - inked.first() >= 60)
        listOf("decorate-handle-move", "decorate-handle-rotate", "decorate-handle-resize-0", "decorate-delete").forEach(::assertTarget48)

        tap("decorate-tool-emoji")
        compose.onNodeWithTag("decorate-text-field").performTextInput("🎉")
        tap("decorate-done")
        compose.hideKeyboard()
        assertEquals(listOf(OverlayKind.TEXT, OverlayKind.EMOJI), overlays().map { it.kind })

        // Move the text layer by its handle: one history step, undone by one Undo.
        selectRow(textId)
        val before = compose.runOnIdle { history.applied.size }
        compose.onNodeWithTag("decorate-handle-move").performTouchInput { swipe(center, center + Offset(180f, 90f), 400) }
        compose.waitForIdle()
        val moved = decoded().first { it.placement.layerId == textId }
        assertTrue("moved right: ${moved.placement.centerX}", moved.placement.centerX > 0.52)
        assertEquals(before + 1, compose.runOnIdle { history.applied.size })
        assertEquals(null, compose.runOnIdle { history.pending })
        undo()
        assertEquals(0.5, decoded().first { it.placement.layerId == textId }.placement.centerX, 1e-9)
        compose.onNodeWithTag("decorate-selected").assertExists()

        // Forward moves text above the emoji; Undo restores the z-order.
        tap("decorate-forward")
        assertEquals(listOf(OverlayKind.EMOJI, OverlayKind.TEXT), overlays().map { it.kind })
        undo()
        assertEquals(listOf(OverlayKind.TEXT, OverlayKind.EMOJI), overlays().map { it.kind })

        // Delete then Undo restores layer, z-order and selection.
        selectRow(textId)
        tap("decorate-delete")
        assertEquals(listOf(OverlayKind.EMOJI), overlays().map { it.kind })
        undo()
        assertEquals(listOf(OverlayKind.TEXT, OverlayKind.EMOJI), overlays().map { it.kind })
        compose.onNodeWithTag("decorate-selected").assertExists()

        // Reload from the saved recipe JSON, then re-edit the same text layer.
        compose.runOnIdle {
            history = EditHistory.start(RecipeJson.decode(RecipeJson.encode(history.committed)))
            batches.clear(); reloads++
        }
        compose.waitForIdle()
        selectRow(textId)
        tap("decorate-edit-layer")
        compose.onNodeWithTag("decorate-text-field").performTextClearance()
        compose.onNodeWithTag("decorate-text-field").performTextInput("Memory 2026")
        compose.onNodeWithTag("decorate-text-field").performImeAction()
        compose.hideKeyboard()
        compose.waitForIdle()
        val reEdited = decoded()
        assertEquals(2, reEdited.size)
        assertEquals("Memory 2026", (reEdited.first { it.placement.layerId == textId } as TextLayer).text)
        assertTrue(compose.runOnIdle { history.applied.last() } is EditOperation.OverlayUpdate)
    }

    @Test fun strokeEraserRemovesOnlyDecorationInkNeverThePhoto() {
        show()
        tap("decorate-tool-pen")
        compose.onNodeWithTag("decorate-stage-input").performTouchInput {
            swipe(Offset(width * .15f, height * .5f), Offset(width * .85f, height * .5f), 600)
        }
        compose.waitForIdle()
        tap("decorate-tool-eraser")
        compose.onNodeWithTag("decorate-eraser-note").assertExists()
        compose.onNodeWithTag("decorate-stage-input").performTouchInput {
            swipe(Offset(width * .5f, height * .15f), Offset(width * .5f, height * .85f), 600)
        }
        compose.waitForIdle()
        val strokes = decoded().map { it as StrokeLayer }
        assertEquals(listOf(StrokeMode.PEN, StrokeMode.ERASER), strokes.map { it.mode })
        assertTrue("no raster edits", compose.runOnIdle { history.applied }.all { it is EditOperation.OverlayAdd })

        val photo = basePhoto()
        val out = compose.runOnIdle { render(history) }
        fun same(x: Int, y: Int) = listOf(16, 8, 0).all { s ->
            abs((photo.getPixel(x, y) shr s and 255) - (out.getPixel(x, y) shr s and 255)) <= 2
        }
        assertTrue("pen drawn away from the eraser", !same(200, 300))
        assertTrue("eraser cleared the pen where they cross", same(400, 300))
        assertTrue("eraser leaves the photo intact", same(400, 160) && same(400, 440))

        // Undo of the eraser brings the pen ink back at the crossing.
        undo()
        assertTrue(!listOf(16, 8, 0).all { s ->
            abs((photo.getPixel(400, 300) shr s and 255) - (compose.runOnIdle { render(history) }.getPixel(400, 300) shr s and 255)) <= 2
        })
    }

    @Test fun rendersLightDarkFont200KeyboardHandlesLongListErrorAndFocus() {
        show()
        saveUiEvidence("decorate-917-empty-light.png") { compose.waitForIdle() }

        addText("Memory")
        val textId = decoded().first().placement.layerId
        saveUiEvidence("decorate-917-handles-light.png") { compose.waitForIdle() }
        compose.runOnIdle { dark = true }
        saveUiEvidence("decorate-917-handles-dark.png") { compose.waitForIdle() }

        compose.runOnIdle { dark = false; fontScale = 2f }
        compose.waitForIdle()
        listOf("decorate-tool-pen", "decorate-layers-toggle", "decorate-delete").forEach(::assertTarget48)
        saveUiEvidence("decorate-917-font200-light.png") { compose.waitForIdle() }
        compose.runOnIdle { fontScale = 1f }

        // Keyboard open: re-edit the text; field, Done and the selected text stay above the IME.
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme }
            selectRow(textId)
            tap("decorate-edit-layer")
            compose.onNodeWithTag("decorate-text-field").performTextClearance()
            compose.typeText(hasTestTag("decorate-text-field"), "Memory day", KeyboardAfter.Shown)
            compose.assertAboveKeyboard(hasTestTag("decorate-done"))
            compose.assertAboveKeyboard(hasTestTag("decorate-text-field"))
            compose.assertAboveKeyboard(hasTestTag("decorate-stage"))
            assertStageShowsSelection()
            saveUiEvidence("decorate-917-keyboard-${if (theme) "dark" else "light"}.png") { compose.waitForIdle() }
            compose.onNodeWithTag("decorate-text-field").performImeAction()
            compose.hideKeyboard()
        }
        assertEquals("Memory day", (decoded().first() as TextLayer).text)

        // Long layer list: 12 layers, third from the top selected (focus cue + Forward/Back/Delete).
        compose.runOnIdle {
            dark = false
            val ops = (1..11).map { i ->
                EditOperation.OverlayAdd("seed-$i", DecorationCodec.encode(
                    EmojiLayer(DecorationPlacement("seed-layer-$i", 0.1 + i * 0.07, 0.3 + (i % 3) * 0.15), "⭐", 0.08)))
            }
            edit(ops)
        }
        selectRow("seed-layer-9")
        listOf("decorate-forward", "decorate-back", "decorate-delete", "decorate-layer-row-seed-layer-9").forEach(::assertTarget48)
        saveUiEvidence("decorate-917-long-list-light.png") { compose.waitForIdle() }
        compose.runOnIdle { dark = true }
        saveUiEvidence("decorate-917-focus-dark.png") { compose.waitForIdle() }

        compose.runOnIdle { dark = false; error = "Sticker could not be loaded. Your photo and layers are unchanged." }
        compose.waitForIdle()
        assertTarget48("decorate-error-retry")
        val beforeError = overlays()
        saveUiEvidence("decorate-917-error-light.png") { compose.waitForIdle() }
        tap("decorate-error-retry")
        assertEquals(beforeError, overlays())
        assertNotEquals(true, compose.onAllNodesExist("decorate-error"))
    }

    /**
     * #2089 review, finding 4: text is measured in the typeface it is drawn with. Wide glyphs and
     * a long caption keep every character: the ink stays inside the box's inner margin instead of
     * running into the clip, and a too-narrow box from an older recipe is narrowed to fit.
     */
    @Test fun wideGlyphsAndLongCaptionsKeepEveryCharacter() {
        val w = 1200; val h = 900
        fun inkColumns(layer: TextLayer): Pair<Int, Int> {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            DecorationRasterizer.draw(Canvas(out), RenderStage.Overlays(listOf(DecorationCodec.encode(layer)), Matrix3.IDENTITY),
                w, h, w, h) { null }
            var left = w; var right = -1
            for (x in 0 until w) for (y in 0 until h) if (android.graphics.Color.alpha(out.getPixel(x, y)) > 40) {
                left = minOf(left, x); right = maxOf(right, x); break
            }
            out.recycle()
            return left to right
        }
        val short = minOf(w, h).toDouble()
        val style = TextStyleChoice(colour = android.graphics.Color.WHITE)
        for (caption in listOf("WWWWWWWW", "MMMMWWWW@@", "A long caption for a day at the beach with everyone together")) {
            val layer = DecorateEdits.text("t", caption, style, centre = nl.atlas.gallery.featureeditor.engine.Point2(0.5, 0.5))
            val (left, right) = inkColumns(layer)
            val boxLeft = w / 2.0 - layer.boxWidth * short / 2; val boxRight = w / 2.0 + layer.boxWidth * short / 2
            val pad = layer.size * DecorationRasterizer.TEXT_PAD * short
            android.util.Log.i("ATLAS_EDIT16_TEXT", "caption=\"$caption\" size=${layer.size} box=${layer.boxWidth} ink=$left..$right box=${boxLeft.toInt()}..${boxRight.toInt()}")
            assertTrue("\"$caption\" has ink", right > left)
            assertTrue("\"$caption\" ink $left..$right clipped at box ${boxLeft.toInt()}..${boxRight.toInt()}",
                left > boxLeft + pad * 0.4 && right < boxRight - pad * 0.4)
            assertTrue("\"$caption\" box ${layer.boxWidth} stays on the photo", layer.boxWidth <= 0.9 + 1e-9)
        }
        // An older recipe's box (0.62 per character) too narrow for wide glyphs: narrowed, not cut.
        val old = DecorateEdits.text("o", "WWWWWWWW", style, centre = nl.atlas.gallery.featureeditor.engine.Point2(0.5, 0.5)).let { it.copy(boxWidth = it.size * 0.62 * 8) }
        val (left, right) = inkColumns(old)
        val boxLeft = w / 2.0 - old.boxWidth * short / 2; val boxRight = w / 2.0 + old.boxWidth * short / 2
        assertTrue("narrow box ink $left..$right inside ${boxLeft.toInt()}..${boxRight.toInt()}", left > boxLeft && right < boxRight)
        assertTrue("narrow box keeps most of its width inked", (right - left) > (boxRight - boxLeft) * 0.6)
    }

    /** The real shell: the Decorate tab opens this panel in the photo's place; one Undo reverts a Forward. */
    @Test fun editorDecorateTabOpensPanelAndOneUndoRevertsAReorder() {
        var shell by mutableStateOf(EditorShellState().opened(EditHistory.start(EditRecipe(srcW, srcH)), canRevertFile = false))
        val actions = object : EditorActions {
            override fun undo() { shell = shell.undo() }
            override fun redo() { shell = shell.redo() }
            override fun selectTool(tool: EditorTool) { shell = shell.selectTool(tool) }
            override fun compare(on: Boolean) { shell = shell.compare(on) }
        }
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                val h = shell.history
                AtlasEditorScreen(shell, render(h!!).asImageBitmap(), actions, toolPanel = { tool ->
                    if (tool == EditorTool.DECORATE) DecoratePanel(
                        history = h, onEdit = { ops -> shell = shell.editAll(ops) },
                        onPreview = { op -> shell = if (op == null) shell.cancelEdit() else shell.previewEdit(op) },
                    ) { Image(render(h).asImageBitmap(), "Synthetic photo", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                })
            }
        }
        compose.waitForIdle()
        tap("atlas-editor-tool-decorate")
        compose.onNodeWithTag("decorate-panel").assertExists()
        compose.onNodeWithTag("atlas-editor-panel-decorate").assertExists()
        assertTrue("one photo on screen", !compose.onAllNodesExist("atlas-editor-preview-area"))
        compose.runOnIdle {
            listOf("a" to 0.3, "b" to 0.7).forEach { (n, x) ->
                shell = shell.edit(EditOperation.OverlayAdd("seed-$n", DecorationCodec.encode(
                    EmojiLayer(DecorationPlacement("seed-layer-$n", x, 0.5), "⭐", 0.12))))
            }
        }
        selectRow("seed-layer-a")
        saveUiEvidence("decorate-917-in-editor-light.png") { compose.waitForIdle() }
        fun order() = compose.runOnIdle { FoldedRecipe.of(shell.history!!.current).overlays.map { it.layerId } }
        tap("decorate-forward")
        assertEquals(listOf("seed-layer-b", "seed-layer-a"), order())
        tap("atlas-editor-undo")
        assertEquals(listOf("seed-layer-a", "seed-layer-b"), order())
        tap("atlas-editor-redo")
        assertEquals(listOf("seed-layer-b", "seed-layer-a"), order())
        // #2089 review: the shared press-and-hold Compare works on the Decorate stage; the
        // handles step aside while held and the selection comes back on release.
        selectRow("seed-layer-a")
        compose.onNodeWithTag("decorate-handle-move", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("atlas-editor-compare").performTouchInput { down(center) }
        compose.waitForIdle()
        assertTrue("comparing while held", compose.runOnIdle { shell.history!!.comparing })
        assertTrue("handles hidden while comparing", !compose.onAllNodesExist("decorate-handle-move"))
        saveUiEvidence("decorate-917-compare-held-light.png") { compose.waitForIdle() }
        compose.onNodeWithTag("atlas-editor-compare").performTouchInput { up() }
        compose.waitForIdle()
        assertTrue("released", compose.runOnIdle { !shell.history!!.comparing })
        compose.onNodeWithTag("decorate-handle-move", useUnmergedTree = true).assertExists()
        saveUiEvidence("decorate-917-compare-released-light.png") { compose.waitForIdle() }
        // Closing the tab brings the shell's own preview back.
        tap("atlas-editor-tool-decorate")
        compose.onNodeWithTag("atlas-editor-preview-area").assertExists()
    }
}
