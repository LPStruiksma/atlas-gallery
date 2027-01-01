package nl.atlas.gallery

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.MediaStore
import java.util.concurrent.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.StorageVolumeBuilder

/**
 * #1547: the paged library read against a real SQLite table behind the `media`
 * authority. The expected list is what the former single query returns:
 * `ORDER BY date_added DESC` per collection. Invented rows only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GalleryPagedReadTest {
    /** Answers MediaStore's queries and calls from one table, as MediaProvider does. */
    class FakeMediaProvider : ContentProvider() {
        val db: SQLiteDatabase = SQLiteDatabase.create(null)
        val queries = ArrayList<Bundle>()
        val opened = ArrayList<Cursor>()
        var generation = 10L
        var version = "v1"
        /** Rows answered with their name, size, folder and dates: the costly ones. */
        var fullRows = 0
        var ignoreIdOrder = false
        var ignoreLimit = false
        var denyVideo = false
        var failAfterPages = Int.MAX_VALUE
        /** Runs once, after the first page was read: another app changing MediaStore mid-scan. */
        var afterFirstPage: (() -> Unit)? = null

        override fun onCreate(): Boolean {
            db.execSQL("CREATE TABLE files(_id INTEGER PRIMARY KEY, video INTEGER, _display_name TEXT, " +
                "relative_path TEXT, _size INTEGER, date_modified INTEGER, date_added INTEGER, volume_name TEXT, " +
                "width INTEGER, height INTEGER, orientation INTEGER, datetaken INTEGER, duration INTEGER, " +
                "generation_added INTEGER, generation_modified INTEGER, is_favorite INTEGER)")
            return true
        }

        @Synchronized override fun query(
            uri: Uri, projection: Array<String>?, queryArgs: Bundle?, signal: CancellationSignal?
        ): Cursor {
            val video = "video" in uri.pathSegments
            if (video && denyVideo) throw SecurityException("no video grant")
            val args = queryArgs ?: Bundle()
            queries += args
            if (queries.size == 2) afterFirstPage?.also { afterFirstPage = null }?.invoke()
            if (queries.size > failAfterPages) throw IllegalStateException("provider died")
            val selection = args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION)
            var order = args.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER)
            if (ignoreIdOrder && order == "_id ASC") order = "_id DESC"
            val volume = uri.pathSegments.first().takeUnless { it == MediaStore.VOLUME_EXTERNAL }
            return db.query("files", projection,
                "video = ${if (video) 1 else 0}" + volume?.let { " AND volume_name = '$it'" }.orEmpty() +
                    uri.lastPathSegment?.toLongOrNull()?.let { " AND _id = $it" }.orEmpty() +
                    if (selection == null) "" else " AND ($selection)",
                args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS), null, null, order,
                if (ignoreLimit) null else args.getString(ContentResolver.QUERY_ARG_SQL_LIMIT)
            ).also { opened += it; if ("_display_name" in projection.orEmpty()) fullRows += it.count }
        }

        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor =
            query(u, p, Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, s)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, a)
                putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, o)
            }, null)

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle = Bundle().apply {
            putString(Intent.EXTRA_TEXT, version)
            putLong(Intent.EXTRA_INDEX, generation)
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = 0
    }

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var provider: FakeMediaProvider
    private lateinit var volume: String

    @Before fun setUp() {
        provider = FakeMediaProvider()
        provider.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(
            StorageVolumeBuilder("primary", app.cacheDir, "Phone", Process.myUserHandle(), Environment.MEDIA_MOUNTED)
                .setIsPrimary(true).build())
        volume = MediaStore.getExternalVolumeNames(app).single()
    }
    @After fun tearDown() { provider.db.close() }

    /** Ids with gaps; many rows share a second; dates do not follow the ids. */
    private fun seed(images: Int, videos: Int) {
        val random = java.util.Random(1547)
        provider.db.beginTransaction()
        var id = 0L
        for (i in 0 until images + videos) {
            id += 1 + random.nextInt(3)
            provider.db.insertOrThrow("files", null, ContentValues().apply {
                put("_id", id)
                put("video", if (i % ((images + videos) / videos.coerceAtLeast(1)) == 0 && videos > 0) 1 else 0)
                put("_display_name", if (i % 5 == 0) "IMG-20240102-WA${1000 + i}.jpg" else "photo $i.jpg")
                if (i % 7 != 0) put("relative_path", "DCIM/Folder ${i % 4}/")
                put("_size", 1_000L + i)
                put("date_modified", 1_700_000_000L + i)
                if (i % 97 != 0) put("date_added", 1_700_000_000L + random.nextInt(images / 3 + 1))
                put("volume_name", volume)
                put("width", 4000); put("height", 3000)
                if (i % 3 != 0) put("orientation", 90)
                if (i % 5 != 0) put("datetaken", 1_700_000_000_000L + i)
                put("generation_added", 1L); put("generation_modified", 1L + i % 9)
                if (i % 11 != 0) put("is_favorite", i % 2)
            })
        }
        provider.db.setTransactionSuccessful()
        provider.db.endTransaction()
    }

    /** What the single `ORDER BY date_added DESC` cursor lists, images first. */
    private fun singleCursorIds(): List<Long> = listOf(0, 1).flatMap { video ->
        provider.db.rawQuery("SELECT _id FROM files WHERE video = $video ORDER BY date_added DESC", null)
            .use { c -> List(c.count) { c.moveToPosition(it); c.getLong(0) } }
    }
    private fun pageQueries() = provider.queries.count { it.getString(ContentResolver.QUERY_ARG_SQL_LIMIT) != null }

    @Test fun pagesListExactlyWhatOneCursorListedInItsOrder() {
        seed(images = 9_500, videos = 40)
        val items = GalleryRepository(app).load()
        assertEquals(singleCursorIds(), items.map { it.id })
        // 9,500 images are three pages and an empty one; the videos are one and an empty one.
        assertEquals(6, pageQueries())
        assertEquals("No library-wide cursor may be left", provider.queries.size, pageQueries())
        assertTrue("Every cursor is closed", provider.opened.all { it.isClosed })
    }

    @Test fun everyFieldEqualsTheSingleCursorRead() {
        seed(images = 600, videos = 12)
        val paged = GalleryRepository(app).load()
        provider.ignoreIdOrder = true // Paging is refused, so the former single cursor answers.
        val single = GalleryRepository(app).load()
        assertEquals(single, paged)
        assertEquals(612, paged.size)
        val nullFolder = paged.first { it.relativePath.isEmpty() }
        assertEquals("content://media/$volume/${if (nullFolder.isVideo) "video" else "images"}/media/${nullFolder.id}",
            nullFolder.uri)
        assertTrue(paged.any { it.orientationDegrees == Int.MIN_VALUE } && paged.any { it.orientationDegrees == 90 })
        assertTrue(paged.any { !it.favoriteKnown } && paged.any { it.favoriteKnown && it.isFavorite })
    }

    @Test fun aProviderThatIgnoresTheLimitStillListsEveryRowOnce() {
        seed(images = 9_500, videos = 0)
        provider.ignoreLimit = true
        assertEquals(singleCursorIds(), GalleryRepository(app).load().map { it.id })
    }

    @Test fun aDeniedVideoGrantKeepsThePhotos() {
        seed(images = 300, videos = 10)
        provider.denyVideo = true
        val items = GalleryRepository(app).load()
        assertTrue(items.isNotEmpty() && items.none { it.isVideo })
    }

    @Test fun aProviderFailureBetweenPagesFailsTheScanWithItsOwnError() {
        seed(images = 9_500, videos = 0)
        provider.failAfterPages = 1
        val failure = assertThrows(IllegalStateException::class.java) { GalleryRepository(app).load() }
        assertEquals("provider died", failure.message)
        assertTrue(provider.opened.all { it.isClosed })
    }

    @Test fun photosAddedAndDeletedBetweenPagesAreNeverPublishedAsOneState() {
        fun changeAfterFirstPage() {
            provider.queries.clear()
            provider.afterFirstPage = {
                // One of the first page goes, one that sorts into the first page's dates arrives.
                val gone = singleCursorIds().min()
                provider.db.execSQL("DELETE FROM files WHERE _id = $gone")
                provider.generation++
                provider.db.execSQL("INSERT INTO files(_id, video, _display_name, relative_path, date_added, " +
                    "volume_name, generation_added, generation_modified) SELECT MAX(_id) + 1, 0, 'new.jpg', 'DCIM/', " +
                    "1800000000, '$volume', ${provider.generation}, ${provider.generation} FROM files")
            }
        }
        seed(images = 9_500, videos = 0)
        val repo = GalleryRepository(app)
        changeAfterFirstPage()
        assertThrows("A mixed list is refused", GalleryProviderSnapshotChanged::class.java) { repo.load() }

        // The one caller that takes such a list runs the change read right after it (#676).
        changeAfterFirstPage()
        val mixed = repo.loadWithCheckpoint(allowTrailingChanges = true)
        assertTrue(mixed.trailingChanges)
        val settled = repo.loadSinceCheckpoint(mixed.items, mixed.checkpoint).items
        assertEquals(singleCursorIds(), settled.map { it.id })
        assertEquals(settled.size, settled.distinctBy { it.id }.size)
    }

    @Test fun aSecondStorageVolumeKeepsItsOwnAddresses() {
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(
            StorageVolumeBuilder("card", java.io.File(app.cacheDir, "card"), "Card", Process.myUserHandle(),
                Environment.MEDIA_MOUNTED).setIsPrimary(false).setFsUuid("1234-5678").build())
        val card = MediaStore.getExternalVolumeNames(app).single { it != volume }
        seed(images = 9_500, videos = 20)
        provider.db.execSQL("UPDATE files SET volume_name = '$card' WHERE _id % 3 = 0")
        val items = GalleryRepository(app).load()
        assertEquals(singleCursorIds(), items.map { it.id })
        items.forEach {
            val home = if (it.id % 3 == 0L) card else volume
            assertEquals("content://media/$home/${if (it.isVideo) "video" else "images"}/media/${it.id}", it.uri)
        }
    }

    @Test fun aCancelledScanClosesThePageBeingFetched() {
        seed(images = 9_500, videos = 0)
        var checks = 0
        assertThrows(CancellationException::class.java) {
            GalleryRepository(app).load { if (++checks == 5) throw CancellationException("superseded") }
        }
        assertTrue(provider.opened.isNotEmpty() && provider.opened.all { it.isClosed })
    }

    @Test fun theColdStartCheckListsTheSameOrderAsTheFullScan() {
        seed(images = 17_000, videos = 30)
        val repo = GalleryRepository(app)
        val full = repo.loadWithCheckpoint()
        assertSame("Nothing changed: the shown list itself", full.items,
            repo.loadSinceCheckpoint(full.items, full.checkpoint).items)

        provider.db.execSQL("DELETE FROM files WHERE _id = ${full.items[5].id}")
        provider.generation++
        provider.db.execSQL("UPDATE files SET _size = 7, generation_modified = ${provider.generation} " +
            "WHERE _id = ${full.items[9].id}")
        assertEquals(repo.load(), repo.loadSinceCheckpoint(full.items, full.checkpoint).items)
    }

    @Test fun orderIsNewestSecondFirstThenAscendingId() {
        val rows = mutableListOf("kept", "a", "b", "c", "d", "e")
        val order = NewestAddedOrder()
        longArrayOf(5, 9, 5, -1, Long.MAX_VALUE).forEach(order::add)
        order.applyTo(rows, 1)
        assertEquals(listOf("kept", "e", "b", "a", "c", "d"), rows)
    }

    @Test fun rowsOutOfIdentifierOrderAreRefused() {
        assertThrows(GalleryPagingUnsupported::class.java) { requireAscendingMediaId(7, 7) }
        val empty = MatrixCursor(arrayOf("_id"))
        val pages = MediaIdPages { empty }
        pages.forEach { throw AssertionError("An empty collection has no page") }
        assertEquals(0, pages.pages)
        assertTrue(empty.isClosed)
    }
}
