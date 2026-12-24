package nl.atlas.gallery.testkit

import android.Manifest
import android.app.Application
import android.app.PendingIntent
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

/** One synthetic picture of a [FakeMediaLibrary], or with [isVideo] a video that nothing can play. */
data class FakePicture(val name: String, val folder: String, val takenAtMillis: Long, val color: Int = 0xFF2F7F86.toInt(),
    /** Has Android's own heart. */
    val favourite: Boolean = false,
    val isVideo: Boolean = false)

/**
 * The real MainActivity in a JVM test: a MediaStore with synthetic pictures and full photo
 * access, so a journey that otherwise needs the emulator (an hour in CI) can be repeated in
 * seconds. Use it as the outer rule around `createAndroidComposeRule<MainActivity>()`.
 *
 * It answers only the calls the app makes for its catalogue and thumbnails, and for a copy or move
 * (#1966); Robolectric draws no system windows, so keyboard, bars, Android's own questions and
 * pixels still belong to the emulator journeys.
 */
class FakeMediaLibrary(pictures: List<FakePicture>) : ExternalResource() {
    private val library = Library(pictures)
    private var clock: Thread? = null

    /** A photo taken while the app is open: MediaStore has one more row and says so. */
    fun add(picture: FakePicture) = changed(library.add(picture))

    /** Another app moved the item with this [id], renamed it or, with null, deleted it; the app hears of it with [notify]. */
    fun change(id: Long, notify: Boolean = true, to: (FakePicture) -> FakePicture?) {
        val row = library.change(id, to)
        if (notify) changed(row)
    }

    /** Every file MediaStore has now, by id. */
    val files: Map<Long, FakePicture> get() = library.rows.filter { !it.pending }.associate { it.id to it.picture }

    /** The items of each change Android was asked to allow, as ids, oldest first. */
    val asked: List<List<Long>> get() = library.asked

    private fun changed(row: Row) = RuntimeEnvironment.getApplication().contentResolver.notifyChange(row.uri, null)

