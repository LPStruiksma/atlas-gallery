package nl.atlas.gallery.featureeditor.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Trace
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RenderPlan
import nl.atlas.gallery.featureeditor.render.BitmapSource
import nl.atlas.gallery.featureeditor.render.BitmapTileSink
import nl.atlas.gallery.featureeditor.render.EditorAssets
import nl.atlas.gallery.featureeditor.render.IntRect
import nl.atlas.gallery.featureeditor.render.PlanRenderer
import nl.atlas.gallery.featureeditor.render.RenderBitmaps
import nl.atlas.gallery.featureeditor.save.EditedImageSource
import nl.atlas.gallery.featureeditor.save.EditorSaveResult
import nl.atlas.gallery.featureeditor.save.EditorSaver
import nl.atlas.gallery.featureeditor.save.OpenedEditorSource
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * An opened photo: EDIT-3's snapshot (the exact version Save checks against, and the bytes to
 * render: the photo, or for a photo Atlas saved before the immutable recipe base so the user
 * continues the same non-destructive edit), an upright screen-size proxy and the session history.
 */
internal class OpenedPhoto(
    val source: OpenedEditorSource,
    /** Upright (EXIF applied), at most [proxyLongEdge] on its longer side. */
    val proxy: Bitmap,
    val history: EditHistory,
    val canRevertFile: Boolean,
) {
    val sourceWidth: Int get() = history.base.sourceWidth
    val sourceHeight: Int get() = history.base.sourceHeight
}

internal sealed interface OpenResult {
    data class Opened(val photo: OpenedPhoto) : OpenResult
    data class Failed(val reason: EditorOpen) : OpenResult
}

/** What reopening an interrupted Save as copy found (EDIT-3 `resumeCopy`). */
internal sealed interface CopyResume {
    data object None : CopyResume
    data class Published(val copyUri: Uri) : CopyResume
    /** EDIT-3 cannot prove whether the copy exists; the intent stays for a later check. */
    data class Unresolved(val reason: String) : CopyResume
}

/**
 * Opens, renders and exports for the shell. Decoding uses [ImageDecoder], which applies the EXIF
 * orientation to the pixels, so the recipe's source is always the upright picture and EDIT-3
 * writes `Orientation = normal` correctly.
 */
