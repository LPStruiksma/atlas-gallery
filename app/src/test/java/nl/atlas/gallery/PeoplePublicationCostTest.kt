package nl.atlas.gallery

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Random

/**
 * #1211: what one gallery publication costs People and the visual index, seen
 * from the host: which step ran, and how many database rows it wrote. Invented
 * rows only; nothing is scanned.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeoplePublicationCostTest {
    private class Memory : PeopleOptInMemory {
        var optIn: PeopleOptIn? = null
        var visual = false
        var published: PublishedFaceScope? = null
        var publishedVisual: PublishedVisualScope? = null
        val steps = ArrayList<PeopleStepRecord>()
        override fun load() = optIn
        override fun save(value: PeopleOptIn?) { optIn = value }
        override fun loadVisual() = visual
        override fun saveVisual(enabled: Boolean) { visual = enabled }
        override fun loadPublished() = published
        override fun savePublished(value: PublishedFaceScope?) { published = value }
        override fun loadPublishedVisual() = publishedVisual
        override fun savePublishedVisual(value: PublishedVisualScope?) { publishedVisual = value }
        override fun saveStep(value: PeopleStepRecord) { steps += value }
        fun lastDone() = steps.last { it.state != PeopleStepRecord.STARTED }
    }
    private val memory = Memory()
    private val context = RuntimeEnvironment.getApplication()
    private var faces = FaceIndexStore(context)
    private var visual = VisualIndexStore(context)
    private var token: String? = "images+videos"
    private var publications = 0

    private fun newHost() = PeopleDiscoveryHost(
        store = faces, visualStore = visual,
        visualModelVersion = "synthetic-visual-v1", visualDimension = 4,
        photoGrantCurrent = { true }, photoGrantToken = { token },
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        visualVideoFramesFor = { _ -> { error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        optInMemory = memory,
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })
    private var host = newHost()

    private fun relaunch() {
        close()
        faces = FaceIndexStore(context)
        visual = VisualIndexStore(context)
        host = newHost()
    }

    private fun close() {
        PeopleScanWorkRuntime.clear()
        faces.close()
        visual.close()
    }

    @After fun cleanup() = close()

    private fun record(id: Long, video: Boolean = id % 10 == 0L): MediaRecord {
        val kind = if (video) "video" else "images"
        return MediaRecord(id, "content://media/external_primary/$kind/media/$id", "synthetic-$id",
            "DCIM/Synthetic/", sizeBytes = 1_000L + id, takenAtMillis = 1_600_000_000_000L + id * 60_000L,
            isVideo = video, durationMillis = if (video) 4_000L else 0L,
            modifiedAtSeconds = 1_700_000_000L, volumeName = "external_primary",
            providerVersion = "synthetic-provider", generationModified = id, widthPixels = 480, heightPixels = 360)
    }

    /** Counted by the writing connection; outside a transaction another one would answer. */
    private fun rowsWritten(db: SQLiteDatabase): Long {
        db.beginTransaction()
        try {
            return db.rawQuery("SELECT total_changes()", null).use { check(it.moveToFirst()); it.getLong(0) }
        } finally { db.endTransaction() }
    }

    private class Cost(val faceRows: Long, val visualRows: Long, val ms: Long, val step: String)

    private fun publish(rows: List<MediaRecord>): Cost {
        val face = rowsWritten(faces.writableDatabase)
        val scene = rowsWritten(visual.writableDatabase)
        memory.steps.clear()
        val started = System.nanoTime()
        host.onGalleryPublication("gallery-${++publications}") { MediaRecordFaceView(rows) }
        val ms = (System.nanoTime() - started) / 1_000_000
        return Cost(rowsWritten(faces.writableDatabase) - face, rowsWritten(visual.writableDatabase) - scene, ms,
            memory.steps.lastOrNull { it.state == PeopleStepRecord.DONE }?.step ?: "none")
    }

    private fun catalogue(db: SQLiteDatabase): List<Pair<String, String>> =
        db.rawQuery("SELECT media_key,revision FROM catalog ORDER BY media_key", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) }
        }

    /** Both stores hold exactly [rows], and only through what the host shows now. */
    private fun assertServes(rows: List<MediaRecord>) {
        val keys = MediaRecordFaceView(rows).mapNotNull { it.durableFaceKeyOrNull() }
        val expected = keys.map { it.canonicalMediaKey to it.sourceRevision }.sortedBy { it.first }
        assertEquals(expected, catalogue(faces.readableDatabase))
        assertEquals(expected, catalogue(visual.readableDatabase))
        val epoch = requireNotNull(host.displayEpoch("gallery-$publications"))
        assertEquals(epoch, faces.activeEpoch())
        assertEquals(epoch, memory.published?.epoch)
        assertEquals(epoch, memory.publishedVisual?.faceEpoch)
        assertEquals(rows.size, visual.progress(requireNotNull(memory.publishedVisual).epoch)?.total)
        assertEquals(rows.size, host.visualStatus(epoch)?.total)
        assertNotNull(host.visualSearchSource(epoch))
    }

    @Test fun aSequenceOfLibraryChangesIsServedExactlyAndWritesOnlyWhatChanged() {
        val random = Random(1211)
        var rows = List(40) { record(it + 1L) }
        var nextId = 41L
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        var updates = 0
        repeat(60) { round ->
            val before = rows
            var changes = 0
            if (random.nextInt(5) != 0) repeat(random.nextInt(4) + 1) {
                changes++
                val at = random.nextInt(rows.size)
                rows = when (random.nextInt(4)) {
                    0 -> rows - rows[at]
                    1 -> rows.toMutableList().apply { this[at] = this[at].let {
                        it.copy(sizeBytes = it.sizeBytes + 1, generationModified = it.generationModified + 5_000) } }
                    else -> rows + record(nextId++)
                }
            }
            val published = memory.published
            val restarted = random.nextInt(10) == 0
            if (restarted) relaunch()
            val cost = publish(rows.shuffled(random))
            val same = before.toSet() == rows.toSet()
            when {
                same -> {
                    assertEquals("round $round: nothing changed", "none", cost.step)
                    assertEquals(published, memory.published)
                    assertTrue("${cost.faceRows}+${cost.visualRows}", cost.faceRows <= 4 && cost.visualRows <= 4)
                }
                // The first change after a restart has no list to compare with yet.
                restarted -> assertEquals("round $round", "restage", cost.step)
                else -> {
                    updates++
                    assertEquals("round $round", "update", cost.step)
                    assertNotEquals(published?.epoch, memory.published?.epoch)
                    // A changed row, its re-queue and the epoch; never the library.
                    assertTrue("round $round: ${cost.faceRows}+${cost.visualRows} rows for $changes changes",
                        cost.faceRows <= 3L * changes + 4 && cost.visualRows <= 3L * changes + 4)
                }
            }
            assertServes(rows)
        }
        assertTrue("updates=$updates", updates > 25)
    }

    @Test fun anotherGrantOrALostListIsAFullRestage() {
        val rows = List(12) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        assertEquals("update", publish(rows + record(13)).step)
        // Selected photos only: no token, so nothing is carried or compared.
        token = null
        assertEquals("restage", publish(rows).step)
        token = "images+videos"
        assertEquals("restage", publish(rows + record(14)).step)
        assertEquals("update", publish(rows).step)
        assertServes(rows)
        token = "images"
        assertEquals("restage", publish(rows + record(15)).step)
        assertServes(rows + record(15))
        // Something else replaced the catalogue behind the host's back.
        faces.invalidatePermissionScope()
        assertEquals("restage", publish(rows).step)
        assertServes(rows)
        assertEquals("update", publish(rows + record(16)).step)
        assertServes(rows + record(16))
    }

    @Test fun oneNewPhotoInAQuarterMillion() {
        val n = 250_000
        val rows = List(n) { record(it + 1L, video = it % 40 == 0) }
        val full = System.nanoTime().let { started ->
            host.start("gallery-0", MediaRecordFaceView(rows))
            (System.nanoTime() - started) / 1_000_000
        }
        val visualFull = System.nanoTime().let { started ->
            assertTrue(host.setVisualIndex(true))
            (System.nanoTime() - started) / 1_000_000
        }
        val added = rows + record(n + 1L, video = false)
        val one = publish(added)
        assertEquals("update", one.step)
        assertTrue("${one.faceRows}+${one.visualRows} rows", one.faceRows <= 8 && one.visualRows <= 8)
        val removed = publish(added.drop(1))
        assertEquals("update", removed.step)
        val same = publish(added.drop(1).map { it.copy() })
        assertEquals("none", same.step)
        relaunch()
        // What every change cost before: the whole library staged and compared again.
        val afterRestart = publish(added)
        assertEquals("restage", afterRestart.step)
        assertTrue(afterRestart.faceRows > n)
        assertEquals(n + 1, visual.progress(requireNotNull(memory.publishedVisual).epoch)?.total)
        println("PERF-PUB-2 rows=$n first_face_ms=$full first_visual_ms=$visualFull " +
            "restage_ms=${afterRestart.ms} restage_rows=${afterRestart.faceRows}+${afterRestart.visualRows} " +
            "one_added_ms=${one.ms} one_added_rows=${one.faceRows}+${one.visualRows} " +
            "one_removed_ms=${removed.ms} one_removed_rows=${removed.faceRows}+${removed.visualRows} " +
            "unchanged_ms=${same.ms} unchanged_rows=${same.faceRows}+${same.visualRows}")
    }
}
