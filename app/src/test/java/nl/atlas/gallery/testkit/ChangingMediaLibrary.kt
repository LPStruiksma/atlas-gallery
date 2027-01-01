package nl.atlas.gallery.testkit

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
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
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.io.FileNotFoundException
import java.time.Duration
import kotlin.concurrent.thread
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.StorageVolumeBuilder

/** One synthetic picture of a [ChangingMediaLibrary]; its [id] is its MediaStore row. */
data class ChangingPicture(val id: Long, val name: String, val folder: String, val takenAtMillis: Long,
    val favourite: Boolean = false, val generation: Long = 1L,
    /** What is on it, with its real [width] and [height]; one plain colour without. */
    val image: File? = null, val width: Int = 120, val height: Int = 90,
    /** False: its row is there and its file is not, as just after another app deleted it. */
    val readable: Boolean = true)

/**
 * The real MainActivity in a JVM test, over a library that can change while the app is open: a
 * MediaStore with synthetic pictures and full photo access. Use it as the outer rule around
 * `createAndroidComposeRule<MainActivity>()`; assign [pictures] and call `refresh()` on the
 * view model to publish a changed library at the moment the test wants, or let a photo [arrive] the
 * way the camera adds one: the app hears of it and reads only the change.
 *
 * It answers only the calls the app makes for its catalogue and thumbnails; Robolectric draws no
 * system windows, so consent dialogs, bars and pixels still belong to the emulator journeys.
 */
class ChangingMediaLibrary(start: List<ChangingPicture>) : ExternalResource() {
    /**
     * What a scan finds from now on. As Android does it, every change moves the library's
     * generation, also a removal, and a new or changed photo carries the new one.
     */
    @Volatile var pictures: List<ChangingPicture> = start
        set(value) {
            val now = generation + 1
            // Only a list that holds its photos is looked through. One that a test makes up while it is
            // read, to let a scan wait or to stand for a library that cannot be read, stays as it is.
            val known = if (field is RandomAccess) field.associateBy { it.id } else emptyMap()
            field = if (value !is RandomAccess) value else value.map { picture ->
                known[picture.id]?.takeIf {
                    it.generation >= picture.generation && it == picture.copy(generation = it.generation)
                } ?: picture.copy(generation = now)
            }
            // After the photos: a scan in between reads them again rather than never.
            generation = now
        }

    /** While true, whoever reads a picture waits: a slow phone, or a very large photo. */
    @Volatile var holdImages: Boolean = false

    @Volatile private var generation = 1L
    private var clock: Thread? = null

