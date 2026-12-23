package nl.atlas.gallery.testkit

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.FileNotFoundException
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ContentProviderController

/** One synthetic video beside the pictures of a [FakeMediaLibrary]: a catalogue row without footage. */
data class FakeVideo(val id: Long, val name: String, val folder: String, val takenAtMillis: Long, val millis: Long,
    val addedAtMillis: Long = takenAtMillis, val sizeBytes: Long = 1_000_000L + id,
    /** What the camera recorded at; null when MediaStore does not know. */
    val captureFps: Int? = null)

/**
 * Adds [videos] to the [FakeMediaLibrary] around it, which holds pictures only. The player gets
 * their address and start position as on a phone; opening the footage itself fails. Without
 * videos it is not there at all: the library changes and asks as if it stood alone.
 */
class FakeVideos(private val videos: List<FakeVideo>) : ExternalResource() {
    override fun before() {
        if (videos.isEmpty()) return
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        val pictures = checkNotNull(resolver.acquireContentProviderClient(MediaStore.AUTHORITY)?.localContentProvider) {
            "no FakeMediaLibrary around these videos"
        }
        ContentProviderController.of(Provider(pictures, videos)).create(ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
            name = Provider::class.java.name
            exported = true
            grantUriPermissions = true
        })
    }

    private class Provider(private val pictures: ContentProvider, private val videos: List<FakeVideo>) : ContentProvider() {
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = pictures.call(method, arg, extras)

        override fun query(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
            if ("video" !in uri.pathSegments) return pictures.query(uri, projection, selection, selectionArgs, sortOrder)
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            // Changes since a generation: nothing ever changes here.
            if (selection.orEmpty().contains(MediaStore.MediaColumns.GENERATION_MODIFIED)) return cursor
            val only = uri.lastPathSegment?.toLongOrNull()
            for (video in videos) if (only == null || only == video.id)
                cursor.addRow(columns.map { value(it, video) })
            return cursor
        }

        private fun value(column: String, video: FakeVideo): Any? = when (column) {
            MediaStore.MediaColumns._ID -> video.id
            MediaStore.MediaColumns.DISPLAY_NAME -> video.name
            MediaStore.MediaColumns.RELATIVE_PATH -> video.folder
            MediaStore.MediaColumns.SIZE -> video.sizeBytes
            MediaStore.MediaColumns.DATE_MODIFIED -> video.takenAtMillis / 1000L
            MediaStore.MediaColumns.DATE_ADDED -> video.addedAtMillis / 1000L
            MediaStore.MediaColumns.CAPTURE_FRAMERATE -> video.captureFps
            "datetaken" -> video.takenAtMillis
            MediaStore.MediaColumns.DURATION -> video.millis
            MediaStore.MediaColumns.VOLUME_NAME -> MediaStore.VOLUME_EXTERNAL_PRIMARY
            MediaStore.MediaColumns.WIDTH -> 1920
            MediaStore.MediaColumns.HEIGHT -> 1080
            MediaStore.MediaColumns.ORIENTATION -> 0
            MediaStore.MediaColumns.GENERATION_MODIFIED, MediaStore.MediaColumns.GENERATION_ADDED -> 1L
            MediaStore.MediaColumns.IS_FAVORITE, MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.IS_PENDING -> 0
            MediaStore.MediaColumns.MIME_TYPE -> "video/mp4"
            else -> null
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? =
            if ("video" in uri.pathSegments) throw FileNotFoundException("no footage for $uri")
            else pictures.openFile(uri, mode)

        override fun getType(uri: Uri): String? = if ("video" in uri.pathSegments) "video/mp4" else pictures.getType(uri)
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }
}
