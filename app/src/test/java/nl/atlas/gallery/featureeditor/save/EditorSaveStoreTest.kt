package nl.atlas.gallery.featureeditor.save

import nl.atlas.gallery.featureaiedit.save.AiEditImageFormat
import nl.atlas.gallery.featureeditor.engine.AdjustParam
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.NormRect
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** EDIT-3 (#633): the app-private original/recipe journal, on a temp folder only. */
class EditorSaveStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val uri = "content://media/external/images/media/42"
    private val recipe1 = EditRecipe(400, 300, listOf(EditOperation.Rotate90("r", 1)))
    private val recipe2 = EditRecipe(400, 300, listOf(EditOperation.Rotate90("r", 1),
        EditOperation.Adjust("a", AdjustParam.entries.first(), 0.25)))
    private val original = "ORIGINAL".toByteArray()
    private val edit1 = "EDIT-ONE".toByteArray()
    private val edit2 = "EDIT-TWO".toByteArray()

    private fun store() = EditorSaveStore(tmp.root)

    @Test fun corruptJournalIsReportedAndValidNeighborStillScanned() {
        val s = store()
        val other = "content://media/external/images/media/43"
        s.prepareInPlace(uri, original, edit1, recipe1)
        s.prepareInPlace(other, original, edit2, recipe2)
        val meta = java.io.File(s.dir(uri), "meta.properties")
        meta.writeText("uri=$uri\nkind=IN_PLACE\nstate=INVALID_STATE\n")
        val failures = mutableListOf<Exception>()
        val entries = s.entries { directory, recordedUri, failure ->
            assertEquals(s.dir(uri), directory)
            assertEquals(uri, recordedUri)
            failures.add(failure)
        }
        assertEquals(listOf(other), entries.map { it.uri })
        assertEquals(1, failures.size)
        assertTrue(failures.single().stackTraceToString().contains("INVALID_STATE"))
        assertTrue(meta.exists())
        assertArrayEquals(original, s.originalFile(uri).readBytes())
        // An indexless copy retry cannot safely infer absence through corrupt metadata.
        assertTrue(runCatching { s.copyAttempt("unindexed") }.isFailure)
    }

    @Test fun missingJournalUriIsReportedWithoutInventingAnIdentity() {
        val s = store()
        s.prepareInPlace(uri, original, edit1, recipe1)
        java.io.File(s.dir(uri), "meta.properties").writeText("kind=IN_PLACE\nstate=WRITING\n")
        var reported = false
        assertTrue(s.entries { directory, recordedUri, failure ->
            assertEquals(s.dir(uri), directory)
            assertNull(recordedUri)
            assertTrue(failure.message!!.contains("URI"))
            reported = true
        }.isEmpty())
        assertTrue(reported)
    }

    @Test fun firstSaveKeepsOriginalAndCommitsRecipe() {
        val s = store()
        val writing = s.prepareInPlace(uri, original, edit1, recipe1)
        assertEquals(EditorSaveStore.State.WRITING, writing.state)
        assertNull("nothing committed yet", s.recipe(uri))
        assertArrayEquals(edit1, s.pendingFile(uri).readBytes())
        s.commitInPlace(uri)
        val e = s.entry(uri)!!
        assertEquals(EditorSaveStore.State.COMMITTED, e.state)
        assertEquals(EditorSaveStore.sha256(edit1), e.savedSha)
        assertEquals(EditorSaveStore.sha256(original), e.originalSha)
        assertArrayEquals(original, s.originalFile(uri).readBytes())
        assertEquals(recipe1, s.recipe(uri))
        assertFalse(s.pendingFile(uri).exists())
    }

    @Test fun reEditingAnUnchangedAtlasEditKeepsTheTrueOriginal() {
        val s = store()
        s.prepareInPlace(uri, original, edit1, recipe1); s.commitInPlace(uri)
        s.prepareInPlace(uri, edit1, edit2, recipe2); s.commitInPlace(uri)
        assertArrayEquals("Revert must reach the first original", original, s.originalFile(uri).readBytes())
        assertEquals(recipe2, s.recipe(uri))
        assertEquals(EditorSaveStore.sha256(edit2), s.entry(uri)!!.savedSha)
    }

    @Test fun aPhotoChangedOutsideAtlasPreservesTheExistingRecord() {
        val s = store()
        s.prepareInPlace(uri, original, edit1, recipe1); s.commitInPlace(uri)
        val outside = "CHANGED-BY-ANOTHER-APP".toByteArray()
        assertTrue(runCatching { s.prepareInPlace(uri, outside, edit2, recipe2) }.isFailure)
        assertArrayEquals(original, s.originalFile(uri).readBytes())
    }

    @Test fun abortReturnsToThePreviousStateOrToNothing() {
        val s = store()
        s.prepareInPlace(uri, original, edit1, recipe1)
        s.abortPending(uri)
        assertNull("a first save that never reached MediaStore leaves no record", s.entry(uri))
        s.prepareInPlace(uri, original, edit1, recipe1); s.commitInPlace(uri)
        s.prepareInPlace(uri, edit1, edit2, recipe2)
        s.abortPending(uri)
        val e = s.entry(uri)!!
        assertEquals(EditorSaveStore.State.COMMITTED, e.state)
        assertEquals(EditorSaveStore.sha256(edit1), e.savedSha)
        assertEquals(recipe1, s.recipe(uri))
        assertArrayEquals(original, s.originalFile(uri).readBytes())
    }

    @Test fun journalSurvivesANewStoreInstanceLikeAProcessRestart() {
        store().prepareInPlace(uri, original, edit1, recipe1)
        val reopened = store()
        val pending = reopened.entries().single()
        assertEquals(EditorSaveStore.State.WRITING, pending.state)
        assertEquals(EditorSaveStore.sha256(edit1), pending.pendingSha)
        assertArrayEquals(edit1, reopened.pendingFile(uri).readBytes())
    }

    @Test fun copyRecordsRecipeAndSourceWithoutOriginalBytes() {
        val s = store()
        val copy = "content://media/external/images/media/43"
        s.prepareCopy(copy, uri, "id", "identity", "copy.jpg", original, "image/jpeg", edit1, recipe1)
        s.commitCopy(copy)
        val e = s.entry(copy)!!
        assertEquals(EditorSaveStore.Kind.COPY, e.kind)
        assertEquals(uri, e.sourceUri)
        assertEquals(recipe1, s.recipe(copy))
        assertFalse(s.originalFile(copy).exists())
    }

    @Test fun copyDiscardWitnessAndSameRequestTombstoneSurviveRestart() {
        val copy = "content://media/external/images/media/43"
        val id = "discard-id"
        val s = store()
        s.prepareCopy(copy, uri, id, "identity", "copy.jpg", original, "image/jpeg", edit1, recipe1)
        s.beginCopyDiscard(checkNotNull(s.entry(copy)))
        val restarted = store()
        val discarding = checkNotNull(restarted.copyAttempt(id))
        assertEquals(EditorSaveStore.State.COPY_DISCARDING, discarding.state)
        assertArrayEquals(edit1, restarted.pendingBytes(discarding))
        // No release until a successful provider deletion has been recorded.
        assertTrue(runCatching { restarted.finishCopyGone(discarding) }.isFailure)
        restarted.recordCopyDeleted(discarding)
        val again = store()
        val gone = checkNotNull(again.copyAttempt(id))
        assertEquals(EditorSaveStore.State.COPY_GONE, gone.state)
        again.finishCopyGone(gone)
        assertTrue(store().copyGone(id))
        assertNull(store().entry(copy))
        assertTrue(runCatching {
            store().prepareCopy(copy, uri, id, "identity", "copy.jpg", original, "image/jpeg", edit1, recipe1)
        }.isFailure)
    }

    @Test fun ambiguousCopyAbandonKeepsItsJournalAndReservesRequestId() {
        val copy = "content://media/external/images/media/43"
        val s = store()
        s.prepareCopy(copy, uri, "ambiguous", "identity", "copy.jpg", original, "image/jpeg", edit1, recipe1)
        s.beginCopyDiscard(checkNotNull(s.entry(copy)))
        s.abandonCopy(checkNotNull(s.entry(copy)))
        val e = checkNotNull(store().copyAttempt("ambiguous"))
        assertEquals(EditorSaveStore.State.COPY_ABANDONED, e.state)
        assertFalse(store().copyGone("ambiguous"))
        assertArrayEquals(edit1, store().pendingBytes(e))
    }

    @Test fun unresolvedTransactionCannotReplaceOriginalAndCommitIsIdempotent() {
        val s = store()
        s.prepareInPlace(uri, original, edit1, recipe1)
        assertTrue(runCatching { s.prepareInPlace(uri, edit1, edit2, recipe2) }.isFailure)
        // Fail at the former recipe-promotion/metadata crash boundary.
        val dying = EditorSaveStore(tmp.root) { error("synthetic process death") }
        assertTrue(runCatching { dying.commitInPlace(uri) }.isFailure)
        assertEquals(EditorSaveStore.State.WRITING, store().entry(uri)!!.state)
        assertNull(store().recipe(uri))
        store().commitInPlace(uri)
        store().commitInPlace(uri)
        assertEquals(recipe1, store().recipe(uri))
        store().prepareInPlace(uri, edit1, edit2, recipe2)
        store().commitInPlace(uri)
        assertArrayEquals(original, store().originalFile(uri).readBytes())
        assertEquals(recipe2, store().recipe(uri))
    }

    @Test fun copyLineageIsSeparateFromRevertBytes() {
        val s = store()
        val copy = "content://media/external/images/media/43"
        s.prepareCopy(copy, uri, "id", "identity", "copy.jpg", original, "image/jpeg", edit1, recipe1)
        s.commitCopy(copy)
        assertArrayEquals(original, s.baseFile(copy)!!.readBytes())
        s.prepareInPlace(copy, edit1, edit2, recipe2, original, "image/jpeg", "identity")
        s.commitInPlace(copy)
        assertArrayEquals(edit1, s.originalFile(copy).readBytes())
        assertArrayEquals(original, s.baseFile(copy)!!.readBytes())
        assertEquals(recipe2, s.recipe(copy))
    }

    @Test fun damagedPendingCannotCommit() {
        val s = store()
        s.prepareInPlace(uri, original, edit1, recipe1)
        s.pendingFile(uri).writeBytes(edit2)
        assertTrue(runCatching { store().commitInPlace(uri) }.isFailure)
        assertEquals(EditorSaveStore.State.WRITING, store().entry(uri)!!.state)
        assertArrayEquals(original, store().originalFile(uri).readBytes())
    }

    @Test fun policyNamesCopiesAndNeverChangesFormatInPlace() {
        assertEquals("IMG_1_edited.jpg", SavePolicy.copyName("IMG_1.jpg", "jpg", emptySet()))
        assertEquals("IMG_1_edited_3.jpg",
            SavePolicy.copyName("IMG_1.HEIC", "jpg", setOf("img_1_edited.jpg", "IMG_1_edited_2.jpg")))
        assertEquals(OutputFormat(AiEditImageFormat.JPEG, true), OutputFormat.forSource("image/jpeg", 35))
        assertEquals(OutputFormat(AiEditImageFormat.PNG, true), OutputFormat.forSource("image/png", 35))
        assertEquals(OutputFormat(AiEditImageFormat.WEBP, true), OutputFormat.forSource("image/webp", 30))
        assertEquals(OutputFormat(AiEditImageFormat.JPEG, false), OutputFormat.forSource("image/webp", 29))
        assertEquals(OutputFormat(AiEditImageFormat.JPEG, false), OutputFormat.forSource("image/heic", 35))
        assertEquals(OutputFormat(AiEditImageFormat.JPEG, false), OutputFormat.forSource("image/heif", 35))
        assertTrue(SavePolicy.isGeometryOnly(EditRecipe(4, 3, listOf(EditOperation.Rotate90("r", 1),
            EditOperation.Crop("c", NormRect(0.0, 0.0, 0.5, 0.5))))))
        assertFalse(SavePolicy.isGeometryOnly(recipe2))
        assertTrue(SavePolicy.isGeometryOnly(EditRecipe(4, 3)))
    }
}