    fun arrive(picture: ChangingPicture) {
        pictures = listOf(picture) + pictures
        RuntimeEnvironment.getApplication().contentResolver.notifyChange(ContentUris.withAppendedId(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, picture.id), null, ContentResolver.NOTIFY_INSERT)
    }

    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        startPicturesAt("SMALL")
        // Robolectric's native buffers must be set up from the test thread: first used from one of
        // the app's own threads, they abort the test process ("Class not found: java/nio/FloatBuffer").
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
        // As in FakeMediaLibrary: AndroidX keeps the first Application of the process for every view model,
        // and with it the library and the lists that an earlier test class left in its files.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
            .apply { isAccessible = true }.set(null, null)
        // As on the emulator: animations are off.
        for (scale in listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE,
            Settings.Global.WINDOW_ANIMATION_SCALE)) Settings.Global.putFloat(app.contentResolver, scale, 0f)
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.ACCESS_MEDIA_LOCATION)
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(
            StorageVolumeBuilder("primary", Environment.getExternalStorageDirectory(), "Internal storage",
                UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED).setIsPrimary(true).build())
        ContentProviderController.of(Provider(app, { pictures }, { generation }) { holdImages }).create(ProviderInfo().apply {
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
        holdImages = false
        clock?.interrupt()
        clock?.join()
        clock = null
        stopReadingPlaces()
        awaitAppThreads()
        forgetOpenedFiles()
        // A read the app left open keeps this library reachable for the rest of the test run.
        pictures = emptyList()
    }

    /**
     * Closing the app cancels its background work, but a step that is running still ends. After
     * this rule Robolectric takes the application and its files away, and that step would fail in
     * the next test ("There were uncaught exceptions before the test started").
     */
    private fun awaitAppThreads() {
        val until = System.nanoTime() + 20_000_000_000L
        var quiet = 0
        while (quiet < 3) {
            val busy = Thread.getAllStackTraces().filter { (thread, stack) -> thread !== Thread.currentThread() &&
                stack.any { it.className.startsWith("nl.atlas.gallery.") } &&
                // The thread of an executor stays, and waits there for its next task.
                stack.none { it.className == "java.util.concurrent.ThreadPoolExecutor" && it.methodName == "getTask" } }
            if (busy.isNotEmpty() && System.nanoTime() > until) {
                System.err.println("Still busy 20 s after the test: " + busy.entries.joinToString("\n") { (thread, stack) ->
                    "${thread.name} ${thread.state}\n" + stack.joinToString("\n") { "    at $it" } })
                return
            }
            quiet = if (busy.isEmpty()) quiet + 1 else 0
            Thread.sleep(10)
        }
    }

    private class Provider(
        private val app: Application, private val pictures: () -> List<ChangingPicture>, private val generation: () -> Long,
        private val held: () -> Boolean
    ) : ContentProvider() {
        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
            "get_version" -> Bundle().apply { putString(Intent_EXTRA_TEXT, "atlas-test:1") }
            "get_generation" -> Bundle().apply { putLong(Intent_EXTRA_INDEX, generation()) }
            else -> null
        }

        override fun query(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            if ("images" !in uri.pathSegments && "file" !in uri.pathSegments) return cursor
            val since = if (MediaStore.MediaColumns.GENERATION_MODIFIED in selection.orEmpty())
                selectionArgs.orEmpty().first().toLong() else 0L
            val only = uri.lastPathSegment?.toLongOrNull()
            pictures().filter { (only == null || it.id == only) && it.generation > since }.forEach { picture ->
                cursor.addRow(columns.map { column -> value(column, picture) })
            }
            return cursor
        }

        private fun value(column: String, picture: ChangingPicture): Any? = when (column) {
            MediaStore.MediaColumns._ID -> picture.id
            MediaStore.MediaColumns.DISPLAY_NAME -> picture.name
            MediaStore.MediaColumns.RELATIVE_PATH -> picture.folder
            MediaStore.MediaColumns.SIZE -> 1_000L + picture.id
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED -> picture.takenAtMillis / 1000L
            "datetaken" -> picture.takenAtMillis
            MediaStore.MediaColumns.VOLUME_NAME -> MediaStore.VOLUME_EXTERNAL_PRIMARY
            MediaStore.MediaColumns.WIDTH -> picture.width
            MediaStore.MediaColumns.HEIGHT -> picture.height
            MediaStore.MediaColumns.ORIENTATION -> 0
            MediaStore.MediaColumns.GENERATION_MODIFIED, MediaStore.MediaColumns.GENERATION_ADDED -> picture.generation
            MediaStore.MediaColumns.IS_FAVORITE -> if (picture.favourite) 1 else 0
            MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.IS_PENDING -> 0
            MediaStore.MediaColumns.MIME_TYPE -> "image/png"
            else -> null
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val until = System.nanoTime() + 30_000_000_000L
            while (held() && System.nanoTime() < until) Thread.sleep(5)
            val id = ContentUris.parseId(uri)
            val picture = pictures().firstOrNull { it.id == id }
            if (picture?.readable == false) throw FileNotFoundException("synthetic: the file of $uri is gone")
            picture?.image?.let { return ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
            val file = File(app.cacheDir, "fake-media-$id.png")
            synchronized(this) {
                if (!file.exists()) Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).run {
                    eraseColor(0xFF2F7F86.toInt())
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
