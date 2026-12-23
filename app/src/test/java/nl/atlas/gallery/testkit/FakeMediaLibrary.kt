package nl.atlas.gallery.testkit

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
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
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.StorageVolumeBuilder

/** One synthetic picture of a [FakeMediaLibrary]. */
data class FakePicture(val name: String, val folder: String, val takenAtMillis: Long, val color: Int = 0xFF2F7F86.toInt())

/** What the app asked Android to do in Android's own dialog: MediaStore's method and exactly which photos. */
data class FakeChangeRequest(val method: String, val ids: List<Long>)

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

    /**
     * The trash and favourite dialogs the app opened, oldest first. Nobody presses their buttons:
     * the photos only change when the test does so itself.
     */
    val requests: List<FakeChangeRequest> get() = library.requests

    /** The rows, their ids 1, 2, 3… and the provider generation each was added at. */
    private class Library(pictures: List<FakePicture>) {
        /** Another library is another MediaStore: the app may not know its rows from the last test. */
        val version = "atlas-test:${libraries.incrementAndGet()}"
        @Volatile var generation = 1L
            private set
        @Volatile var rows: List<Pair<FakePicture, Long>> = pictures.map { it to 1L }
            private set
        val requests = CopyOnWriteArrayList<FakeChangeRequest>()

        fun add(picture: FakePicture) {
            rows = rows + (picture to generation + 1)
            generation++
        }
    }

    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        forgetTheLastTestsApplication()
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

    /**
     * AndroidX makes view models with one factory per process, which keeps the application of the
     * first test. Every later test's page would read that test's databases and settings.
     */
    private fun forgetTheLastTestsApplication() {
        val factory = ViewModelProvider.AndroidViewModelFactory::class.java
        factory.declaredFields.single { Modifier.isStatic(it.modifiers) && it.type == factory }
            .apply { isAccessible = true }.set(null, null)
    }

    override fun after() {
        clock?.interrupt()
        clock?.join()
        clock = null
        // The activity is closed by now. What its page still posted must run (DrainMainLooperRule),
        // or later screenshots in this process wait for a frame that never comes.
        shadowOf(Looper.getMainLooper()).idle()
    }

    private class Provider(private val app: Application, private val library: Library) : ContentProvider() {
        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
            "get_version" -> Bundle().apply { putString(Intent_EXTRA_TEXT, library.version) }
            "get_generation" -> Bundle().apply { putLong(Intent_EXTRA_INDEX, library.generation) }
            "create_trash_request", "create_favorite_request" -> {
                val photos = checkNotNull(extras?.getParcelable("clip_data", ClipData::class.java)) { "$method without photos" }
                library.requests += FakeChangeRequest(method,
                    List(photos.itemCount) { ContentUris.parseId(photos.getItemAt(it).uri) })
                Bundle().apply {
                    putParcelable("result", PendingIntent.getActivity(app, library.requests.size,
                        Intent("nl.atlas.test.DIALOG"), PendingIntent.FLAG_IMMUTABLE))
                }
            }
            else -> null
        }

        override fun query(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            if ("images" !in uri.pathSegments && "file" !in uri.pathSegments) return cursor
            // Changes since a generation: only what was added after it.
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
