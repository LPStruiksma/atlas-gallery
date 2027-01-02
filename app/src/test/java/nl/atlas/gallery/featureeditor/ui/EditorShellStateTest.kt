package nl.atlas.gallery.featureeditor.ui

import nl.atlas.gallery.featureeditor.engine.AdjustParam
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** EDIT-4 (#634): the shell's states and transitions, without Android. */
class EditorShellStateTest {
    private val recipe = EditRecipe(4000, 3000)
    private val exposure = EditOperation.Adjust("a1", AdjustParam.EXPOSURE, 0.3)
    private fun ready(canRevert: Boolean = false) = EditorShellState().opened(EditHistory.start(recipe), canRevert)

    @Test fun openingShowsNoActions() {
        val s = EditorShellState()
        assertEquals(EditorOpen.Opening, s.open)
        assertFalse(s.canSave); assertFalse(s.canUndo); assertFalse(s.showRevert); assertFalse(s.showCompare)
        val (next, close) = s.back()
        assertTrue("Back while opening closes at once", close)
        assertSame(s, next)
    }

    @Test fun cleanPhotoSaveDisabledAndBackCloses() {
        val s = ready()
        assertFalse(s.isDirty); assertFalse(s.canSave); assertFalse(s.canSaveCopy); assertFalse(s.showCompare)
        assertEquals(EditorDialog.None, s.back().first.dialog)
        assertTrue(s.back().second)
    }

    @Test fun anEditEnablesSaveUndoAndCompareAndBackAsksToDiscard() {
        val s = ready().edit(exposure)
        assertTrue(s.isDirty); assertTrue(s.canSave); assertTrue(s.canSaveCopy); assertTrue(s.canUndo); assertTrue(s.showCompare)
        val (asked, close) = s.back()
        assertFalse(close)
        assertEquals(EditorDialog.Discard, asked.dialog)
        // Keep editing (the default) keeps the recipe.
        val kept = asked.dismissDialog()
        assertEquals(listOf(exposure), kept.history!!.committed.operations)
        // Back again on the dialog only dismisses it.
        assertEquals(EditorDialog.None, asked.back().first.dialog)
        assertFalse(asked.back().second)
    }

    @Test fun undoRedoAreOneHistory() {
        val s = ready().edit(exposure).undo()
        assertFalse(s.isDirty); assertTrue(s.canRedo)
        val r = s.redo()
        assertTrue(r.isDirty); assertFalse(r.canRedo)
    }

    @Test fun compareNeverChangesTheRecipeAndNeedsAnEdit() {
        assertFalse(ready().compare(true).comparing)
        val s = ready().edit(exposure).compare(true)
        assertTrue(s.comparing)
        assertTrue(s.history!!.displayed.isEmpty)
        assertEquals(listOf(exposure), s.history!!.committed.operations)
        assertFalse(s.compare(false).comparing)
    }

    @Test fun savingSuppressesDuplicateSubmitAndEdits() {
        val saving = ready().edit(exposure).openSaveMenu(true).startSave(EditorSaveMode.IN_PLACE)
        assertEquals(EditorSave.Saving(EditorSaveMode.IN_PLACE), saving.save)
        assertFalse(saving.saveMenuOpen)
        assertFalse(saving.canSave); assertFalse(saving.canUndo)
        assertSame(saving, saving.startSave(EditorSaveMode.COPY))
        assertSame(saving, saving.edit(EditOperation.Rotate90("r1", 1)))
        val (stay, close) = saving.back()
        assertFalse("Back never abandons a save in flight", close)
        assertSame(saving, stay)
    }

    @Test fun saveFailureKeepsTheRecipeAndAllowsRetry() {
        val failed = ready().edit(exposure).startSave(EditorSaveMode.COPY).saveFailed(EditorSaveMode.COPY)
        assertEquals(EditorSave.Failed(EditorSaveMode.COPY), failed.save)
        assertEquals(listOf(exposure), failed.history!!.committed.operations)
        assertTrue(failed.canSave)
        assertEquals(EditorSave.Saving(EditorSaveMode.COPY), failed.saveDismissed().startSave(EditorSaveMode.COPY).save)
        // Back on the failure dialog dismisses it, it does not discard.
        val (dismissed, close) = failed.back()
        assertFalse(close)
        assertEquals(EditorSave.Idle, dismissed.save)
    }

    @Test fun revertOnlyWithAnAtlasOriginalAndAfterConfirming() {
        assertFalse(ready(canRevert = false).showRevert)
        assertEquals(EditorDialog.None, ready(canRevert = false).askRevert().dialog)
        val asked = ready(canRevert = true).askRevert()
        assertEquals(EditorDialog.Revert, asked.dialog)
        val reverting = asked.startRevert()
        assertEquals(EditorSave.Reverting, reverting.save)
        assertTrue(reverting.isBusy)
        assertEquals(EditorSave.RevertFailed, reverting.revertFailed().save)
    }

    @Test fun openFailuresAreDistinctAndRetryable() {
        val gone = EditorShellState().failedToOpen(EditorOpen.Unavailable)
        assertEquals(EditorOpen.Unavailable, gone.open)
        assertFalse(gone.canSave)
        assertEquals(EditorOpen.Opening, gone.reopening().open)
        assertEquals(EditorOpen.DecodeFailed, EditorShellState().failedToOpen(EditorOpen.DecodeFailed).open)
    }

    @Test fun toolTabsAreTheEdit0Categories() {
        assertEquals(listOf("Transform", "Adjust", "Filters", "Decorate", "AI"), EditorTool.entries.map { it.label })
    }

    @Test fun proxySampleSizeKeepsTheScreenEdge() {
        assertEquals(1, EditorPhotoLoader.sampleSizeFor(2000, 2340))
        assertEquals(1, EditorPhotoLoader.sampleSizeFor(4000, 2340))
        assertEquals(2, EditorPhotoLoader.sampleSizeFor(5000, 2340))
        assertEquals(4, EditorPhotoLoader.sampleSizeFor(12000, 2340))
        assertEquals(1, EditorPhotoLoader.sampleSizeFor(0, 2340))
    }

    @Test fun uprightSizeFollowsExifTurnedPixels() {
        // A portrait photo stored landscape with EXIF rotate 90: decoded pixels are portrait.
        assertEquals(3000 to 4000, EditorPhotoLoader.uprightSize(4000, 3000, 750, 1000))
        assertEquals(4000 to 3000, EditorPhotoLoader.uprightSize(4000, 3000, 1000, 750))
        assertEquals(500 to 500, EditorPhotoLoader.uprightSize(500, 500, 250, 250))
        assertEquals(10 to 20, EditorPhotoLoader.uprightSize(0, 0, 10, 20))
    }

    @Test fun interruptedSaveWaitsForTheUsersChoice() {
        val s = EditorShellState().failedToOpen(EditorOpen.Interrupted("abc"))
        assertFalse(s.canSave)
        assertTrue((s.open as EditorOpen.Interrupted).canFinish)
        val resolving = s.resolvingInterrupted()
        assertTrue(resolving.isBusy)
        assertFalse((resolving.open as EditorOpen.Interrupted).canFinish)
        assertFalse("Back never leaves a write in flight", resolving.back().second)
        assertTrue("Leave as is closes", s.back().second)
        // Without a digest to check against there is nothing safe to finish.
        val unread = EditorShellState().failedToOpen(EditorOpen.Interrupted(null))
        assertSame(unread, unread.resolvingInterrupted())
    }

    @Test fun copyIntentKeepsItsIdForRetryAndGetsANewOneForANewIntent() {
        val dir = java.nio.file.Files.createTempDirectory("copy-intents").toFile()
        try {
            val intents = EditorCopyIntents(dir)
            val uri = "content://media/external/images/media/42"
            val edited = recipe.copy(operations = listOf(exposure))
            val first = intents.begin(uri, edited, retry = false)
            assertEquals(first, intents.begin(uri, edited, retry = true))
            assertEquals(edited, intents.pending(uri)!!.recipe)
            // A retry of a different recipe is a new intent.
            val other = intents.begin(uri, recipe, retry = true)
            assertFalse(other == first)
            // A fresh Save as copy tap is a new intent too.
            assertFalse(intents.begin(uri, recipe, retry = false) == other)
            // Survives a new instance (process death).
            val reloaded = EditorCopyIntents(dir).pending(uri)!!
            intents.clear(uri)
            assertEquals(null, intents.pending(uri))
            assertEquals(recipe, reloaded.recipe)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun sourceChangedKeepsTheEditsAndSaysWhy() {
        val dirty = ready().edit(exposure)
        val saving = dirty.startSave(EditorSaveMode.IN_PLACE)
        // The host reopens the new version with the same history, then reports why Save stopped.
        val reopened = saving.reopening().opened(dirty.history!!, false).saveFailed(EditorSaveMode.IN_PLACE, SaveProblem.SOURCE_CHANGED)
        assertEquals(EditorSave.Failed(EditorSaveMode.IN_PLACE, SaveProblem.SOURCE_CHANGED), reopened.save)
        assertEquals(listOf(exposure), reopened.history!!.committed.operations)
        // Back first dismisses the message, then asks to discard the still-dirty edit.
        val dismissed = reopened.back().first
        assertEquals(EditorSave.Idle, dismissed.save)
        assertEquals(EditorDialog.Discard, dismissed.back().first.dialog)
    }

    @Test fun unresolvedCopyIsItsOwnStateNotAFailure() {
        val s = ready().edit(exposure).startSave(EditorSaveMode.COPY).copyUnresolved()
        assertEquals(EditorSave.CopyUnresolved, s.save)
        assertFalse(s.isBusy)
        assertFalse("Back never closes over an unresolved copy", s.back().second)
    }

    @Test fun revertOfAnOutsideChangeNeedsItsOwnConfirmation() {
        val s = ready(canRevert = true).startRevert().askRevertChangedOutside()
        assertEquals(EditorDialog.RevertChangedOutside, s.dialog)
        assertEquals(EditorSave.Idle, s.save)
        assertEquals(EditorDialog.None, s.back().first.dialog)
    }
}
