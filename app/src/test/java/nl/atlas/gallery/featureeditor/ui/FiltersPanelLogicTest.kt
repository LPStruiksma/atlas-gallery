package nl.atlas.gallery.featureeditor.ui

import nl.atlas.gallery.featureeditor.engine.AdjustParam
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import nl.atlas.gallery.featureeditor.filter.AtlasFilterCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** EDIT-15 (#916): Filters panel edits and the shell's panel slot, without Android. */
class FiltersPanelLogicTest {
    private val ready = EditorShellState().opened(EditHistory.start(EditRecipe(4000, 3000)), canRevertFile = false)
    private val coast = FilterLooks.catalogue.first { it.id == "atlas-coast" }
    private val linen = FilterLooks.catalogue.first { it.id == "atlas-linen" }
    private val known: (String, String?) -> Boolean = { id, hash ->
        AtlasFilterCatalogue.find(id)?.let { hash == null || hash == it.sha256 } == true
    }

    private fun EditorShellState.apply(op: EditOperation?) = edit(requireNotNull(op))

    @Test fun catalogueIsEveryShippedLookInOrderPinnedToItsHash() {
        assertEquals(AtlasFilterCatalogue.looks.map { it.id }, FilterLooks.catalogue.map { it.id })
        assertEquals(AtlasFilterCatalogue.looks.map { it.sha256 }, FilterLooks.catalogue.map { it.hash })
        assertEquals(0.64, coast.defaultStrength, 0.0)
    }

    @Test fun availableTabsOpenAndTappingFiltersAgainCloses() {
        // EDIT-16 (#917) made Decorate available as well.
        assertEquals(listOf(EditorTool.FILTERS, EditorTool.DECORATE), EditorTool.entries.filter { it.available })
        val open = ready.selectTool(EditorTool.FILTERS)
        assertEquals(EditorTool.FILTERS, open.tool)
        assertNull(open.selectTool(EditorTool.FILTERS).tool)
        for (t in EditorTool.entries.filter { !it.available }) assertSame(ready, ready.selectTool(t))
        assertNull("no panel before the photo is open", EditorShellState().selectTool(EditorTool.FILTERS).tool)
    }

    @Test fun pickingALookIsOneHistoryEntryAtTheCatalogueStrength() {
        val s = ready.apply(FilterEdits.pick(ready.history!!, coast))
        val op = activeFilter(s.history!!.committed)!!
        assertEquals("atlas-coast", op.lutId)
        assertEquals(coast.hash, op.lutHash)
        assertEquals(0.64, op.strength, 0.0)
        assertEquals(1, s.history!!.applied.size)
        assertTrue(s.canUndo && s.canSave)
        assertNull("tapping the selected look again adds nothing", FilterEdits.pick(s.history!!, coast))
        assertNull("Original on an unfiltered photo adds nothing", FilterEdits.pick(ready.history!!, null))
        val back = s.apply(FilterEdits.pick(s.history!!, null))
        assertNull(activeFilter(back.history!!.current)!!.lutId)
        assertEquals(2, back.history!!.applied.size)
    }

    @Test fun aStrengthDragIsOneUndoStepAndUndoRestoresThePreviousLook() {
        var s = ready.apply(FilterEdits.pick(ready.history!!, coast))
        for (p in listOf(60, 40, 20, 0)) s = s.previewEdit(requireNotNull(FilterEdits.strength(s.history!!, p)))
        assertEquals(0.0, activeFilter(s.history!!.current)!!.strength, 0.0)
        assertEquals("live drag is not a history entry yet", 1, s.history!!.applied.size)
        s = s.commitEdit()
        assertEquals(2, s.history!!.applied.size)
        assertEquals(0.0, activeFilter(s.history!!.committed)!!.strength, 0.0)
        s = s.undo()
        assertEquals(0.64, activeFilter(s.history!!.current)!!.strength, 0.0)
        s = s.redo()
        assertEquals(0.0, activeFilter(s.history!!.current)!!.strength, 0.0)
        assertNull("no slider on Original", FilterEdits.strength(ready.history!!, 50))
    }

    @Test fun resetReturnsToTheCatalogueDefaultAndIsANoOpThere() {
        var s = ready.apply(FilterEdits.pick(ready.history!!, linen))
        assertNull(FilterEdits.reset(s.history!!, linen))
        s = s.previewEdit(FilterEdits.strength(s.history!!, 20)!!).commitEdit()
        s = s.apply(FilterEdits.reset(s.history!!, linen))
        assertEquals(0.66, activeFilter(s.history!!.current)!!.strength, 0.0)
        assertEquals(3, s.history!!.applied.size)
    }

    @Test fun saveCommitsALiveDragFirst() {
        var s = ready.apply(FilterEdits.pick(ready.history!!, coast))
        s = s.previewEdit(FilterEdits.strength(s.history!!, 30)!!)
        val saving = s.startSave(EditorSaveMode.IN_PLACE)
        assertEquals(0.3, activeFilter(saving.history!!.committed)!!.strength, 0.0)
    }

    @Test fun copyThenPasteReappliesTheRecipeAsOneStep() {
        val s = ready.apply(FilterEdits.pick(ready.history!!, coast))
        assertNull("nothing to copy on Original", FilterEdits.copy(ready.history!!))
        val text = requireNotNull(FilterEdits.copy(s.history!!))
        val other = EditorShellState().opened(EditHistory.start(EditRecipe(1200, 900)), false)
            .edit(EditOperation.Adjust("a1", AdjustParam.EXPOSURE, 0.2))
        val outcome = FilterEdits.paste(other.history!!, text, known)
        assertTrue(outcome is PasteOutcome.Apply)
        val pasted = other.edit((outcome as PasteOutcome.Apply).op)
        val op = activeFilter(pasted.history!!.committed)!!
        assertEquals("atlas-coast", op.lutId); assertEquals(0.64, op.strength, 0.0)
        assertEquals(2, pasted.history!!.applied.size)
        assertTrue("same look again is refused", FilterEdits.paste(pasted.history!!, text, known) is PasteOutcome.Refused)
    }

    @Test fun invalidPastesAreRefusedWithTheirReasonAndChangeNothing() {
        val h = ready.history!!
        val cases = listOf(
            null to "clipboard empty",
            "hello" to "Exception",
            RecipeJson.encode(EditRecipe(10, 10, listOf(EditOperation.Adjust("a", AdjustParam.EXPOSURE, 0.1)))) to "no Filter",
            RecipeJson.encode(EditRecipe(10, 10, listOf(EditOperation.Filter("f", "custom-" + "a".repeat(64), "a".repeat(64))))) to "unknown look",
            RecipeJson.encode(EditRecipe(10, 10, listOf(EditOperation.Filter("f", "atlas-coast", "b".repeat(64))))) to "unknown look",
        )
        for ((text, reason) in cases) {
            val outcome = FilterEdits.paste(h, text, known)
            assertTrue("$text should be refused", outcome is PasteOutcome.Refused)
            outcome as PasteOutcome.Refused
            assertTrue("raw reason kept: ${outcome.detail}", outcome.detail.contains(reason))
            assertFalse(outcome.message.isBlank())
            if (text == "hello") assertNotNull("decode exception kept with its trace", outcome.cause)
        }
    }

    @Test fun aPasteCheckedAgainstAnOlderHistoryStillCommitsWithAFreshId() {
        val copied = requireNotNull(FilterEdits.copy(ready.apply(FilterEdits.pick(ready.history!!, coast)).history!!))
        val outcome = FilterEdits.paste(ready.history!!, copied, known) as PasteOutcome.Apply
        // Meanwhile the user picked Linen, which took the same next id.
        val moved = ready.apply(FilterEdits.pick(ready.history!!, linen))
        assertEquals(outcome.op.id, moved.history!!.applied.last().id)
        val pasted = moved.edit(outcome.op.copy(id = moved.history!!.nextId("filter")))
        assertEquals("atlas-coast", activeFilter(pasted.history!!.committed)!!.lutId)
        assertEquals(2, pasted.history!!.applied.size)
    }

    @Test fun filterNamesFollowTheStoreRule() {
        assertTrue(validFilterName("Evening walk"))
        assertFalse(validFilterName("   "))
        assertFalse(validFilterName("a".repeat(65)))
        assertFalse(validFilterName("bad\nname"))
    }

    @Test fun panelUiReadsSelectionStrengthAndReset() {
        val ui = FiltersPanelUi(looks = FilterLooks.catalogue, selectedId = "atlas-coast", strength = 0.64)
        assertNotNull(ui.selected)
        assertEquals(64, ui.strengthPercent)
        assertFalse(ui.canReset)
        assertTrue(ui.copy(strength = 0.3).canReset)
        assertFalse(ui.hasSavedLooks)
    }
}
