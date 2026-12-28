package nl.atlas.gallery.featurecreate

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Instrumented-test seams only: a fixed free-space reading and a pause after the pending
 * row exists, so emulator tests can show the low-space and cancelled states for real.
 */
object CreateTestHooks {
    @Volatile var freeBytesOverride: Long? = null
    @Volatile var holdAfterInsertMillis: Long = 0L
}

/** Not enough room on the volume: carries the real numbers for the message line. */
class CreateNotEnoughSpaceException(val freeBytes: Long, val neededBytes: Long) :
    IllegalStateException("Not enough space: $freeBytes bytes free, $neededBytes bytes needed")

/** "Not saved: 3 MB free, 9 MB needed." Rounded up so "0 MB needed" never appears. */
fun notEnoughSpaceMessage(free: Long, needed: Long): String {
    fun mb(b: Long) = ((b + (1 shl 20) - 1) shr 20).coerceAtLeast(if (b > 0) 1 else 0)
    return "Not saved: ${free shr 20} MB free, ${mb(needed)} MB needed."
}

/**
 * CREATE-1 (#1596): writes a new image beside the newest source photo. Never opens a
 * source for writing. The row is inserted pending (IS_PENDING=1) and journaled before
 * any byte is written; cancel, failure or a later start after process death deletes
 * it, so no partial file or ghost tile is ever published.
 */
class CreateSaver(private val context: Context) {
    private val resolver = context.contentResolver
    private val journal = context.getSharedPreferences("atlas_create_pending", Context.MODE_PRIVATE)

    data class Target(val volume: String, val relativePath: String)

    /** The newest source decides the folder; the same folder as the photos the user picked. */
    fun targetFor(sources: List<MediaRecord>): Target {
        val newest = sources.maxByOrNull { it.takenAtMillis } ?: error("No source photos")
        val path = newest.relativePath.ifBlank { Environment.DIRECTORY_PICTURES + "/" }
        return Target(newest.volumeName.ifBlank { MediaStore.VOLUME_EXTERNAL_PRIMARY }, path)
    }

    /** Free bytes on [volume], or null when Android does not say (then the write itself decides). */
    fun freeBytes(volume: String): Long? = runCatching {
        val dir: File? = if (Build.VERSION.SDK_INT >= 30) {
            context.getSystemService(StorageManager::class.java)
                ?.getStorageVolume(MediaStore.Images.Media.getContentUri(volume))?.directory
        } else if (volume == MediaStore.VOLUME_EXTERNAL_PRIMARY || volume == MediaStore.VOLUME_EXTERNAL) {
            @Suppress("DEPRECATION") Environment.getExternalStorageDirectory()
        } else null
        dir?.let { StatFs(it.path).availableBytes }
    }.getOrNull()

    suspend fun save(bytes: ByteArray, kind: CreateKind, sources: List<MediaRecord>,
                     now: Long = System.currentTimeMillis()): Uri = withContext(Dispatchers.IO) {
        recoverInterrupted()
        val target = targetFor(sources)
        // Keep 8 MB of headroom so the save never fills the phone to the last byte.
        val needed = bytes.size.toLong() + (8L shl 20)
        val free = CreateTestHooks.freeBytesOverride ?: freeBytes(target.volume)
        if (free != null && free < needed) throw CreateNotEnoughSpaceException(free, needed)
        val ext = if (kind == CreateKind.GIF) "gif" else "jpg"
        val mime = if (kind == CreateKind.GIF) "image/gif" else "image/jpeg"
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date(now))
        val base = (if (kind == CreateKind.GIF) "GIF_" else "Collage_") + stamp
        val name = uniqueName(target, base, ext)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.RELATIVE_PATH, target.relativePath)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.DATE_TAKEN, now)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val inserted = resolver.insert(MediaStore.Images.Media.getContentUri(target.volume), values)
            ?: error("MediaStore refused the new ${if (kind == CreateKind.GIF) "GIF" else "collage"} in ${target.relativePath}")
        journal.edit().putString(inserted.toString(), name).commit()
        try {
            if (CreateTestHooks.holdAfterInsertMillis > 0) kotlinx.coroutines.delay(CreateTestHooks.holdAfterInsertMillis)
            resolver.openOutputStream(inserted, "w")?.use { it.write(bytes) }
                ?: error("Cannot open the new file for writing: $inserted")
            val publish = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            check(resolver.update(inserted, publish, null, null) == 1) { "MediaStore did not publish $inserted" }
            journal.edit().remove(inserted.toString()).commit()
            inserted
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                runCatching { resolver.delete(inserted, null, null) }
                journal.edit().remove(inserted.toString()).commit()
            }
            if (failure is CancellationException) throw failure
            // A full disk during the write is still "not enough space", with the real numbers.
            val after = freeBytes(target.volume)
            if (after != null && after < needed && failure is java.io.IOException)
                throw CreateNotEnoughSpaceException(after, needed).apply { initCause(failure) }
            throw failure
        }
    }

    /** Delete any pending row a killed process left behind. Our rows only, by journaled URI. */
    fun recoverInterrupted() {
        for (key in journal.all.keys.toList()) {
            runCatching { resolver.delete(Uri.parse(key), null, null) }
            journal.edit().remove(key).commit()
        }
    }

    private fun uniqueName(target: Target, base: String, ext: String): String {
        val taken = HashSet<String>()
        runCatching {
            resolver.query(MediaStore.setIncludePending(MediaStore.Images.Media.getContentUri(target.volume)),
                arrayOf(MediaStore.Images.Media.DISPLAY_NAME),
                MediaStore.Images.Media.RELATIVE_PATH + " = ? AND " + MediaStore.Images.Media.DISPLAY_NAME + " LIKE ?",
                arrayOf(target.relativePath, "$base%"), null)?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let(taken::add)
            }
        }
        var name = "$base.$ext"
        var n = 2
        while (name in taken) name = "${base}_${n++}.$ext"
        return name
    }
}
