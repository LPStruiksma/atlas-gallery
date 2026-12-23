package nl.atlas.gallery.featureorganization

import android.Manifest
import android.content.Context
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import java.io.File
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * MediaStore side of Samsung's Copy to album / Move to album (#568).
 *
 * Copy inserts a new pending row in the target folder, streams the original
 * bytes into it, checks the byte count, then publishes it; the original is
 * never opened for writing. A failed or cancelled copy deletes its own
 * half-written row. Move only changes RELATIVE_PATH (and DISPLAY_NAME on a
 * name clash) after Android's own write-consent dialog, so bytes never move
 * through ATLAS. Call everything off the main thread.
 */
object MediaStoreAlbumTransfer {
    /** MediaStore's "external" is the primary volume; inserts need a concrete name. */
    internal fun concreteVolume(volume: String): String =
        if (volume == MediaStore.VOLUME_EXTERNAL) MediaStore.VOLUME_EXTERNAL_PRIMARY else volume

    /** Display names already in the target folder that ATLAS can see. */
    fun takenNames(resolver: ContentResolver, target: AlbumTransferTarget): Set<String> {
        val names = HashSet<String>()
        val uri = MediaStore.Files.getContentUri(concreteVolume(target.volumeName))
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(target.relativePath), null
        )?.use { cursor ->
            while (cursor.moveToNext()) cursor.getString(0)?.let(names::add)
        }
        return names
    }

    private fun failedCopy(reason: String): AlbumCopyResult {
        Log.w("ATLAS_TRANSFER", reason)
        return AlbumCopyResult(false, failureReason = reason)
    }

    /** Copies one item; published only when a complete copy exists. */
    suspend fun copy(context: Context, step: AlbumTransferStep, target: AlbumTransferTarget): AlbumCopyResult {
        val resolver = context.contentResolver
        val source = step.source
        val date = albumCopyDatePlan(source)
        val sourceUri = Uri.parse(source.uri)
        val volume = concreteVolume(target.volumeName)
        val collection = if (source.isVideo) MediaStore.Video.Media.getContentUri(volume)
            else MediaStore.Images.Media.getContentUri(volume)
        val mime = resolver.getType(sourceUri)
            ?: if (source.isVideo) "video/mp4" else "image/jpeg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, step.targetName)
            put(MediaStore.MediaColumns.RELATIVE_PATH, target.relativePath)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            date.takenMillis?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val created = resolver.insert(collection, values)
            ?: return failedCopy("Copy insert: provider returned null")
        var published = false
        var locationUnavailable = false
        try {
            // A plain MediaStore stream can contain redacted EXIF. Only ask
            // for original bytes with the live runtime grant; a race with
            // permission revocation falls back to the ordinary readable URI.
            val locationGranted = context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val inputStream = if (!source.isVideo && locationGranted) {
                try {
                    resolver.openInputStream(MediaStore.setRequireOriginal(sourceUri))
                } catch (denial: SecurityException) {
                    Log.w("ATLAS_TRANSFER", "Original location access refused", denial)
                    locationUnavailable = true
                    resolver.openInputStream(sourceUri)
                }
            } else {
                locationUnavailable = !source.isVideo
                resolver.openInputStream(sourceUri)
            }
            if (inputStream == null) return failedCopy("Copy input: provider returned null stream")
            val copied = inputStream.use { input ->
                resolver.openOutputStream(created, "w")?.use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                    }
                    total
                } ?: return failedCopy("Copy output: provider returned null stream")
            }
            // A short read is a broken copy, not a smaller photo.
            if (copied <= 0L || (source.sizeBytes > 0L && copied != source.sizeBytes))
                return failedCopy("Copy bytes: copied=$copied expected=${source.sizeBytes}")
            // DATE_MODIFIED is indexed from the filesystem, not a writable
            // MediaStore metadata column. Set mtime on the newly owned pending
            // file after the last byte is closed, before publish triggers scan.
            // Do this even for DATE_TAKEN: a publish-time scan can replace
            // the supplied capture date with its own metadata fallback.
            // Use the provider's actual destination path, never a source path.
            date.modifiedMillis?.let { millis ->
                val path = resolver.query(created, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                val failure = albumCopyModifiedTimeFailure(path, millis) { destination, time ->
                    File(destination).setLastModified(time)
                }
                if (failure != null) return failedCopy(checkNotNull(failure.failureReason))
            }
            val publish = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                date.takenMillis?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
            }
            val updated = resolver.update(created, publish, null, null)
            published = updated == 1
            if (!published) return failedCopy("Copy publish: updated=$updated expected=1")
            return AlbumCopyResult(true, locationUnavailable)
        } finally {
            if (!published) withContext(NonCancellable) {
                runCatching { resolver.delete(created, null, null) }.onFailure { failure ->
                    Log.w("ATLAS_TRANSFER", "Copy cleanup failed", failure)
                }
            }
        }
    }

    /**
     * Moves one item after write consent. True only when MediaStore reports
     * the row in the target folder afterwards.
     */
    fun move(resolver: ContentResolver, step: AlbumTransferStep, target: AlbumTransferTarget): Boolean {
        val uri = Uri.parse(step.source.uri)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, target.relativePath)
            if (step.targetName != step.source.name)
                put(MediaStore.MediaColumns.DISPLAY_NAME, step.targetName)
        }
        val updated = resolver.update(uri, values, null, null)
        val landed = updated == 1 && resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
            null, null, null)?.use { it.moveToFirst() && it.getString(0) == target.relativePath } == true
        if (!landed) android.util.Log.i("ATLAS_TRANSFER", "move rows updated=$updated landed=false")
        return landed
    }
}
