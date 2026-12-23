package nl.atlas.gallery.featureeditor.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.filter.CustomFilterStore
import nl.atlas.gallery.featureeditor.render.FilterEditorAssets
import nl.atlas.gallery.jvmScreenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

/**
 * EDIT-15 (#916): local JVM renders of the Filters panel inside the editor shell, every state of
 * the bound brief, light and dark. Thumbnails are the shipped LUTs on a synthetic gradient photo,
 * computed by the same [applyLut] the app uses. The emulator evidence test renders them on CI.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class FiltersPanelJvmScreenshotTest {
    private val recipe = EditRecipe(4000, 3000)

    private fun photo(): Bitmap {
        val w = 600; val h = 450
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

    @Test fun everyFiltersStateRenders() {
        val dir = Files.createTempDirectory("atlas-filters-jvm").toFile()
        try {
            val assets = FilterEditorAssets({ File("src/main/assets/$it").inputStream() }, CustomFilterStore(dir))
            val source = photo()
            val base = squareThumb(source, 192)
            val thumbs = FilterLooks.catalogue.associate { look ->
                val lut = requireNotNull(assets.lut(look.id, look.hash)) { look.id }
                look.id to (FilterThumb.Ready(applyLut(base, lut, look.defaultStrength.toFloat()).asImageBitmap()) as FilterThumb)
            }
            // The thumbnails really differ from Original (not placeholders).
            val coast = (thumbs.getValue("atlas-coast") as FilterThumb.Ready).image
            assertNotEquals(base.getPixel(96, 96), coast.asAndroidBitmap().getPixel(96, 96))
            assertEquals(0, applyLut(base, assets.lut("atlas-coast", null)!!, 0f).let { z ->
                (0 until 192).count { z.getPixel(it, it) != base.getPixel(it, it) } })

            val saved = FilterLook("custom-" + "c".repeat(64), "c".repeat(64), "Evening walk", 1.0, custom = true)
            val all = FiltersPanelUi(looks = FilterLooks.catalogue, original = base.asImageBitmap(), thumbs = thumbs)
            val selected = all.copy(selectedId = "atlas-coast", strength = 0.64, canCopy = true)
            val history = EditHistory.start(recipe).apply(EditOperation.Filter("filter-1", "atlas-coast", null, 0.64))
            val open = EditorShellState().opened(EditHistory.start(recipe), false).selectTool(EditorTool.FILTERS)
            val edited = open.copy(history = history)
            val image = source.asImageBitmap()
            // The stage as the editor shows it with Quiet Coast at 64 (same LUT maths as the film).
            val filtered = applyLut(source, assets.lut("atlas-coast", null)!!, 0.64f).asImageBitmap()

            data class Case(val name: String, val shell: EditorShellState, val ui: FiltersPanelUi, val font: Float = 1f)
            val cases = listOf(
                Case("edit15-jvm-default", open, all),
                Case("edit15-jvm-selected", edited, selected),
                Case("edit15-jvm-saved-looks", edited, selected.copy(
                    looks = FilterLooks.catalogue + saved,
                    thumbs = thumbs + (saved.id to FilterThumb.Unavailable("synthetic")))),
                Case("edit15-jvm-loading", open, all.copy(thumbs = emptyMap())),
                Case("edit15-jvm-reference-error", edited, selected.copy(
                    reference = ReferenceStep.Failed("Couldn't read that photo.", "synthetic decode failure"))),
                Case("edit15-jvm-paste-error", edited, selected.copy(pasteProblem = "That isn't an Atlas filter recipe.")),
                Case("edit15-jvm-name-dialog", edited, selected.copy(reference = ReferenceStep.Naming(ByteArray(1), "My filter 1"))),
                Case("edit15-jvm-font200", edited, selected, font = 2f),
                Case("edit15-jvm-font200-original", open, all, font = 2f),
            )
            for (case in cases) {
                val pair = jvmScreenshot(case.name) {
                    val d = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(d.density, case.font)) {
                        AtlasEditorScreen(case.shell, if (case.ui.selectedId != null) filtered else image, object : EditorActions {},
                            toolPanel = { FiltersPanel(case.ui, object : FiltersPanelActions {}) })
                    }
                }
                assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
