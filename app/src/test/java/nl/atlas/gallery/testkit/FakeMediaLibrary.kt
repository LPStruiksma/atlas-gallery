package nl.atlas.gallery.testkit

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.app.PendingIntent
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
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
    val isVideo: Boolean = false,
    /** When it came onto this phone. */
    val addedAtMillis: Long = takenAtMillis,
    /** What MediaStore says the file takes; by default another size for each picture. */
    val sizeBytes: Long? = null,
    /** The file itself ([CameraFile]), asked for each time the app opens it; by default a PNG in [color]. */
    val file: (() -> ByteArray)? = null,
    /** What MediaStore says of its shape. */
    val width: Int = 120, val height: Int = 90)

/** What the app asked Android to do in Android's own dialog: MediaStore's method and exactly which photos. */
data class FakeChangeRequest(val method: String, val ids: List<Long>)

/**
 * #1439: the size Pictures opens at is the one chosen last. As the emulator's PicturesStopListener does,
 * tests start from seven columns unless they say otherwise: [stop] is a GalleryZoomStop, null a first start.
 */
internal fun startPicturesAt(stop: String?) {
    RuntimeEnvironment.getApplication().getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        .edit().apply { if (stop == null) remove("photos.zoom.v1") else putString("photos.zoom.v1", stop) }.commit()
}

/**
 * The real MainActivity in a JVM test: a MediaStore with synthetic pictures and full photo
 * access, so a journey that otherwise needs the emulator (an hour in CI) can be repeated in
 * seconds. Use it as the outer rule around `createAndroidComposeRule<MainActivity>()`.
 *
 * It answers only the calls the app makes for its catalogue and thumbnails, for a copy or move
 * (#1966) and for the trash and hearts; Robolectric draws no system windows, so keyboard, bars, Android's own questions and
 * pixels still belong to the emulator journeys.
 */
