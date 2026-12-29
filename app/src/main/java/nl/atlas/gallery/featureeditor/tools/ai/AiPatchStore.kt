package nl.atlas.gallery.featureeditor.tools.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.isContentHash
import nl.atlas.gallery.featureeditor.overlay.StickerAssets
import nl.atlas.gallery.featureeditor.render.EditorAssets
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Strict rendering must retain the same diagnostic as Use edit, even after a successful preview. */
internal class AiPatchReadException(hash: String, val reason: AiAssetCheck, cause: Throwable? = null) :
    IOException("AI patch $hash: $reason", cause)

/** Private PNGs shared by candidate validation, rendering and reopened recipes. */
internal class AiPatchStore(private val dir: File) : AiPatchAssets {
    fun put(bitmap: Bitmap): String {
        val (hash, bytes) = StickerAssets.fromBitmap(bitmap)
        Files.createDirectories(dir.toPath())
        val target = path(hash)
        val tmp = File.createTempFile("patch-", ".tmp", dir)
        try {
            tmp.outputStream().use { out -> out.write(bytes); out.fd.sync() }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
        return hash
    }

    private fun path(hash: String): File {
        if (!isContentHash(hash) || Files.isSymbolicLink(dir.toPath())) {
            throw AiPatchReadException(hash, AiAssetCheck.OutsideWorkspace("Invalid patch hash or linked workspace $dir"))
        }
        val file = File(dir, "$hash.png")
        if (Files.isSymbolicLink(file.toPath())) {
            throw AiPatchReadException(hash, AiAssetCheck.OutsideWorkspace("Symbolic link at $file"))
        }
        return file
    }

    override fun check(contentHash: String): AiAssetCheck = try {
        val image = bitmap(contentHash)
        AiAssetCheck.Verified(image.width, image.height).also { image.recycle() }
    } catch (e: AiPatchReadException) {
        e.reason
    }

    fun bitmap(hash: String): Bitmap {
        val file = path(hash)
        if (!file.isFile) throw AiPatchReadException(hash, AiAssetCheck.Missing("No regular file at $file"))
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            throw AiPatchReadException(hash, AiAssetCheck.Missing(e.toString()), e)
        }
        val actual = StickerAssets.sha256(bytes)
        if (actual != hash) throw AiPatchReadException(hash, AiAssetCheck.HashMismatch(actual, "Expected $hash at $file"))
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw AiPatchReadException(hash, AiAssetCheck.Undecodable("BitmapFactory could not decode $file"))
    }

    /** Reuse verified pixels across tiles of one render only. Export always rereads after preview. */
    fun forRender(recipe: EditRecipe, other: EditorAssets): EditorAssets {
        val hashes = recipe.operations.filterIsInstance<EditOperation.RasterPatch>()
            .flatMapTo(mutableSetOf()) { listOfNotNull(it.contentHash, it.maskHash) }
        if (hashes.isEmpty()) return other
        return object : EditorAssets by other {
            private val decoded = mutableMapOf<String, Bitmap>()
            override fun bitmap(contentHash: String): Bitmap? =
                if (contentHash in hashes) decoded.getOrPut(contentHash) { this@AiPatchStore.bitmap(contentHash) }
                else other.bitmap(contentHash)
        }
    }

    fun hasFiles(): Boolean = dir.isDirectory && !Files.isSymbolicLink(dir.toPath()) &&
        (dir.list() ?: throw IOException("Cannot list patch store $dir")).isNotEmpty()

    fun sweep(keep: Set<String>) {
        if (!dir.exists() || Files.isSymbolicLink(dir.toPath())) return
        for (file in dir.listFiles() ?: throw IOException("Cannot list patch store $dir")) {
            val hash = file.nameWithoutExtension
            if (file.extension == "png" && isContentHash(hash) && hash !in keep && file.isFile) {
                Files.deleteIfExists(file.toPath())
            }
        }
    }
}
