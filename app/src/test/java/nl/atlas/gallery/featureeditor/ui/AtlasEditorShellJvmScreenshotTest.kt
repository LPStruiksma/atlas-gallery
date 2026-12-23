package nl.atlas.gallery.featureeditor.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.featureeditor.engine.AdjustParam
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.jvmScreenshot
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * EDIT-4 (#634): local JVM renders of the shell states that main's EDIT-3 contract added (photo
 * changed during Save, write consent declined, copy not confirmed, Revert over an outside change),
 * next to the idle editor. Synthetic gradient photo. The emulator evidence test renders all states.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AtlasEditorShellJvmScreenshotTest {
    private val clean = EditorShellState().opened(EditHistory.start(EditRecipe(4000, 3000)), canRevertFile = false)
    private val edited = clean.edit(EditOperation.Adjust("a1", AdjustParam.EXPOSURE, 0.3))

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

    @Test fun newSaveContractStatesRender() {
        val image = photo().asImageBitmap()
        val cases = listOf(
            "edit4-jvm-edited" to edited,
            "edit4-jvm-source-changed" to edited.saveFailed(EditorSaveMode.IN_PLACE, SaveProblem.SOURCE_CHANGED),
            "edit4-jvm-consent-declined" to edited.saveFailed(EditorSaveMode.IN_PLACE, SaveProblem.CONSENT_DECLINED),
            "edit4-jvm-copy-unresolved" to edited.startSave(EditorSaveMode.COPY).copyUnresolved(),
            "edit4-jvm-revert-changed" to clean.copy(canRevertFile = true).askRevertChangedOutside(),
        )
        for ((name, state) in cases) {
            val pair = jvmScreenshot(name) { AtlasEditorScreen(state, image, object : EditorActions {}) }
            assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
        }
    }
}
