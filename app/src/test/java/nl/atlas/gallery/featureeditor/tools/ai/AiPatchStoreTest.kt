package nl.atlas.gallery.featureeditor.tools.ai

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RenderPlan
import nl.atlas.gallery.featureeditor.overlay.DecorationAssetStore
import nl.atlas.gallery.featureeditor.overlay.StickerAssets
import nl.atlas.gallery.featureeditor.render.BitmapSource
import nl.atlas.gallery.featureeditor.render.BitmapTileSink
import nl.atlas.gallery.featureeditor.render.CpuPixelBackend
import nl.atlas.gallery.featureeditor.render.EditorAssets
import nl.atlas.gallery.featureeditor.render.IntRect
import nl.atlas.gallery.featureeditor.render.PixelSpace
import nl.atlas.gallery.featureeditor.render.PlanRenderer
import nl.atlas.gallery.featureeditor.save.EditorSaveStore
import nl.atlas.gallery.featureeditor.save.EditorSaver
import nl.atlas.gallery.featureeditor.ui.LockedEditorAssets
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AiPatchStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir by lazy { tmp.newFolder("patches") }
    private val store by lazy { AiPatchStore(dir) }
    private val assets by lazy {
        LockedEditorAssets(DecorationAssetStore(tmp.newFolder("stickers")).withLooks(EditorAssets.NONE))
    }
    private val history = EditHistory.start(EditRecipe(8, 8))
    private val host = AiToolHost("session", "source") { "operation" }
    private fun pixels(color: Int) = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private fun candidate(hash: String, mask: String? = null): AiToolCandidate {
        val snap = host.open(AiToolKind.AI_EDIT, history, 8, 8, "0".repeat(64))
        return AiToolCandidate(snap.sessionId, snap.operationId, snap.recipeRevision, snap.kind, hash, 8, 8, maskHash = mask)
    }

    @Test fun acceptedPixelsReachPreviewAndStrictExport() {
        val hash = store.put(pixels(Color.WHITE))
        assertEquals(hash, store.put(pixels(Color.WHITE)))
        assertEquals(Color.WHITE, AiPatchStore(dir).bitmap(hash).getPixel(0, 0))
        val applied = host.accept(candidate(hash), history, store) as AiAcceptResult.Applied
        val plan = RenderPlan.build(applied.history.committed)
        val source = BitmapSource(pixels(Color.BLACK))
        val sink = BitmapTileSink(8, 8, PixelSpace.SRGB)
        PlanRenderer(store.forRender(applied.history.committed, assets), CpuPixelBackend()).use {
            val preview = it.renderTile(plan, source, IntRect.size(8, 8), PixelSpace.SRGB, strict = false)
            assertEquals(Color.WHITE, preview.getPixel(4, 4))
        }
        PlanRenderer(store.forRender(applied.history.committed, assets), CpuPixelBackend()).use {
            it.export(plan, source, sink, PixelSpace.SRGB)
        }
        assertEquals(Color.WHITE, sink.bitmap.getPixel(4, 4))
    }

    @Test fun tamperingAfterPreviewPreservesTheStoreReasonThroughAcceptanceAndExport() {
        val hash = store.put(pixels(Color.RED))
        val other = store.put(pixels(Color.BLUE))
        val result = candidate(hash)
        val accepted = host.accept(result, history, store) as AiAcceptResult.Applied
        val recipe = accepted.history.committed
        store.forRender(recipe, assets).bitmap(hash)
        File(dir, "$other.png").copyTo(File(dir, "$hash.png"), overwrite = true)
        val reason = store.check(hash) as AiAssetCheck.HashMismatch
        assertEquals(other, reason.actualHash)
        val retry = AiToolHost("session", "source") { "operation" }
        retry.open(result.kind, history, 8, 8, "0".repeat(64))
        val refusal = retry.accept(result, history, store) as AiAcceptResult.Refused
        assertEquals(AiRejection.ASSET_HASH_MISMATCH, refusal.why)
        assertEquals(reason, refusal.asset!!.check)
        val failure = assertThrows(AiPatchReadException::class.java) {
            PlanRenderer(store.forRender(recipe, assets), CpuPixelBackend()).use {
                it.export(RenderPlan.build(recipe), BitmapSource(pixels(Color.BLACK)),
                    BitmapTileSink(8, 8, PixelSpace.SRGB), PixelSpace.SRGB)
            }
        }
        assertEquals(reason, failure.reason)
    }

    @Test fun undecodableBytesWithMatchingHashKeepTheirOwnReason() {
        val bytes = "invalid image".toByteArray()
        val hash = StickerAssets.sha256(bytes)
        File(dir, "$hash.png").writeBytes(bytes)
        val refusal = host.accept(candidate(hash), history, store) as AiAcceptResult.Refused
        assertEquals(AiRejection.ASSET_UNDECODABLE, refusal.why)
        assertEquals(store.check(hash), refusal.asset!!.check)
    }

    @Test fun closingAnotherPhotoPreservesPendingAndSavedRecipes() = runBlocking {
        val journal = EditorSaveStore(tmp.newFolder("journal"))
        val saver = EditorSaver(RuntimeEnvironment.getApplication(), journal)
        val hash = store.put(pixels(Color.RED))
        val orphan = store.put(pixels(Color.BLUE))
        val applied = host.accept(candidate(hash), history, store) as AiAcceptResult.Applied
        journal.prepareInPlace("other", byteArrayOf(1), byteArrayOf(2), applied.history.committed)
        saver.sweepPatches(store, history)
        assertTrue(store.check(hash) is AiAssetCheck.Verified)
        assertTrue(store.check(orphan) is AiAssetCheck.Missing)
        journal.commitInPlace("other")
        saver.sweepPatches(store, history)
        assertTrue(store.check(hash) is AiAssetCheck.Verified)
    }

    @Test fun missingAndEscapedFilesAreDistinct() {
        val hash = store.put(pixels(Color.WHITE))
        val file = File(dir, "$hash.png")
        val outside = file.copyTo(File(tmp.root, "outside.png"))
        assertTrue(file.delete())
        assertTrue(assertThrows(AiPatchReadException::class.java) { store.bitmap(hash) }.reason is AiAssetCheck.Missing)
        Files.createSymbolicLink(file.toPath(), outside.toPath())
        assertTrue(store.check(hash) is AiAssetCheck.OutsideWorkspace)
    }

    @Test fun sweepRetainsUndoRedoAndPendingMasksUntilHistoryBranches() {
        val hash = store.put(pixels(Color.RED))
        val mask = store.put(pixels(Color.WHITE))
        val orphan = store.put(pixels(Color.BLUE))
        val applied = host.accept(candidate(hash, mask), history, store) as AiAcceptResult.Applied
        for (state in listOf(applied.history, applied.history.undo(), history.preview(applied.patch))) {
            store.sweep(state.referencedContentHashes())
            assertTrue(store.check(hash) is AiAssetCheck.Verified)
            assertTrue(store.check(mask) is AiAssetCheck.Verified)
            assertTrue(store.check(orphan) is AiAssetCheck.Missing)
        }
        store.sweep(history.referencedContentHashes())
        assertTrue(dir.listFiles()!!.isEmpty())
    }
}
