package nl.atlas.gallery.featureeditor.ui

import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * EDIT-3's Save as copy contract (`docs/editor/SAVE.md`): one `copyRequestId` per explicit Save
 * as copy intent, kept across Retry and process death, and a new one only for a new intent. A
 * retried or resumed request then returns the copy that was already published instead of a second
 * one.
 *
 * Kept in app-private no-backup storage, one small file per source photo: the request ID and the
 * recipe it was for (no pixels, no file names). Cleared when the copy is confirmed or the user
 * abandons that intent.
 */
internal class EditorCopyIntents(private val root: File) {
    data class Intent(val requestId: String, val recipe: EditRecipe)

    /** The ID for this copy intent: the stored one when it is a retry of the same recipe, else new. */
    @Synchronized
    fun begin(sourceUri: String, recipe: EditRecipe, retry: Boolean): String {
        val existing = read(sourceUri)
        if (retry && existing != null && existing.recipe == recipe) return existing.requestId
        val id = UUID.randomUUID().toString()
        write(sourceUri, Intent(id, recipe))
        return id
    }

    @Synchronized
    fun pending(sourceUri: String): Intent? = read(sourceUri)

    @Synchronized
    fun clear(sourceUri: String) {
        file(sourceUri).delete()
    }

    private fun file(sourceUri: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(sourceUri.toByteArray())
        return File(root, digest.joinToString("") { "%02x".format(it) } + ".copy")
    }

    private fun read(sourceUri: String): Intent? = runCatching {
        val lines = file(sourceUri).takeIf { it.isFile }?.readText()?.split('\n', limit = 2) ?: return null
        if (lines.size != 2 || lines[0].isBlank()) return null
        Intent(lines[0], RecipeJson.decode(lines[1]))
    }.getOrNull()

    private fun write(sourceUri: String, intent: Intent) {
        root.mkdirs()
        val target = file(sourceUri)
        val tmp = File(root, target.name + ".tmp")
        tmp.writeText(intent.requestId + "\n" + RecipeJson.encode(intent.recipe))
        check(tmp.renameTo(target)) { "Couldn't record the copy request" }
    }
}