    private data class Row(val id: Long, val picture: FakePicture, val generation: Long, val pending: Boolean = false) {
        val uri: Uri get() = ContentUris.withAppendedId(if (picture.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
    }

    /** Another app deletes the photo that was added last. */
    fun removeLastAdded() = change(library.rows.last().id) { null }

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
        @Volatile var rows: List<Row> = pictures.mapIndexed { index, picture -> Row(index + 1L, picture, 1L) }
            private set
        @Volatile var asked: List<List<Long>> = emptyList()
        private var lastId = pictures.size.toLong()

        @Synchronized fun add(picture: FakePicture, pending: Boolean = false): Row =
            Row(++lastId, picture, generation + 1, pending).also {
                rows = rows + it
                generation++
            }

        @Synchronized fun change(id: Long, to: (FakePicture) -> FakePicture?): Row {
            val row = rows.single { it.id == id }
            val now = to(row.picture)
            rows = if (now == null) rows - row
                else rows.map { if (it === row) Row(id, now, generation + 1) else it }
            generation++
            return row
        }

        @Synchronized fun setFavourite(ids: Set<Long>, on: Boolean) {
            rows = rows.map { row ->
                if (row.id in ids) row.copy(picture = row.picture.copy(favourite = on), generation = generation + 1) else row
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
            // MediaStore.createWriteRequest: the test itself is Android's question.
            "create_write_request" -> Bundle().apply {
                library.asked = library.asked + listOf(checkNotNull(extras?.getParcelable<android.content.ClipData>("clip_data"))
                    .let { items -> List(items.itemCount) { ContentUris.parseId(items.getItemAt(it).uri) } })
                putParcelable("result", PendingIntent.getActivity(app, 0, Intent(ASK), PendingIntent.FLAG_IMMUTABLE))
            }
            else -> null
        }

        override fun query(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            // Changes since a generation: only what was added or changed after it. Or the files of one folder.
            val since = if (selection.orEmpty().contains(MediaStore.MediaColumns.GENERATION_MODIFIED))
                selectionArgs.orEmpty().firstOrNull()?.toLongOrNull() ?: 0L else 0L
            val folder = if (selection == "${MediaStore.MediaColumns.RELATIVE_PATH} = ?") selectionArgs?.single() else null
            val only = uri.lastPathSegment?.toLongOrNull()
            for (row in library.rows) {
                if (!holds(uri, row) || only != null && only != row.id || row.pending && only == null ||
                    row.generation <= since || folder != null && folder != row.picture.folder) continue
                cursor.addRow(columns.map { column -> value(column, row) })
            }
            return cursor
        }

        private fun holds(uri: Uri, row: Row) = "file" in uri.pathSegments ||
            (if (row.picture.isVideo) "video" else "images") in uri.pathSegments

        private fun value(column: String, row: Row): Any? = when (column) {
            MediaStore.MediaColumns._ID -> row.id
            MediaStore.MediaColumns.DISPLAY_NAME -> row.picture.name
            MediaStore.MediaColumns.RELATIVE_PATH -> row.picture.folder
            MediaStore.MediaColumns.SIZE -> file(row).length()
            MediaStore.MediaColumns.DATA -> file(row).path
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED -> row.picture.takenAtMillis / 1000L
            "datetaken" -> row.picture.takenAtMillis
            MediaStore.MediaColumns.VOLUME_NAME -> MediaStore.VOLUME_EXTERNAL_PRIMARY
            MediaStore.MediaColumns.WIDTH -> WIDTH
            MediaStore.MediaColumns.HEIGHT -> HEIGHT
            MediaStore.MediaColumns.ORIENTATION -> 0
            MediaStore.MediaColumns.GENERATION_MODIFIED, MediaStore.MediaColumns.GENERATION_ADDED -> row.generation
            MediaStore.MediaColumns.IS_FAVORITE -> if (row.picture.favourite) 1 else 0
            MediaStore.MediaColumns.IS_TRASHED -> 0
            MediaStore.MediaColumns.IS_PENDING -> if (row.pending) 1 else 0
            MediaStore.MediaColumns.MIME_TYPE -> type(row)
            MediaStore.Files.FileColumns.MEDIA_TYPE -> if (row.picture.isVideo) MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                else MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
            else -> null
        }

        private fun row(uri: Uri) = ContentUris.parseId(uri).let { id -> library.rows.firstOrNull { it.id == id } }

        /**
         * A finished picture's file is made at its first use; a pending one waits for its copied bytes.
         * Every picture is one byte larger than the one before it, for the pages that sort by size.
         */
        private fun file(row: Row): File = synchronized(this) {
            File(app.cacheDir, "fake-media-${row.id}.png").also { file ->
                if (!file.exists() && !row.pending) Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).run {
                    eraseColor(row.picture.color)
                    val png = java.io.ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                    file.writeBytes(png.copyOf(maxOf(png.size, 1_000 + row.id.toInt())))
                }
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val row = row(uri) ?: throw java.io.FileNotFoundException("no row for $uri")
            return ParcelFileDescriptor.open(file(row), ParcelFileDescriptor.parseMode(mode))
        }

        private fun type(row: Row?) = if (row?.picture?.isVideo == true) "video/mp4" else "image/png"
        override fun getType(uri: Uri) = type(row(uri))

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val row = library.add(FakePicture(checkNotNull(values).getAsString(MediaStore.MediaColumns.DISPLAY_NAME),
                values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH), values.getAsLong("datetaken") ?: 0L,
                isVideo = "video" in uri.pathSegments), pending = true)
            return ContentUris.withAppendedId(uri, row.id)
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = change(uri) { null }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int =
            change(uri) { picture -> picture.copy(
                name = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: picture.name,
                folder = values?.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) ?: picture.folder) }

        private fun change(uri: Uri, to: (FakePicture) -> FakePicture?): Int {
            val row = row(uri) ?: return 0
            library.change(row.id, to)
            app.contentResolver.notifyChange(row.uri, null)
            return 1
        }
    }

    companion object {
        /** What Atlas starts for Android's own question; answer it with a RESULT_OK or RESULT_CANCELED. */
        const val ASK = "nl.atlas.gallery.testkit.ASK"
        private val libraries = AtomicInteger()
        private const val WIDTH = 120
        private const val HEIGHT = 90
        private const val Intent_EXTRA_TEXT = "android.intent.extra.TEXT"
        private const val Intent_EXTRA_INDEX = "android.intent.extra.INDEX"
    }
}
