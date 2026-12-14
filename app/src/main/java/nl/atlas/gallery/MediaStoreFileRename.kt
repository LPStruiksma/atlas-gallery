package nl.atlas.gallery

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.util.Locale

/** Exact MediaStore row rename. It never writes media bytes, path or MIME. */
internal sealed class FileRenameOutcome {
    data class Confirmed(val source: MediaRecord, val actualName: String) : FileRenameOutcome()
    data class Consent(val sender: IntentSender) : FileRenameOutcome()
    data class Refused(val reason: String, val error: Throwable? = null) : FileRenameOutcome()
}

internal object MediaStoreFileRename {
    private data class Row(val name: String, val path: String, val size: Long, val mime: String?)
    private fun read(context: Context, uri: Uri): Row? =
        context.contentResolver.query(uri, arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else Row(
                cursor.getString(0) ?: return@use null,
                cursor.getString(1) ?: return@use null,
                cursor.getLong(2),
                cursor.getString(3))
        }

    private fun collision(context: Context, source: MediaRecord, target: String): Boolean {
        val volume = if (source.volumeName == MediaStore.VOLUME_EXTERNAL)
            MediaStore.VOLUME_EXTERNAL_PRIMARY else source.volumeName
        val collection = MediaStore.Files.getContentUri(volume)
        return context.contentResolver.query(collection, arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(source.relativePath), null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getLong(idIndex) != source.id &&
                        cursor.getString(nameIndex)?.lowercase(Locale.ROOT) ==
                        target.lowercase(Locale.ROOT)) found = true
                }
                found
            } ?: true // Unknown inventory never authorizes overwrite.
    }

    private fun recheck(context: Context, source: MediaRecord, target: String): FileRenameOutcome.Refused? {
        val uri = Uri.parse(source.uri)
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) {
            return FileRenameOutcome.Refused("Not a MediaStore file")
        }
        val row = read(context, uri) ?: return FileRenameOutcome.Refused("The selected file is no longer readable")
        if (row.name != source.name || row.path != source.relativePath || row.size != source.sizeBytes) {
            return FileRenameOutcome.Refused("The selected file changed; reopen Details")
        }
        val decision = planFileNameRename(row.name, fileRenameStem(target), emptySet())
        if (decision !is FileNameRenameDecision.Ready || decision.targetName != target) {
            return FileRenameOutcome.Refused("The proposed name is no longer valid")
        }
        if (collision(context, source, target)) {
            return FileRenameOutcome.Refused("A file with that name already exists in this folder")
        }
        return null
    }

    private fun needsConsent(context: Context, source: MediaRecord): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val own = try {
            context.contentResolver.query(Uri.parse(source.uri),
                arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)
                ?.use { cursor -> cursor.moveToFirst() && cursor.getString(0) == context.packageName } == true
        } catch (failure: RuntimeException) {
            // Without proof of ownership require Android consent; keep the provider's reason.
            android.util.Log.w("AtlasFileRename",
                "Ownership query failed for ${source.uri}; requesting Android consent", failure)
            false
        }
        return !own
    }

    /** Called before OS consent. A same-app file may be applied directly. */
    fun prepare(context: Context, source: MediaRecord, target: String): FileRenameOutcome {
        return try {
            recheck(context, source, target)?.let { return it }
            if (Build.VERSION.SDK_INT >= 30 && needsConsent(context, source)) {
                val request = MediaStore.createWriteRequest(context.contentResolver,
                    listOf(Uri.parse(source.uri)))
                FileRenameOutcome.Consent(request.intentSender)
            } else apply(context, source, target)
        } catch (failure: Exception) {
            FileRenameOutcome.Refused("Rename preparation failed: ${failure.javaClass.simpleName}: ${failure.message}", failure)
        }
    }

    /** Requeries immediately before and after the sole DISPLAY_NAME update. */
    fun apply(context: Context, source: MediaRecord, target: String): FileRenameOutcome {
        return try {
            recheck(context, source, target)?.let { return it }
            val uri = Uri.parse(source.uri)
            val before = read(context, uri)
                ?: return FileRenameOutcome.Refused("The selected file disappeared")
            val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, target) }
            val count = try {
                context.contentResolver.update(uri, values, null, null)
            } catch (recoverable: RecoverableSecurityException) {
                if (Build.VERSION.SDK_INT == 29) {
                    return FileRenameOutcome.Consent(recoverable.userAction.actionIntent.intentSender)
                }
                throw recoverable
            }
            val after = read(context, uri)
            if (after?.name == target && after.path == before.path &&
                after.size == before.size && after.mime == before.mime) {
                FileRenameOutcome.Confirmed(source, target)
            } else FileRenameOutcome.Refused(
                "Provider did not verify rename (write count=$count); refresh before retrying")
        } catch (failure: Exception) {
            FileRenameOutcome.Refused("Rename failed: ${failure.javaClass.simpleName}: ${failure.message}", failure)
        }
    }
}
