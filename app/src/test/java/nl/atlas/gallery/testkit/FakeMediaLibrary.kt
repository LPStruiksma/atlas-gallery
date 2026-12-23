package nl.atlas.gallery.testkit

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.UserHandle
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.time.Duration
import kotlin.concurrent.thread
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.StorageVolumeBuilder

/** One synthetic picture of a [FakeMediaLibrary]; its id is its place in the list, so a deleted one stays in it. */
data class FakePicture(val name: String, val folder: String, val takenAtMillis: Long, val color: Int = 0xFF2F7F86.toInt(),
    val deleted: Boolean = false)

/**
 * The real MainActivity in a JVM test: a MediaStore with synthetic pictures and full photo
 * access, so a journey that otherwise needs the emulator (an hour in CI) can be repeated in
 * seconds. Use it as the outer rule around `createAndroidComposeRule<MainActivity>()`.
 *
 * It answers only the calls the app makes for its catalogue and thumbnails; Robolectric draws no
 * system windows, so keyboard, bars and pixels still belong to the emulator journeys.
 */
class FakeMediaLibrary(private val pictures: List<FakePicture>) : ExternalResource() {
    private var clock: Thread? = null

    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        // Robolectric's native buffers must be set up from the test thread: first used from one of
        // the app's own threads, they abort the test process ("Class not found: java/nio/FloatBuffer").
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
        // As on the emulator: animations are off.
        for (scale in listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE,
            Settings.Global.WINDOW_ANIMATION_SCALE)) Settings.Global.putFloat(app.contentResolver, scale, 0f)
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.ACCESS_MEDIA_LOCATION)
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(
            StorageVolumeBuilder("primary", Environment.getExternalStorageDirectory(), "Internal storage",
                UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED).setIsPrimary(true).build())
        ContentProviderController.of(Provider(app, pictures)).create(ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
            name = Provider::class.java.name
            exported = true
            grantUriPermissions = true
        })
        // Robolectric's uptime stands still; on a phone two moments are never the same, and code
        // that compares a time has to survive that.
        clock = thread(isDaemon = true, name = "fake-uptime") {
            try {
                while (true) {
                    ShadowSystemClock.advanceBy(Duration.ofMillis(1))
                    Thread.sleep(1)
                }
            } catch (_: InterruptedException) {
                // The test has ended.
            }
        }
    }

    override fun after() {
        clock?.interrupt()
        clock?.join()
        clock = null
    }

    private class Provider(private val app: Application, private val pictures: List<FakePicture>) : ContentProvider() {
        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
            "get_version" -> Bundle().apply { putString(Intent_EXTRA_TEXT, "atlas-test:1") }
            "get_generation" -> Bundle().apply { putLong(Intent_EXTRA_INDEX, 1L) }
            else -> null
        }

        override fun query(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            if ("images" !in uri.pathSegments && "file" !in uri.pathSegments) return cursor
            // Changes since a generation: nothing ever changes here.
            if (selection.orEmpty().contains(MediaStore.MediaColumns.GENERATION_MODIFIED)) return cursor
            val only = uri.lastPathSegment?.toLongOrNull()
            pictures.forEachIndexed { index, picture ->
                val id = index + 1L
                if (picture.deleted || only != null && only != id) return@forEachIndexed
                cursor.addRow(columns.map { column -> value(column, id, picture) })
            }
            return cursor
        }

        private fun value(column: String, id: Long, picture: FakePicture): Any? = when (column) {
            MediaStore.MediaColumns._ID -> id
            MediaStore.MediaColumns.DISPLAY_NAME -> picture.name
            MediaStore.MediaColumns.RELATIVE_PATH -> picture.folder
            MediaStore.MediaColumns.SIZE -> 1_000L + id
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED -> picture.takenAtMillis / 1000L
            "datetaken" -> picture.takenAtMillis
            MediaStore.MediaColumns.VOLUME_NAME -> MediaStore.VOLUME_EXTERNAL_PRIMARY
            MediaStore.MediaColumns.WIDTH -> WIDTH
            MediaStore.MediaColumns.HEIGHT -> HEIGHT
            MediaStore.MediaColumns.ORIENTATION -> 0
            MediaStore.MediaColumns.GENERATION_MODIFIED, MediaStore.MediaColumns.GENERATION_ADDED -> 1L
            MediaStore.MediaColumns.IS_FAVORITE, MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.IS_PENDING -> 0
            MediaStore.MediaColumns.MIME_TYPE -> "image/png"
            else -> null
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = ContentUris.parseId(uri)
            val file = File(app.cacheDir, "fake-media-$id.png")
            synchronized(this) {
                if (!file.exists()) Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).run {
                    eraseColor(pictures[(id - 1).toInt()].color)
                    file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri) = "image/png"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }

    private companion object {
        const val WIDTH = 120
        const val HEIGHT = 90
        const val Intent_EXTRA_TEXT = "android.intent.extra.TEXT"
        const val Intent_EXTRA_INDEX = "android.intent.extra.INDEX"
    }
}