class FakeMediaLibrary(
    pictures: List<FakePicture>,
    /** The size Pictures was left at, as [startPicturesAt] says it; null is a first start. */
    private val startStop: String? = "SMALL"
) : ExternalResource() {
    private val library = Library(pictures)
    private var clock: Thread? = null

    /** The condition of every question the app asked so far. */
    val questions: List<String> get() = library.questions.toList()

    /** A photo taken while the app is open: MediaStore has one more row and says so. */
    fun add(picture: FakePicture) = tell(library.add(picture))

    /** Another app moved the item with this [id], renamed it or, with null, deleted it; the app hears of it with [notify]. */
    fun change(id: Long, notify: Boolean = true, to: (FakePicture) -> FakePicture?) {
        val row = library.rows.single { it.id == id }
        val now = to(row.picture)
        if (now == null) library.remove(id) else library.change(listOf(id)) { it.copy(picture = now) }
        if (notify) tell(row)
    }

    /** Another app deletes the photo that was added last. */
    fun removeLastAdded() = change(library.rows.last().id) { null }

    /** Another app deletes the photos with these [ids]; the others keep theirs. */
    fun delete(ids: Set<Long>) = library.rows.filter { it.id in ids }.forEach { library.remove(it.id); tell(it) }

    /** Android's own hearts on the pictures with these [ids] go on or off, as after its question or by another app. */
    fun setFavourite(ids: Set<Long>, on: Boolean) = changeAll(ids) { it.copy(picture = it.picture.copy(favourite = on)) }

    /** Another app took these photos out of the trash again, or put them in it. */
    fun trash(vararg ids: Long, trashed: Boolean = true) = changeAll(ids.toSet()) { it.copy(trashed = trashed) }

    /** Another app saved these photos with other pixels, under the same name. */
    fun edit(vararg ids: Long) = changeAll(ids.toSet()) { it.copy(edits = it.edits + 1) }

    /** Every file MediaStore has now outside the trash, by id. */
    val files: Map<Long, FakePicture> get() = library.rows.filter { !it.pending && !it.trashed }.associate { it.id to it.picture }

    /**
     * Every question the app gave Android, oldest first. Nobody presses its buttons: the photos only
     * change when the test does so itself ([allow]).
     */
    val requests: List<FakeChangeRequest> get() = library.requests.map { it.first }

    /** The items of each change Android was asked to allow for the app to make itself, as ids, oldest first. */
    val asked: List<List<Long>> get() = requests.filter { it.method == WRITE }.map { it.ids }

    /**
     * Android's part of the last question when the user allows it: the photos are favourites or in the
     * trash now, or gone for good. For a move Android only gives consent; the app then changes the rows itself.
     */
    fun allow() {
        val (request, values) = library.requests.last()
        if (request.method == DELETE) delete(request.ids.toSet())
        else if (values != null) changeAll(request.ids.toSet()) { it.with(values) }
    }

    /** The photos Android still has, those in the trash too. */
    val ids: List<Long> get() = library.rows.map { it.id }
    val trashed: List<Long> get() = library.rows.filter { it.trashed }.map { it.id }

    /**
     * #1648: whether Android lets the app change photos without its question, as set on Android's own
     * screen. Null: the app can't ask for it, as before its manifest names the permission.
     */
    fun mediaManagement(on: Boolean?) {
        val app = RuntimeEnvironment.getApplication()
        val packages = shadowOf(app.packageManager)
        val info = packages.getInternalMutablePackageInfo(app.packageName)
        val others = info.requestedPermissions.orEmpty().filter { it != Manifest.permission.MANAGE_MEDIA }
        info.requestedPermissions = (if (on == null) others else others + Manifest.permission.MANAGE_MEDIA).toTypedArray()
        val screen = ComponentName("com.android.settings", "com.android.settings.ManageMedia")
        packages.addActivityIfNotPresent(screen)
        packages.addIntentFilterForActivity(screen, IntentFilter(Settings.ACTION_REQUEST_MANAGE_MEDIA).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme("package")
        })
        androidAllowsChanges(on == true)
    }

    /** Android takes its time: every question about photos waits from now on, until [answer]. */
    fun holdAnswers() { library.held = CountDownLatch(1) }
    fun answer() { library.held?.countDown(); library.held = null }

    /** What Android lets the app read from now on, as after a visit to Settings; Android tells nobody. */
    fun access(images: Boolean, videos: Boolean, selected: Boolean) {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        for ((permission, on) in listOf(Manifest.permission.READ_MEDIA_IMAGES to images,
            Manifest.permission.READ_MEDIA_VIDEO to videos,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED to selected)) {
            if (on) app.grantPermissions(permission) else app.denyPermissions(permission)
        }
    }

    private fun changeAll(ids: Set<Long>, to: (Row) -> Row) = library.change(ids, to).forEach(::tell)

    /** One MediaStore row, with the provider generation it was added and last changed at. */
    private data class Row(val id: Long, val picture: FakePicture, val added: Long, val modified: Long = added,
        val pending: Boolean = false, val trashed: Boolean = false, val edits: Int = 0) {
        val uri: Uri get() = ContentUris.withAppendedId(if (picture.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

        fun with(values: ContentValues): Row = copy(
            picture = picture.copy(
                name = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: picture.name,
                folder = values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) ?: picture.folder,
                favourite = values.getAsInteger(MediaStore.MediaColumns.IS_FAVORITE)?.let { it != 0 } ?: picture.favourite),
            pending = values.getAsInteger(MediaStore.MediaColumns.IS_PENDING)?.let { it != 0 } ?: pending,
            trashed = values.getAsInteger(MediaStore.MediaColumns.IS_TRASHED)?.let { it != 0 } ?: trashed)
    }

    /** The rows, their ids 1, 2, 3… and the provider's own generation. */
    private class Library(pictures: List<FakePicture>) {
        /** Another library is another MediaStore: the app may not know its rows from the last test. */
        val version = "atlas-test:${libraries.incrementAndGet()}"
        val questions = CopyOnWriteArrayList<String>()
        @Volatile var held: CountDownLatch? = null
        @Volatile var generation = 1L
            private set
        @Volatile var rows: List<Row> = pictures.mapIndexed { index, picture -> Row(index + 1L, picture, 1L) }
            private set
        /** Each dialog, with what it changes; a move's dialog changes nothing itself. */
        val requests = CopyOnWriteArrayList<Pair<FakeChangeRequest, ContentValues?>>()
        private var lastId = pictures.size.toLong()

        @Synchronized fun add(picture: FakePicture, pending: Boolean = false): Row =
            Row(++lastId, picture, generation + 1, pending = pending).also {
                rows = rows + it
                generation++
            }

        @Synchronized fun remove(id: Long) {
            rows = rows.filter { it.id != id }
            generation++
        }

        /** As MediaStore: each changed row gets a new generation. The answer is the rows as they are now. */
        @Synchronized fun change(ids: Collection<Long>, to: (Row) -> Row): List<Row> {
            rows = rows.map { if (it.id in ids) to(it).copy(modified = generation + 1) else it }
            generation++
            return rows.filter { it.id in ids }
        }
    }

    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        // Robolectric allows every special access that is not named; a new phone allows none.
        androidAllowsChanges(false)
        startPicturesAt(startStop)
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
        answer()
        clock?.interrupt()
        clock?.join()
        clock = null
        stopReadingPlaces()
        // The activity is closed by now. What its page still posted must run (DrainMainLooperRule),
        // or later screenshots in this process wait for a frame that never comes.
        shadowOf(Looper.getMainLooper()).idle()
        awaitTheAppsWorkers()
        forgetOpenedFiles()
    }

    /**
     * Work of the closed app that still runs must end before Robolectric takes Android away from it.
     * Otherwise it fails, and the app's own crash recorder then ends the whole test process ("finished
     * with non-zero exit value 10") in the middle of whichever test comes next.
     */
    private fun awaitTheAppsWorkers() {
        fun working() = Thread.getAllStackTraces().filter { (thread, stack) ->
            thread.name.startsWith("DefaultDispatcher") && stack.any { it.className.startsWith("nl.atlas.gallery") } }
        val until = System.nanoTime() + 5_000_000_000L
        var quiet = 0
        while (quiet < 3) {
            val left = working()
            quiet = if (left.isEmpty()) quiet + 1 else 0
            if (System.nanoTime() > until) {
                println("the app still works after 5 s: " + left.map { (thread, stack) -> thread.name + stack.joinToString("\n  ", "\n  ") })
                return
            }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private class Provider(private val app: Application, private val library: Library) : ContentProvider() {
        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
            "get_version" -> Bundle().apply { putString(Intent_EXTRA_TEXT, library.version) }
            "get_generation" -> Bundle().apply { putLong(Intent_EXTRA_INDEX, library.generation) }
            // MediaStore's own questions: the test itself is who answers them.
            "create_trash_request", "create_favorite_request", WRITE, DELETE -> {
                val photos = checkNotNull(extras?.getParcelable("clip_data", ClipData::class.java)) { "$method without photos" }
                library.requests += FakeChangeRequest(method,
                    List(photos.itemCount) { ContentUris.parseId(photos.getItemAt(it).uri) }) to
                    extras.getParcelable("content_values", ContentValues::class.java)
                Bundle().apply {
                    putParcelable("result", PendingIntent.getActivity(app, library.requests.size, Intent(ASK),
                        PendingIntent.FLAG_IMMUTABLE))
                }
            }
            else -> null
        }

        override fun query(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): Cursor =
            rows(uri, projection, selection, selectionArgs, MediaStore.MATCH_EXCLUDE)

        /**
         * #1196: a batch reads its own rows before and after a change, those in the trash too; the Trash
         * page only those (#1648).
         */
        override fun query(uri: Uri, projection: Array<String>?, queryArgs: Bundle?, signal: CancellationSignal?): Cursor? {
            val trash = queryArgs?.getInt(MediaStore.QUERY_ARG_MATCH_TRASHED)
            return if (trash != MediaStore.MATCH_INCLUDE && trash != MediaStore.MATCH_ONLY)
                super.query(uri, projection, queryArgs, signal)
            else rows(uri, projection, queryArgs.getString(ContentResolver.QUERY_ARG_SQL_SELECTION),
                queryArgs.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS), trash)
        }

        private fun rows(uri: Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, trash: Int): Cursor {
            selection?.let { library.questions += it }
            library.held?.await()
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            // Changes since a generation: only what was added or changed after it. Or the files of one folder.
            val since = if (selection.orEmpty().contains(MediaStore.MediaColumns.GENERATION_MODIFIED))
                selectionArgs.orEmpty().firstOrNull()?.toLongOrNull() ?: 0L else 0L
            val folder = if (selection.orEmpty().startsWith("${MediaStore.MediaColumns.RELATIVE_PATH} ="))
                selectionArgs?.firstOrNull() else null
            val only = uri.lastPathSegment?.toLongOrNull()
            for (row in library.rows) {
                // As MediaStore: what is in the trash is not there unless it is asked for by name.
                if (!holds(uri, row) || only != null && only != row.id || row.pending && only == null ||
                    row.trashed && trash == MediaStore.MATCH_EXCLUDE || !row.trashed && trash == MediaStore.MATCH_ONLY ||
                    row.modified <= since || folder != null && folder != row.picture.folder) continue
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
            MediaStore.MediaColumns.SIZE -> (row.picture.sizeBytes
                ?: if (row.picture.file != null) 1_000L + row.id else file(row).length()) + row.edits
            MediaStore.MediaColumns.DATA -> file(row).path
            MediaStore.MediaColumns.DATE_ADDED -> row.picture.addedAtMillis / 1000L
            MediaStore.MediaColumns.DATE_MODIFIED -> row.picture.takenAtMillis / 1000L + row.edits
            "datetaken" -> row.picture.takenAtMillis
            MediaStore.MediaColumns.VOLUME_NAME -> MediaStore.VOLUME_EXTERNAL_PRIMARY
            MediaStore.MediaColumns.WIDTH -> row.picture.width
            MediaStore.MediaColumns.HEIGHT -> row.picture.height
            MediaStore.MediaColumns.ORIENTATION -> 0
            MediaStore.MediaColumns.GENERATION_ADDED -> row.added
            MediaStore.MediaColumns.GENERATION_MODIFIED -> row.modified
            MediaStore.MediaColumns.IS_FAVORITE -> if (row.picture.favourite) 1 else 0
            MediaStore.MediaColumns.IS_TRASHED -> if (row.trashed) 1 else 0
            MediaStore.MediaColumns.DATE_EXPIRES -> if (row.trashed) System.currentTimeMillis() / 1000L + 30 * 86_400L else null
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
                if (!file.exists() && !row.pending) Bitmap.createBitmap(row.picture.width, row.picture.height, Bitmap.Config.ARGB_8888).run {
                    eraseColor(row.picture.color)
                    val png = java.io.ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                    file.writeBytes(png.copyOf(maxOf(png.size, 1_000 + row.id.toInt())))
                }
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val row = row(uri) ?: throw java.io.FileNotFoundException("no row for $uri")
            // A file of its own for each reader: what one has open may not change under it.
            row.picture.file?.let { read ->
                val file = File.createTempFile("fake-media-${row.id}-", null, app.cacheDir)
                file.writeBytes(read())
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).also { file.delete() }
            }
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

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
            val row = row(uri) ?: return 0
            library.remove(row.id)
            tell(row)
            return 1
        }

        /** The app changes one photo it got consent for, or finishes one it made. */
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
            val row = row(uri) ?: return 0
            library.change(listOf(row.id)) { it.with(values ?: return@change it) }.forEach(::tell)
            return 1
        }
    }

    companion object {
        /** What Atlas starts for Android's own question; answer it with a RESULT_OK or RESULT_CANCELED. */
        const val ASK = "nl.atlas.gallery.testkit.ASK"
        /** MediaStore.createWriteRequest: consent for a change the app then makes itself. */
        private const val WRITE = "create_write_request"
        private const val DELETE = "create_delete_request"
        private val libraries = AtomicInteger()
        private const val Intent_EXTRA_TEXT = "android.intent.extra.TEXT"
        private const val Intent_EXTRA_INDEX = "android.intent.extra.INDEX"

        /** Whoever listens to MediaStore hears of this row. */
        private fun tell(row: Row) = RuntimeEnvironment.getApplication().contentResolver.notifyChange(row.uri, null)
    }
}

/**
 * #1648: what Android's switch for this app says. Robolectric allows everything a manifest names; on a
 * phone it is off until the user turns it on.
 */
internal fun androidAllowsChanges(on: Boolean) {
    val app = RuntimeEnvironment.getApplication()
    shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(
        checkNotNull(AppOpsManager.permissionToOp(Manifest.permission.MANAGE_MEDIA)), app.applicationInfo.uid,
        app.packageName, if (on) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED)
}
