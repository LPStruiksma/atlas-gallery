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
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import nl.atlas.gallery.GALLERY_INVENTORY_CACHE_FILE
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
    fun add(picture: FakePicture) = library.add(picture)

    /**
     * The trash, favourite and move dialogs the app opened, oldest first. Nobody presses their
     * buttons: the photos only change when the test does so itself ([allow]).
     */
    val requests: List<FakeChangeRequest> get() = library.requests.map { it.first }

    /**
     * Android's part of the last dialog when the user allows it: the photos are favourites or in the
     * trash now, or gone for good. For a move Android only gives consent; the app then changes the
     * rows itself.
     */
    fun allow() {
        val (request, values) = library.requests.last()
        if (request.method == "create_delete_request") library.remove(request.ids)
        else library.change(request.ids) { it.with(values ?: return@change it) }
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
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(
            checkNotNull(AppOpsManager.permissionToOp(Manifest.permission.MANAGE_MEDIA)), app.applicationInfo.uid,
            app.packageName, if (on == true) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED)
    }

    /** Android's own hearts on the pictures with these [ids] go on or off, as after its question or by another app. */
    fun setFavourite(ids: Set<Long>, on: Boolean) = library.change(ids.toList()) { it.copy(favourite = on) }

    /** Another app took these photos out of the trash again, or put them in it. */
    fun trash(vararg ids: Long, trashed: Boolean = true) = library.change(ids.toList()) { it.copy(trashed = trashed) }

    /** Another app saved these photos with other pixels, under the same name. */
    fun edit(vararg ids: Long) = library.change(ids.toList()) { it.copy(edits = it.edits + 1) }

    /** What Android lets the app read from now on, as after a visit to Settings; Android tells nobody. */
    fun access(images: Boolean, videos: Boolean, selected: Boolean) {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        for ((permission, on) in listOf(Manifest.permission.READ_MEDIA_IMAGES to images,
            Manifest.permission.READ_MEDIA_VIDEO to videos,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED to selected)) {
            if (on) app.grantPermissions(permission) else app.denyPermissions(permission)
        }
    }

    /** One MediaStore row: the picture as it was added, and what happened to it since. */
    private data class Row(
        val id: Long, val picture: FakePicture, val added: Long, val modified: Long = added,
        val folder: String = picture.folder, val name: String = picture.name,
        val favourite: Boolean = picture.favourite, val trashed: Boolean = false, val edits: Int = 0
    ) {
        fun with(values: ContentValues): Row = copy(
            folder = values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) ?: folder,
            name = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: name,
            favourite = values.getAsInteger(MediaStore.MediaColumns.IS_FAVORITE)?.let { it != 0 } ?: favourite,
            trashed = values.getAsInteger(MediaStore.MediaColumns.IS_TRASHED)?.let { it != 0 } ?: trashed)
    }

    /** The rows, their ids 1, 2, 3… and the provider generation each was added and last changed at. */
    private class Library(pictures: List<FakePicture>) {
        /** Another library is another MediaStore: the app may not know its rows from the last test. */
        val version = "atlas-test:${libraries.incrementAndGet()}"
        @Volatile var generation = 1L
            private set
        @Volatile var rows: List<Row> = pictures.mapIndexed { index, picture -> Row(index + 1L, picture, 1L) }
            private set
        /** Each dialog, with what it changes; a move's dialog changes nothing itself. */
        val requests = CopyOnWriteArrayList<Pair<FakeChangeRequest, ContentValues?>>()

        @Synchronized fun add(picture: FakePicture) {
            val row = Row((rows.maxOfOrNull { it.id } ?: 0L) + 1L, picture, generation + 1)
            rows = rows + row
            generation++
            tell(row.id)
        }

        /** As MediaStore: each changed row gets a new generation, and whoever listens hears of it. */
        @Synchronized fun change(ids: List<Long>, to: (Row) -> Row): Int {
            rows = rows.map { if (it.id in ids) to(it).copy(modified = generation + 1) else it }
            generation++
            ids.forEach(::tell)
            return ids.size
        }

        @Synchronized fun remove(ids: List<Long>) {
            rows = rows.filter { it.id !in ids }
            generation++
            ids.forEach(::tell)
        }

        private fun tell(id: Long) = RuntimeEnvironment.getApplication().contentResolver.notifyChange(
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), null)
    }

    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        forgetTheLastTestsApplication()
        // Robolectric allows every special access that is not named; a new phone allows none.
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(
            checkNotNull(AppOpsManager.permissionToOp(Manifest.permission.MANAGE_MEDIA)), app.applicationInfo.uid,
            app.packageName, AppOpsManager.MODE_ERRORED)
        // Robolectric's native buffers must be set up from the test thread: first used from one of
        // the app's own threads, they abort the test process ("Class not found: java/nio/FloatBuffer").
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
        // AndroidX gives every view model in this process the first test's Application, and with it
        // that test's files. A phone opens on its own last library, never on another MediaStore's.
        val kept = ViewModelProvider.AndroidViewModelFactory.getInstance(app).create(Keeper::class.java)
        File(kept.getApplication<Application>().noBackupFilesDir, GALLERY_INVENTORY_CACHE_FILE).delete()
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
        awaitTheAppsWorkers()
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

    /** Shows which Application the app's view models get. */
    class Keeper(app: Application) : AndroidViewModel(app)

    private class Provider(private val app: Application, private val library: Library) : ContentProvider() {
        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
            "get_version" -> Bundle().apply { putString(Intent_EXTRA_TEXT, library.version) }
            "get_generation" -> Bundle().apply { putLong(Intent_EXTRA_INDEX, library.generation) }
            "create_trash_request", "create_favorite_request", "create_write_request", "create_delete_request" -> {
                val photos = checkNotNull(extras?.getParcelable("clip_data", ClipData::class.java)) { "$method without photos" }
                library.requests += FakeChangeRequest(method,
                    List(photos.itemCount) { ContentUris.parseId(photos.getItemAt(it).uri) }) to
                    extras.getParcelable("content_values", ContentValues::class.java)
                Bundle().apply {
                    putParcelable("result", PendingIntent.getActivity(app, library.requests.size,
                        Intent("nl.atlas.test.DIALOG"), PendingIntent.FLAG_IMMUTABLE))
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
            val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(columns)
            if ("images" !in uri.pathSegments && "file" !in uri.pathSegments) return cursor
            // Changes since a generation: only what was added or changed after it.
            val since = if (selection.orEmpty().contains(MediaStore.MediaColumns.GENERATION_MODIFIED))
                selectionArgs.orEmpty().firstOrNull()?.toLongOrNull() ?: 0L else 0L
            val folder = if (selection.orEmpty().startsWith(MediaStore.MediaColumns.RELATIVE_PATH + " ="))
                selectionArgs.orEmpty().firstOrNull() else null
            val only = uri.lastPathSegment?.toLongOrNull()
            for (row in library.rows) {
                // As MediaStore: what is in the trash is not there unless it is asked for by name.
                if (only != null && only != row.id || row.modified <= since ||
                    row.trashed && trash == MediaStore.MATCH_EXCLUDE || !row.trashed && trash == MediaStore.MATCH_ONLY ||
                    folder != null && folder != row.folder) continue
                cursor.addRow(columns.map { column -> value(column, row) })
            }
            return cursor
        }

        private fun value(column: String, row: Row): Any? = when (column) {
            MediaStore.MediaColumns._ID -> row.id
            MediaStore.MediaColumns.DISPLAY_NAME -> row.name
            MediaStore.MediaColumns.RELATIVE_PATH -> row.folder
            MediaStore.MediaColumns.SIZE -> 1_000L + row.id + row.edits
            MediaStore.MediaColumns.DATE_ADDED -> row.picture.takenAtMillis / 1000L
            MediaStore.MediaColumns.DATE_MODIFIED -> row.picture.takenAtMillis / 1000L + row.edits
            "datetaken" -> row.picture.takenAtMillis
            MediaStore.MediaColumns.VOLUME_NAME -> MediaStore.VOLUME_EXTERNAL_PRIMARY
            MediaStore.MediaColumns.WIDTH -> WIDTH
            MediaStore.MediaColumns.HEIGHT -> HEIGHT
            MediaStore.MediaColumns.ORIENTATION -> 0
            MediaStore.MediaColumns.GENERATION_ADDED -> row.added
            MediaStore.MediaColumns.GENERATION_MODIFIED -> row.modified
            MediaStore.MediaColumns.IS_FAVORITE -> if (row.favourite) 1 else 0
            MediaStore.MediaColumns.IS_TRASHED -> if (row.trashed) 1 else 0
            MediaStore.MediaColumns.DATE_EXPIRES -> if (row.trashed) System.currentTimeMillis() / 1000L + 30 * 86_400L else null
            MediaStore.MediaColumns.IS_PENDING -> 0
            MediaStore.MediaColumns.MIME_TYPE -> "image/png"
            MediaStore.Files.FileColumns.MEDIA_TYPE -> MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
            else -> null
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = ContentUris.parseId(uri)
            val file = File(app.cacheDir, "fake-media-$id.png")
            synchronized(this) {
                if (!file.exists()) Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).run {
                    eraseColor(library.rows.first { it.id == id }.picture.color)
                    file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri) = "image/png"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        /** The app moves or renames one photo it got consent for. */
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
            val id = uri.lastPathSegment?.toLongOrNull() ?: return 0
            return library.change(listOf(id)) { it.with(values ?: return@change it) }
        }
    }

    private companion object {
        val libraries = AtomicInteger()
        const val WIDTH = 120
        const val HEIGHT = 90
        const val Intent_EXTRA_TEXT = "android.intent.extra.TEXT"
        const val Intent_EXTRA_INDEX = "android.intent.extra.INDEX"
    }
}