internal class EditorPhotoLoader(
    private val context: Context,
    private val saver: EditorSaver,
    private val assets: EditorAssets = EditorAssets.NONE,
) {
    suspend fun open(uri: Uri, proxyLongEdge: Int, keep: EditHistory? = null): OpenResult = withContext(Dispatchers.IO) {
        Trace.beginSection("editor_open_decode")
        try {
            // EDIT-3: settle interrupted saves first. A conflict on this photo is the user's call,
            // never an automatic write (docs/editor/SAVE.md, recovery).
            val conflicts = runCatching { saver.recover() }
                .onFailure { Log.w("AtlasEditor", "recover failed before open", it) }.getOrDefault(emptyList())
            conflicts.firstOrNull { it.uri == uri }?.let {
                return@withContext OpenResult.Failed(EditorOpen.Interrupted(it.observedSha))
            }
            // EDIT-3 contract (SAVE.md "Input"): open once, decode renderBytes(), keep this snapshot
            // through Save, Copy and any consent round trip. Its recipe continues an Atlas Save.
            val opened = saver.openSource(uri)
            val bytes = opened.renderBytes()
            val decoded = decodeProxy(bytes, proxyLongEdge)
            val recipe = opened.recipe?.takeIf {
                it.sourceWidth == decoded.fullWidth && it.sourceHeight == decoded.fullHeight && it.validate().isEmpty()
            } ?: EditRecipe(decoded.fullWidth, decoded.fullHeight)
            val canRevert = runCatching { saver.canRevert(uri) }
                .onFailure { Log.w("AtlasEditor", "canRevert failed", it) }.getOrDefault(false)
            // After SourceChanged the user's edits carry over when they still fit the new version
            // (same recipe base); otherwise the editor starts from the photo as it is now.
            val history = keep?.takeIf { it.base == recipe } ?: EditHistory.start(recipe)
            OpenResult.Opened(OpenedPhoto(opened, decoded.bitmap, history, canRevert))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The full exception goes to the log (raw diagnostics); the shell shows its state.
            Log.w("AtlasEditor", "open failed for $uri", e)
            when (e) {
                is SecurityException, is FileNotFoundException, is IllegalArgumentException ->
                    OpenResult.Failed(EditorOpen.Unavailable)
                is Exception, is OutOfMemoryError -> OpenResult.Failed(EditorOpen.DecodeFailed)
                else -> throw e
            }
        } finally {
            Trace.endSection()
        }
    }

    /**
     * A Save as copy recorded in [intents] for [uri] that may have finished while the app was
     * gone: ask EDIT-3 for the committed copy without re-rendering. A request that never reached
     * EDIT-3's journal has no copy, so the record is dropped; an unsettled one is kept for later.
     */
    suspend fun resumeCopy(uri: Uri, intents: EditorCopyIntents): CopyResume = withContext(Dispatchers.IO) {
        val intent = intents.pending(uri.toString()) ?: return@withContext CopyResume.None
        try {
            when (val r = saver.resumeCopy(uri, intent.recipe, intent.requestId)) {
                is EditorSaveResult.Saved -> { intents.clear(uri.toString()); CopyResume.Published(r.uri) }
                // Unknown is not absence (SAVE.md): keep the intent so Try again checks once more.
                is EditorSaveResult.CopyUnresolved ->
                    if (r.abandoned) { intents.clear(uri.toString()); CopyResume.None } else CopyResume.Unresolved(r.reason)
                // Never journaled (null) or confirmed deleted: that intent is over.
                else -> { intents.clear(uri.toString()); CopyResume.None }
            }
        } catch (e: Exception) {
            Log.w("AtlasEditor", "copy resume failed; intent kept", e)
            CopyResume.None
        }
    }

    private class Decoded(val bitmap: Bitmap, val fullWidth: Int, val fullHeight: Int)

    private fun decodeProxy(bytes: ByteArray, longEdge: Int): Decoded {
        var rawW = 0
        var rawH = 0
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            rawW = info.size.width
            rawH = info.size.height
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(sampleSizeFor(max(rawW, rawH), longEdge))
        }
        val (fw, fh) = uprightSize(rawW, rawH, bitmap.width, bitmap.height)
        return Decoded(bitmap, fw, fh)
    }

    /**
     * Renders [history]'s displayed recipe at proxy resolution. An empty recipe is the proxy
     * itself, so the first photo pixel never waits for the renderer.
     */
    suspend fun renderPreview(photo: OpenedPhoto, history: EditHistory): Bitmap = withContext(Dispatchers.Default) {
        val recipe = history.displayed
        if (recipe.isEmpty) return@withContext photo.proxy
        val plan = RenderPlan.build(recipe, max(photo.proxy.width, photo.proxy.height))
        PlanRenderer(assets).use { renderer ->
            renderer.renderTile(
                plan, BitmapSource(photo.proxy, photo.sourceWidth, photo.sourceHeight),
                IntRect.size(plan.outputWidth, plan.outputHeight),
                RenderBitmaps.spaceOf(RenderBitmaps.normalized(photo.proxy)), strict = false,
            )
        }
    }

    /** Full-resolution export of [recipe] for EDIT-3, with the Ultra HDR gainmap moved along. */
    suspend fun export(photo: OpenedPhoto, recipe: EditRecipe): EditedImageSource = withContext(Dispatchers.Default) {
        Trace.beginSection("export_start")
        try {
            val full = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(photo.source.renderBytes()))) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val plan = RenderPlan.build(recipe)
            val normalized = RenderBitmaps.normalized(full)
            val space = RenderBitmaps.spaceOf(normalized)
            val sink = BitmapTileSink(plan.outputWidth, plan.outputHeight, space)
            PlanRenderer(assets).use { it.export(plan, BitmapSource(normalized), sink, space) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && full.gainmap != null) {
                EditedImageSource.hdr(sink.bitmap, EditedImageSource.transformGainmap(full.gainmap!!, plan))
            } else {
                EditedImageSource.sdr(sink.bitmap)
            }
        } finally {
            Trace.endSection()
        }
    }

    companion object {
        /** Largest power of two that keeps the decoded long edge at or above [target]. */
        fun sampleSizeFor(sourceLongEdge: Int, target: Int): Int {
            if (sourceLongEdge <= 0 || target <= 0) return 1
            var sample = 1
            while (sourceLongEdge / (sample * 2) >= target) sample *= 2
            return sample
        }

        /**
         * The full-resolution upright size. The header reports the stored size; ImageDecoder
         * turns the pixels for EXIF orientation, so the decoded bitmap's aspect tells whether the
         * axes swapped.
         */
        fun uprightSize(rawW: Int, rawH: Int, decodedW: Int, decodedH: Int): Pair<Int, Int> {
            if (rawW <= 0 || rawH <= 0) return decodedW to decodedH
            val swapped = rawW != rawH && (rawW > rawH) != (decodedW > decodedH)
            return if (swapped) rawH to rawW else rawW to rawH
        }
    }
}
