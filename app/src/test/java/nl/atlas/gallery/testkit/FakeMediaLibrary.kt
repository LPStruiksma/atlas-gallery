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
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.UserHandle
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureplaces.SameSpotService
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.StorageVolumeBuilder

/** One synthetic picture of a [FakeMediaLibrary]. */
data class FakePicture(val name: String, val folder: String, val takenAtMillis: Long, val color: Int = 0xFF2F7F86.toInt(),
    /** Has Android's own heart. */
    val favourite: Boolean = false)

/**
 * The real MainActivity in a JVM test: a MediaStore with synthetic pictures and full photo
 * access, so a journey that otherwise needs the emulator (an hour in CI) can be repeated in
 * seconds. Use it as the outer rule around `createAndroidComposeRule<MainActivity>()`.
 *
 * It answers only the calls the app makes for its catalogue and thumbnails; Robolectric draws no
 * system windows, so keyboard, bars and pixels still belong to the emulator journeys.
 */
class FakeMediaLibrary(pictures: List<FakePicture>) : ExternalResource() {
    private val library = Library(pictures)
    private var clock: Thread? = null

    /** A photo taken while the app is open: MediaStore has one more row and says so. */
    fun add(picture: FakePicture) {
        library.add(picture)
        RuntimeEnvironment.getApplication().contentResolver.notifyChange(
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, library.rows.size.toLong()), null)
    }

    /** Another app deletes the photo that was added last. */
    fun removeLastAdded() {
        library.removeLastAdded()
        RuntimeEnvironment.getApplication().contentResolver.notifyChange(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null)
    }

    /** Android's own hearts on the pictures with these [ids] go on or off, as after its question or by another app. */
    fun setFavourite(ids: Set<Long>, on: Boolean) {
        library.setFavourite(ids, on)
        RuntimeEnvironment.getApplication().contentResolver.notifyChange(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null)
    }

    /** The rows, their ids 1, 2, 3… and the provider generation each was added or last changed at. */
    private class Library(pictures: List<FakePicture>) {
        /** Another library is another MediaStore: the app may not know its rows from the last test. */
        val version = "atlas-test:${libraries.incrementAndGet()}"
        @Volatile var generation = 1L
            private set
        @Volatile var rows: List<Pair<FakePicture, Long>> = pictures.map { it to 1L }
            private set

        fun add(picture: FakePicture) {
            rows = rows + (picture to generation + 1)
            generation++
        }

        fun removeLastAdded() {
            rows = rows.dropLast(1)
            generation++
        }

        fun setFavourite(ids: Set<Long>, on: Boolean) {
            rows = rows.mapIndexed { index, row ->
                if (index + 1L in ids) row.first.copy(favourite = on) to generation + 1 else row
            }
            generation++
        }
    }

    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        // AndroidX keeps the first Application of the process for every view model. Without this the
        // app starts from the library and the lists that an earlier test class left in its files.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
            .apply { isAccessible = true }.set(null, null)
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
        ContentProviderController.of(Provider(app, library)).create(ProviderInfo().apply {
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
        stopReadingPlaces()
        // The activity is closed by now. What its page still posted must run (DrainMainLooperRule),
        // or later screenshots in this process wait for a frame that never comes.
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * The app reads where every photo was taken, one by one, and goes on when its activity has closed.
     * For a long library that is still busy now; without an app it crashes, and the test process with it.
     */
    private fun stopReadingPlaces() {
        val places = SameSpotService.create(RuntimeEnvironment.getApplication())
        val reading = SameSpotService::class.java.getDeclaredField("fill").run {
            isAccessible = true
            get(places) as Job?
        }
        places.forget()
        runBlocking { reading?.join() }
    }

    private class Provider(private val app: Application, private val library: Library) : ContentProvider() {
        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
            "get_version" -> Bundle().apply { putString(Intent_EXTRA_TEXT, library.version) }
            "get_generation" -> Bundle().apply { putLong(Intent_EXTRA_INDEX, library.generation) }
            else -> null
        }

        override fun query(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            if ("images" !in uri.pathSegments && "file" !in uri.pathSegments) return cursor
            // Changes since a generation: only what was added or changed after it.
            val since = if (selection.orEmpty().contains(MediaStore.MediaColumns.GENERATION_MODIFIED))
                selectionArgs.orEmpty().firstOrNull()?.toLongOrNull() ?: 0L else 0L
            val only = uri.lastPathSegment?.toLongOrNull()
            library.rows.forEachIndexed { index, (picture, generation) ->
                val id = index + 1L
                if (only != null && only != id || generation <= since) return@forEachIndexed
                cursor.addRow(columns.map { column -> value(column, id, picture, generation) })
            }
            return cursor
        }

        private fun value(column: String, id: Long, picture: FakePicture, generation: Long): Any? = when (column) {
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
            MediaStore.MediaColumns.GENERATION_MODIFIED, MediaStore.MediaColumns.GENERATION_ADDED -> generation
            MediaStore.MediaColumns.IS_FAVORITE -> if (picture.favourite) 1 else 0
            MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.IS_PENDING -> 0
            MediaStore.MediaColumns.MIME_TYPE -> "image/png"
            else -> null
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = ContentUris.parseId(uri)
            val file = File(app.cacheDir, "fake-media-$id.png")
            synchronized(this) {
                if (!file.exists()) Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).run {
                    eraseColor(library.rows[(id - 1).toInt()].first.color)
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
        val libraries = AtomicInteger()
        const val WIDTH = 120
        const val HEIGHT = 90
        const val Intent_EXTRA_TEXT = "android.intent.extra.TEXT"
        const val Intent_EXTRA_INDEX = "android.intent.extra.INDEX"
    }
}
