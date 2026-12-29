package nl.atlas.gallery.featureeditor.tools.ai

import nl.atlas.gallery.featureeditor.engine.AdjustParam
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.NormRect
import nl.atlas.gallery.featureeditor.engine.PatchSpace
import nl.atlas.gallery.featureeditor.engine.PatchTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiToolHostTest {
    private fun hash(c: Char) = c.toString().repeat(64)
    private val working = hash('0')
    private val stored = HashMap<String, Pair<Int, Int>>()
    private val failures = HashMap<String, AiAssetCheck>()
    private val assets = AiPatchAssets { h ->
        failures[h] ?: stored[h]?.let { (w, ht) -> AiAssetCheck.Verified(w, ht) } ?: AiAssetCheck.Missing("no file for $h")
    }
    private var counter = 0
    private fun host() = AiToolHost("session-1", "source-fp") { "op-${++counter}" }

    private fun candidate(snap: AiToolSnapshot, content: String, w: Int, h: Int, region: PixelRect? = null, mask: String? = null) =
        AiToolCandidate(snap.sessionId, snap.operationId, snap.recipeRevision, snap.kind, content, w, h, region, mask)

    /** Trace A: crop -> AI Edit -> Use edit -> Undo -> Redo, one output-space patch. */
    @Test fun aiEditBecomesOneUndoableOutputPatch() {
        var h = EditHistory.start(EditRecipe(4000, 3000))
            .apply(EditOperation.Crop("crop", NormRect(0.125, 350.0 / 3000, 0.875, 2350.0 / 3000)))
        val host = host()
        val snap = host.open(AiToolKind.AI_EDIT, h, 3000, 2000, working)
        assertEquals(1, h.applied.size)
        stored[hash('a')] = 1500 to 1000
        val r = host.accept(candidate(snap, hash('a'), 1500, 1000), h, assets) as AiAcceptResult.Applied
        h = r.history
        assertEquals(2, h.applied.size)
        val patch = h.applied.last() as EditOperation.RasterPatch
        assertEquals(PatchSpace.OUTPUT, patch.space)
        assertEquals(PatchTool.AI_EDIT, patch.tool)
        assertEquals(NormRect.FULL, patch.rect)
        assertEquals(1500, patch.pixelWidth)
        assertTrue(r.provenance.fullFrame)
        assertEquals(ProcessingClass.EXTERNAL_PROVIDER, r.provenance.processing)
        assertTrue(host.requiresAiLabel(h))
        assertEquals(1, h.applied.count { it is EditOperation.Crop })

        h = h.undo()
        assertEquals(1, h.applied.size)
        assertFalse(host.requiresAiLabel(h))
        h = h.redo()
        assertEquals(patch, h.applied.last())
        assertTrue(hash('a') in h.referencedContentHashes())
        assertTrue(h.setComparing(true).displayed.isEmpty)
        // Use edit again (double tap / late callback) cannot add a second patch.
        assertEquals(AiAcceptResult.Refused(AiRejection.ALREADY_RESOLVED), host.accept(candidate(snap, hash('a'), 1500, 1000), h, assets))
    }

    /** Trace B: adjust -> Swap person on a region -> Use edit -> Revert. */
    @Test fun faceSwapRegionPatchThenRevert() {
        var h = EditHistory.start(EditRecipe(1200, 800)).apply(EditOperation.Adjust("exp", AdjustParam.EXPOSURE, 0.3))
        val host = host()
        val snap = host.open(AiToolKind.FACE_SWAP, h, 1200, 800, working)
        stored[hash('b')] = 160 to 190
        stored[hash('c')] = 160 to 190
        val region = PixelRect(260, 180, 420, 370)
        val r = host.accept(candidate(snap, hash('b'), 160, 190, region, hash('c')), h, assets) as AiAcceptResult.Applied
        h = r.history
        val patch = r.patch
        assertEquals(PatchTool.FACE_SWAP, patch.tool)
        assertEquals(hash('c'), patch.maskHash)
        assertEquals(260.0 / 1200, patch.rect.left, 1e-12)
        assertEquals(370.0 / 800, patch.rect.bottom, 1e-12)
        assertEquals(ProcessingClass.LOCAL, r.provenance.processing)
        assertFalse(r.provenance.fullFrame)
        assertEquals(r.provenance, host.provenanceOf(patch.id))
        h = h.revertAll()
        assertTrue(h.committed.isEmpty)
        assertTrue(h.canRedo)
    }

    /** Trace C: Erase cancelled; a late result cannot commit. */
    @Test fun cancelledEraseNeverCommits() {
        val h = EditHistory.start(EditRecipe(1024, 768))
        val host = host()
        val snap = host.open(AiToolKind.ERASE, h, 1024, 768, working)
        assertTrue(host.cancel(snap.operationId))
        assertFalse(host.cancel(snap.operationId))
        stored[hash('d')] = 1024 to 768
        assertEquals(AiRejection.ALREADY_RESOLVED, (host.accept(candidate(snap, hash('d'), 1024, 768), h, assets) as AiAcceptResult.Refused).why)
        assertNull(host.current)
    }

    @Test fun reopeningCancelsTheEarlierOperationAndNeverReusesIds() {
        val h = EditHistory.start(EditRecipe(100, 100))
        // The id source repeats itself; the host must skip the already-used id.
        val ids = ArrayDeque(listOf("x", "x", "y"))
        val host = AiToolHost("s", "fp") { ids.removeFirst() }
        val a = host.open(AiToolKind.ERASE, h, 100, 100, working)
        val b = host.open(AiToolKind.ERASE, h, 100, 100, working)
        assertEquals("x", a.operationId)
        assertEquals("y", b.operationId)
        stored[hash('e')] = 100 to 100
        assertEquals(AiAcceptResult.Refused(AiRejection.ALREADY_RESOLVED), host.accept(candidate(a, hash('e'), 100, 100), h, assets))
        assertTrue(host.accept(candidate(b, hash('e'), 100, 100), h, assets) is AiAcceptResult.Applied)
    }

    @Test fun staleRevisionIsRefusedAndHistoryUnchanged() {
        val h = EditHistory.start(EditRecipe(100, 100))
        val host = host()
        val snap = host.open(AiToolKind.AI_EDIT, h, 100, 100, working)
        stored[hash('f')] = 100 to 100
        val edited = h.apply(EditOperation.Rotate90("r", 1))
        assertEquals(AiAcceptResult.Refused(AiRejection.STALE_REVISION), host.accept(candidate(snap, hash('f'), 100, 100), edited, assets))
        // Undoing back to the same rendered recipe makes it applicable again.
        assertTrue(host.accept(candidate(snap, hash('f'), 100, 100), edited.undo(), assets) is AiAcceptResult.Applied)
    }

    @Test fun invalidCandidatesFailClosed() {
        val h = EditHistory.start(EditRecipe(400, 300))
        val host = host()
        val snap = host.open(AiToolKind.AI_EDIT, h, 400, 300, working)
        fun why(c: AiToolCandidate, hist: EditHistory = h) = (host.accept(c, hist, assets) as AiAcceptResult.Refused).why
        assertEquals(AiRejection.ASSET_MISSING, why(candidate(snap, hash('1'), 400, 300)))
        stored[hash('1')] = 400 to 300
        assertEquals(AiRejection.SIZE_MISMATCH, why(candidate(snap, hash('1'), 200, 150)))
        stored[hash('2')] = 800 to 600
        assertEquals(AiRejection.UPSCALED, why(candidate(snap, hash('2'), 800, 600)))
        stored[hash('3')] = 300 to 300
        assertEquals(AiRejection.ASPECT_CHANGED, why(candidate(snap, hash('3'), 300, 300)))
        assertEquals(AiRejection.REGION_OUT_OF_BOUNDS, why(candidate(snap, hash('1'), 400, 300, PixelRect(0, 0, 401, 300))))
        stored[hash('4')] = 10 to 10
        assertEquals(AiRejection.MASK_MISMATCH, why(candidate(snap, hash('1'), 400, 300, mask = hash('4'))))
        assertEquals(AiRejection.MALFORMED_HASH, why(candidate(snap, "not-a-hash", 400, 300)))
        assertEquals(AiRejection.WRONG_TOOL, why(candidate(snap, hash('1'), 400, 300).copy(kind = AiToolKind.ERASE, processing = ProcessingClass.LOCAL)))
        assertEquals(AiRejection.PROCESSING_MISMATCH, why(candidate(snap, hash('1'), 400, 300).copy(processing = ProcessingClass.LOCAL)))
        assertEquals(AiRejection.WRONG_SESSION, why(candidate(snap, hash('1'), 400, 300).copy(sessionId = "other")))
        assertEquals(AiRejection.PENDING_EDIT, why(candidate(snap, hash('1'), 400, 300), h.preview(EditOperation.Adjust("p", AdjustParam.EXPOSURE, 0.1))))
        // Every refusal kept the operation open; a valid candidate still commits once.
        assertTrue(host.accept(candidate(snap, hash('1'), 400, 300), h, assets) is AiAcceptResult.Applied)
    }

    @Test fun provenanceIsPrivacySafeAndCarriesTheAiLabel() {
        val h = EditHistory.start(EditRecipe(100, 100))
        val host = host()
        val snap = host.open(AiToolKind.AI_EDIT, h, 100, 100, working)
        stored[hash('5')] = 100 to 100
        val p = (host.accept(candidate(snap, hash('5'), 100, 100), h, assets) as AiAcceptResult.Applied).provenance
        assertEquals("Edited with AI", p.label)
        assertTrue(p.digitalSourceType.endsWith("compositeWithTrainedAlgorithmicMedia"))
        val fields = p.toString()
        listOf("prompt", "uri", "path", "person", "gps").forEach { assertFalse(fields.lowercase().contains(it)) }
    }

    /** Codex P1 on #2055: each asset failure keeps its own reason and the store's diagnostics. */
    @Test fun assetFailuresKeepTheirSpecificReasonAndDiagnostics() {
        val h = EditHistory.start(EditRecipe(400, 300))
        val host = host()
        val snap = host.open(AiToolKind.ERASE, h, 400, 300, working)
        fun refused(c: AiToolCandidate) = host.accept(c, h, assets) as AiAcceptResult.Refused

        val missing = refused(candidate(snap, hash('6'), 400, 300))
        assertEquals(AiRejection.ASSET_MISSING, missing.why)
        assertEquals(AiAssetFailure(AiAssetRole.RASTER, hash('6'), AiAssetCheck.Missing("no file for ${hash('6')}")), missing.asset)

        failures[hash('7')] = AiAssetCheck.OutsideWorkspace("java.lang.SecurityException: /sdcard/x.png is not under ai-patches/")
        val outside = refused(candidate(snap, hash('7'), 400, 300))
        assertEquals(AiRejection.ASSET_OUTSIDE_WORKSPACE, outside.why)
        assertEquals(failures[hash('7')], outside.asset?.check)

        failures[hash('8')] = AiAssetCheck.Undecodable("BitmapFactory returned null: unsupported header 0x00000000")
        assertEquals(AiRejection.ASSET_UNDECODABLE, refused(candidate(snap, hash('8'), 400, 300)).why)

        failures[hash('9')] = AiAssetCheck.HashMismatch(actualHash = hash('f'))
        val bad = refused(candidate(snap, hash('9'), 400, 300))
        assertEquals(AiRejection.ASSET_HASH_MISMATCH, bad.why)
        assertEquals(hash('f'), (bad.asset?.check as AiAssetCheck.HashMismatch).actualHash)

        // A mask failure names the mask, not the raster.
        stored[hash('a')] = 400 to 300
        failures[hash('b')] = AiAssetCheck.Undecodable("truncated PNG IDAT")
        val mask = refused(candidate(snap, hash('a'), 400, 300, mask = hash('b')))
        assertEquals(AiRejection.ASSET_UNDECODABLE, mask.why)
        assertEquals(AiAssetRole.MASK, mask.asset?.role)
        assertEquals(hash('b'), mask.asset?.contentHash)

        // Refusals without an asset problem carry no asset record.
        assertNull(refused(candidate(snap, hash('a'), 200, 150)).asset)
        // The operation stayed open throughout.
        assertTrue(host.accept(candidate(snap, hash('a'), 400, 300), h, assets) is AiAcceptResult.Applied)
    }
}
