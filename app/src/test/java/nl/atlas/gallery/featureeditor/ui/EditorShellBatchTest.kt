package nl.atlas.gallery.featureeditor.ui

import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.FoldedRecipe
import nl.atlas.gallery.featureeditor.overlay.DecorationCodec
import nl.atlas.gallery.featureeditor.overlay.DecorationPlacement
import nl.atlas.gallery.featureeditor.overlay.EmojiLayer
import nl.atlas.gallery.featureeditor.ui.panels.DecorateEdits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** EDIT-16 (#917): a multi-operation panel action is one Undo and one Redo step in the shell. */
class EditorShellBatchTest {
    private fun add(name: String) = EditOperation.OverlayAdd("add-$name",
        DecorationCodec.encode(EmojiLayer(DecorationPlacement("layer-$name", 0.5, 0.5), "x", 0.1)))

    private fun opened(): EditorShellState =
        EditorShellState().opened(EditHistory.start(EditRecipe(4000, 3000)), canRevertFile = false)

    private fun order(s: EditorShellState) = FoldedRecipe.of(s.history!!.current).overlays.map { it.layerId }

    @Test fun reorderBatchUndoesAndRedoesAsOneStep() {
        var s = opened().edit(add("a")).edit(add("b")).edit(add("c"))
        val ops = DecorateEdits.reorder(s.history!!, "layer-a", forward = true)
        assertTrue("reorder is a batch: ${ops.size}", ops.size > 1)
        s = s.editAll(ops)
        assertEquals(listOf("layer-b", "layer-a", "layer-c"), order(s))
        s = s.undo()
        assertEquals(listOf("layer-a", "layer-b", "layer-c"), order(s))
        s = s.redo()
        assertEquals(listOf("layer-b", "layer-a", "layer-c"), order(s))
        // Plain edits keep one-step undo before and after a batch.
        s = s.undo().undo()
        assertEquals(listOf("layer-a", "layer-b"), order(s))
    }

    @Test fun singleOperationBatchIsAPlainEditAndCancelDropsALiveChange() {
        var s = opened().editAll(listOf(add("a")))
        assertTrue(s.batches.isEmpty())
        assertEquals(listOf("layer-a"), order(s))
        s = s.previewEdit(add("b"))
        assertEquals(listOf("layer-a", "layer-b"), order(s))
        s = s.cancelEdit()
        assertNull(s.history!!.pending)
        assertEquals(listOf("layer-a"), order(s))
        assertEquals(s, s.editAll(emptyList()))
    }

    @Test fun decorateIsAnAvailableStageTool() {
        val s = opened().selectTool(EditorTool.DECORATE)
        assertEquals(EditorTool.DECORATE, s.tool)
        assertTrue(EditorTool.DECORATE.ownsStage)
    }
}
