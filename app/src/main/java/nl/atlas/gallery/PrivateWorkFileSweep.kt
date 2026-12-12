package nl.atlas.gallery

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/**
 * PRIV-3 (#1238): app-private working files that outlive their use are removed, never a file a
 * restored draft or flow can still reach. Touches only three named roots below `cacheDir`;
 * never follows a symlink; everything else in the cache is left alone.
 *
 * - `atlas-ai-edit/<session>`: deleted when [Keep.aiEditSessions] lacks the session and nothing
 *   in it changed for [MAX_AGE_MS].
 * - `atlas-identity-kept/<flowId>`: the folder is named by SwapPersonViewModel's saved KEY_FLOW,
 *   not by the caller session. [recordSwapOwner] writes the positive flow-to-caller mapping into
 *   the folder; a folder without one is legacy/ambiguous and is always retained.
 * - `atlas-identity-avatars/<epochPrefix>-<face>.jpg`: only files of the current People epoch
 *   survive; with no epoch (People off, grant lost) they are all purged. Avatars are rebuilt on demand.
 */
internal object PrivateWorkFileSweep {
    const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    const val AI_EDIT = "atlas-ai-edit"
    const val KEPT = "atlas-identity-kept"
    const val AVATARS = "atlas-identity-avatars"
    const val OWNER_MARKER = "owner-session"

    data class Keep(
        val aiEditSessions: Set<String>,
        val swapCallerSessions: Set<String>,
        /** Current People epoch, or null when People is off or the photo grant is gone. */
        val peopleEpoch: String?,
        /** False while an opted-in People host is still restoring its published epoch. */
        val sweepAvatars: Boolean = true
    )

    data class Report(val deleted: List<String>, val retained: List<String>, val failures: List<String>)

    /** A subtree whose contents could not be listed: the whole candidate is retained, never aged by its own mtime. */
    private class Unenumerable(val path: String) : Exception("listFiles() returned null for $path")

    fun avatarPrefix(epoch: String): String = sha(epoch).take(16)
    fun avatarName(epoch: String, faceUid: String): String = avatarPrefix(epoch) + "-" + sha("$epoch|$faceUid").take(16) + ".jpg"

    /** Positive mapping from the real kept-folder owner (flow id) to the caller session that restores it. */
    fun recordSwapOwner(cacheDir: File, flowId: String, callerSession: String) {
        val dir = File(File(cacheDir, KEPT), flowId)
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create kept folder $dir" }
        File(dir, OWNER_MARKER).writeText(callerSession)
    }

    /** Purge every cached Swap person avatar under the canonical [AVATARS] root without touching other folders. */
    fun purgeAvatars(cacheDir: File): Report {
        val deleted = ArrayList<String>()
        val retained = ArrayList<String>()
        val failures = ArrayList<String>()
        val cache = cacheDir.canonicalFile
        children(cache, AVATARS, failures)?.forEach { file ->
            drop(file, "$AVATARS/${file.name}", deleted, failures)
        }
        return Report(deleted, retained, failures)
    }

    fun run(cacheDir: File, keep: Keep, now: Long = System.currentTimeMillis()): Report {
        val deleted = ArrayList<String>()
        val retained = ArrayList<String>()
        val failures = ArrayList<String>()
        val cache = cacheDir.canonicalFile
        children(cache, AI_EDIT, failures)?.forEach { dir ->
            val name = dir.name
            when {
                !dir.isDirectory -> retained += "$AI_EDIT/$name (not a folder)"
                name in keep.aiEditSessions -> retained += "$AI_EDIT/$name (live or restored)"
                recentOrUnknown(dir, now, failures) -> retained += "$AI_EDIT/$name (recent or not fully readable)"
                else -> drop(dir, "$AI_EDIT/$name", deleted, failures)
            }
        }
        children(cache, KEPT, failures)?.forEach { dir ->
            val name = dir.name
            val label = "$KEPT/$name"
            var unreadable = false
            val owner = try { File(dir, OWNER_MARKER).takeIf { it.isFile && !isLink(it) }?.readText() }
            catch (e: Exception) { unreadable = true; failures += "$label/$OWNER_MARKER unreadable, folder retained: ${e.stackTraceToString()}"; null }
            when {
                unreadable -> retained += "$label (owner marker unreadable, see failures)"
                !dir.isDirectory -> retained += "$label (not a folder)"
                owner == null -> retained += "$label (legacy, no provable owner)"
                owner in keep.swapCallerSessions -> retained += "$label (live or restored)"
                recentOrUnknown(dir, now, failures) -> retained += "$label (recent or not fully readable)"
                else -> drop(dir, label, deleted, failures)
            }
        }
        if (keep.sweepAvatars) {
            val prefix = keep.peopleEpoch?.let { avatarPrefix(it) + "-" }
            children(cache, AVATARS, failures)?.forEach { file ->
                val label = "$AVATARS/${file.name}"
                if (prefix != null && file.name.startsWith(prefix)) retained += "$label (current epoch)"
                else drop(file, label, deleted, failures)
            }
        }
        return Report(deleted, retained, failures)
    }

    private fun drop(path: File, label: String, deleted: MutableList<String>, failures: MutableList<String>) {
        val before = failures.size
        deleteTree(path, label, failures)
        if (failures.size == before) deleted += label
    }

    private fun isLink(f: File) = Files.isSymbolicLink(f.toPath())

    /** Direct children of a named root, only when the root is a real folder directly under the cache. */
    private fun children(cache: File, root: String, failures: MutableList<String>): List<File>? {
        val dir = File(cache, root)
        if (isLink(dir) || !dir.isDirectory || dir.canonicalFile != File(cache, root)) return null
        val list = dir.listFiles()
        if (list == null) {
            failures += "$root: listFiles() returned null for ${dir.path}"
            return null
        }
        return list.filter { !isLink(it) }
    }

    /** True (retain) when anything inside is recent, or a subtree could not be enumerated (recorded in [failures]). */
    private fun recentOrUnknown(dir: File, now: Long, failures: MutableList<String>): Boolean = try {
        now - newest(dir) < MAX_AGE_MS
    } catch (e: Unenumerable) {
        failures += "${dir.name}: retained, ${e.message}"; true
    }

    private fun newest(dir: File): Long {
        var t = dir.lastModified()
        val list = dir.listFiles() ?: throw Unenumerable(dir.path)
        list.forEach { c ->
            t = maxOf(t, c.lastModified())
            if (c.isDirectory && !isLink(c)) t = maxOf(t, newest(c))
        }
        return t
    }

    private fun deleteTree(f: File, label: String, failures: MutableList<String>) {
        if (isLink(f)) {
            try { Files.delete(f.toPath()) }
            catch (e: Exception) { failures += "$label (${f.path}): ${e.stackTraceToString()}" }
            return
        }
        if (f.isDirectory) {
            val entries = f.listFiles()
            if (entries == null) {
                failures += "$label (${f.path}): listFiles() returned null"
                return
            }
            entries.forEach { deleteTree(it, label, failures) }
        }
        try { Files.delete(f.toPath()) }
        catch (e: Exception) { failures += "$label (${f.path}): ${e.stackTraceToString()}" }
    }

    private fun sha(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
