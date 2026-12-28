package nl.atlas.gallery.featureorganization

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurepersistence.HiddenMedia
import java.io.File
import java.util.Locale

/**
 * #1853: the MediaStore side of Rename folder (API 30+). Every query here is
 * fresh; nothing is read from ATLAS's own catalogue, so a plan always reflects
 * the folder as Android sees it right now. Call off the main thread.
 */
@RequiresApi(30)
class MediaStoreFolderRenameStore(
    private val context: Context,
    /** True only with full photo and video access (not "selected photos only"). */
    private val fullAccess: () -> Boolean,
    /** HIDE-1 (#585) hidden keys ("volume/id"); null while unread, which counts as hidden. */
    private val hiddenKeys: () -> Set<String>?,
    /** #1854: Delete folder passes false; rows already in Trash then don't count against it. */
    private val trashedRowsExclude: Boolean = true
) : FolderRenameStore {
    private val resolver: ContentResolver get() = context.contentResolver

    private fun files(volume: String): Uri =
        MediaStore.Files.getContentUri(MediaStoreAlbumTransfer.concreteVolume(volume))

    /** Trashed and pending rows included: they are folder members ATLAS doesn't show. */
    private fun allRows(selection: String, args: Array<String>): Bundle = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
    }

    override fun scope(bucket: AlbumBucketKey): AlbumManageScope {
        var hidden = false
        resolver.query(files(bucket.volumeName), arrayOf(MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.IS_PENDING, MediaStore.Files.FileColumns.MEDIA_TYPE),
            allRows("${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(bucket.relativePath)), null
        )?.use { cursor ->
            while (cursor.moveToNext() && !hidden) {
                val type = cursor.getInt(2)
                if (cursor.getInt(0) != 0 && !trashedRowsExclude) continue
                hidden = cursor.getInt(0) != 0 || cursor.getInt(1) != 0 ||
                    (type != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE &&
                        type != MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
            }
        } ?: error("Folder scope query: provider returned null cursor")
        // A folder holding items hidden in ATLAS is never renamed: the result would
        // count (and the consent dialog would show) media the user chose to hide.
        if (!hidden) {
            val keys = hiddenKeys()
            hidden = keys == null || (keys.isNotEmpty() &&
                members(bucket).any { HiddenMedia.keyOf(it) in keys })
        }
        return AlbumManageScope(bucket, physical = bucket.relativePath.endsWith('/'),
            complete = fullAccess(), hasHiddenOrExcludedMembers = hidden,
            systemFolder = albumManageSystemFolder(bucket.relativePath))
    }

    override fun members(bucket: AlbumBucketKey): List<MediaRecord> {
        val out = ArrayList<MediaRecord>()
        resolver.query(files(bucket.volumeName), arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_TAKEN, MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.VOLUME_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)",
            arrayOf(bucket.relativePath, MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()), null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val video = cursor.getInt(5) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val volume = cursor.getString(6) ?: MediaStoreAlbumTransfer.concreteVolume(bucket.volumeName)
                val collection = if (video) MediaStore.Video.Media.getContentUri(volume)
                    else MediaStore.Images.Media.getContentUri(volume)
                out += MediaRecord(id, ContentUris.withAppendedId(collection, id).toString(),
                    cursor.getString(1) ?: "", cursor.getString(2) ?: "", cursor.getLong(3),
                    cursor.getLong(4), video, volumeName = volume)
            }
        } ?: error("Folder members query: provider returned null cursor")
        return out
    }

    override fun existingFolders(destination: AlbumBucketKey): Set<AlbumBucketKey> {
        val wanted = destination.relativePath.lowercase(Locale.ROOT)
        val found = HashSet<AlbumBucketKey>()
        val escaped = destination.relativePath.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        resolver.query(files(destination.volumeName), arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
            allRows("${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'", arrayOf(escaped)), null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0) ?: continue
                if (path.lowercase(Locale.ROOT) == wanted) found += AlbumBucketKey(destination.volumeName, path)
            }
        } ?: error("Destination folder query: provider returned null cursor")
        // A folder can exist on disk with nothing MediaStore lists (empty or other files).
        // FUSE matches names ignoring case, so this also finds "trips" for "Trips".
        val root = context.getSystemService(StorageManager::class.java)
            ?.getStorageVolume(files(destination.volumeName))?.directory
        if (root != null && File(root, destination.relativePath).exists()) found += destination
        return found
    }

    override fun namesIn(folder: AlbumBucketKey): Set<String> {
        val names = HashSet<String>()
        resolver.query(files(folder.volumeName), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            allRows("${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(folder.relativePath)), null
        )?.use { cursor ->
            while (cursor.moveToNext()) cursor.getString(0)?.let(names::add)
        } ?: error("Folder names query: provider returned null cursor")
        return names
    }

    override fun applyRelativePath(uri: String, relativePath: String): Int =
        resolver.update(Uri.parse(uri), ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
        }, null, null)

    override fun observe(uri: String): FolderRenameObservation? {
        val parsed = Uri.parse(uri)
        val row = resolver.query(parsed, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) to cursor.getString(1) else null
        } ?: return null
        val failure = try {
            val descriptor = resolver.openFileDescriptor(parsed, "r")
            if (descriptor == null) "openFileDescriptor returned null" else {
                descriptor.close()
                null
            }
        } catch (error: Exception) {
            "${error.javaClass.name}: ${error.message}"
        }
        return FolderRenameObservation(row.first, row.second, failure == null, failure)
    }
}
