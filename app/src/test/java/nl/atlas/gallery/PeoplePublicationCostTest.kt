package nl.atlas.gallery

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurevisual.VisualVideoBudget
import nl.atlas.gallery.featurevisual.store.VisualCodeSnapshots
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorWrite
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference

/**
 * #1211, #2375: what one gallery publication costs People and the visual index,
 * seen from the host: which step ran, and how many database rows it wrote, in a
 * running app and after a relaunch. Invented rows only; nothing is scanned.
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
        /** Runs just before a published scope is remembered. */
        var onRemember: () -> Unit = {}
        override fun savePublished(value: PublishedFaceScope?) {
            if (value != null) onRemember()
            published = value
        }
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
    private var photoCap = PeopleDiscoveryHost.MAX_CATALOG_PHOTOS
    @Volatile private var publications = 0
    /** Runs at every look at the photo permission, so a test can act in the middle of a publication. */
    private var onGrantCheck: () -> Unit = {}
    private var granted = true

    private fun newHost() = PeopleDiscoveryHost(
        store = faces, visualStore = visual,
        visualModelVersion = "synthetic-visual-v1", visualDimension = 4,
        photoGrantCurrent = { onGrantCheck(); granted }, photoGrantToken = { token },
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        visualVideoFramesFor = { _ -> { error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        optInMemory = memory, maxCatalogPhotos = photoCap,
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })
    private var host = newHost()

    private fun relaunch(whileClosed: () -> Unit = {}) {
        close()
        whileClosed()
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
        var restarts = 0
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
                else -> {
                    updates++
                    if (restarted) restarts++
                    assertEquals("round $round", "update", cost.step)
                    assertNotEquals(published?.epoch, memory.published?.epoch)
                    // A changed row, its re-queue and the epoch; never the library.
                    assertTrue("round $round: ${cost.faceRows}+${cost.visualRows} rows for $changes changes",
                        cost.faceRows <= 3L * changes + 4 && cost.visualRows <= 3L * changes + 4)
                }
            }
            assertServes(rows)
        }
        assertTrue("updates=$updates restarts=$restarts", updates > 25 && restarts > 3)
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

    /**
     * [first] is published, and before it is done each of [then] is asked for, in that order.
     * How many photos the lists had that People served, in the order of its log.
     */
    private fun publishTogether(first: List<MediaRecord>, vararg then: () -> Unit): List<Int> {
        val failed = AtomicReference<Throwable>()
        fun started(work: () -> Unit) = Thread(work).apply {
            setUncaughtExceptionHandler { _, e -> failed.set(e) }
            start()
        }
        val busy = CountDownLatch(1)
        val everybodyWaits = CountDownLatch(1)
        ShadowLog.clear()
        val threads = arrayListOf(started {
            host.onGalleryPublication("gallery-${++publications}") {
                busy.countDown()
                everybodyWaits.await()
                MediaRecordFaceView(first)
            }
        })
        busy.await()
        for (next in then) threads += started(next).also { thread ->
            val give = System.nanoTime() + 20_000_000_000L
            while (thread.state != Thread.State.BLOCKED) {
                check(thread.isAlive && System.nanoTime() < give) { "${thread.state}, ${failed.get()}" }
                Thread.sleep(1)
            }
        }
        everybodyWaits.countDown()
        threads.forEach { it.join() }
        failed.get()?.let { throw it }
        return ShadowLog.getLogsForTag("ATLAS_FACE").map { it.msg }
            .filter { it.startsWith("publication_done") && "published=true" in it }
            .map { it.substringAfter(" items=").substringBefore(' ').toInt() }
    }

    @Test fun aListThatWaitsWhileANewerOneIsAskedForIsNotPublished() {
        val rows = List(15) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows.take(12)))
        assertTrue(host.setVisualIndex(true))
        repeat(20) { round ->
            // One new photo is being published when the next one comes, and the next.
            assertEquals("round $round", listOf(13, 15), publishTogether(rows.take(13),
                { publish(rows.take(14)) }, { publish(rows) }))
            assertServes(rows)
            publish(rows.take(12))
        }
    }

    @Test fun theKeptListOfABackgroundScanIsNotPublishedOverTheAppsOwn() {
        val rows = List(13) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows.take(12)))
        assertTrue(host.setVisualIndex(true))
        relaunch()
        // Nothing is served yet, so the scan asks for its kept list too; the app was first.
        assertEquals(listOf(13), publishTogether(rows, {
            assertTrue(host.restoreForBackgroundWork { MediaRecordFaceView(rows.take(12)) })
        }))
        assertServes(rows)
        // Alone, it brings back what it knows.
        relaunch()
        assertTrue(host.restoreForBackgroundWork { MediaRecordFaceView(rows.take(12)) })
        assertEquals(12, catalogue(faces.readableDatabase).size)
    }

    /** Every queued photo gets one face; how many faces the store then holds. */
    private fun scanAll(): Int {
        val epoch = requireNotNull(faces.activeEpoch())
        var now = 1_000L
        while (true) {
            val lease = faces.claim(epoch, now++) ?: break
            assertTrue(faces.completeEmbeddings(lease, listOf(IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)),
                listOf(FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f }), SFaceModel.EMBEDDER_VERSION))
        }
        return count("SELECT COUNT(*) FROM faces")
    }

    private fun count(sql: String): Int =
        faces.readableDatabase.rawQuery(sql, null).use { check(it.moveToFirst()); it.getInt(0) }

    private fun MediaRecord.favourite() =
        copy(isFavorite = !isFavorite, generationModified = generationModified + 5_000)

    @Test fun aCatalogueFromAnOlderAppIsFilledInWithTheFirstPublication() {
        val rows = List(12) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertEquals(12, scanAll())
        // As an app from before the content signature (#1765) left it behind.
        faces.writableDatabase.execSQL("UPDATE catalog SET content_sig=NULL")
        val published = requireNotNull(memory.published)
        memory.published = published.copy(inventory = faceInventoryDigest(
            newestFirst(MediaRecordFaceView(rows)),
            "${YuNetModel.DETECTOR_VERSION}|${SFaceModel.EMBEDDER_VERSION}|${PeopleDiscoveryHost.MAX_CATALOG_PHOTOS}"))
        relaunch()
        assertEquals("update", publish(rows).step)
        assertEquals("only a video has no signature", 1, count("SELECT COUNT(*) FROM catalog WHERE content_sig IS NULL"))
        assertEquals("update", publish(rows + record(13)).step)
        // Now a favourite, which only another generation tells apart: its face stays.
        assertEquals("update", publish(rows.map { if (it.id == 5L) it.favourite() else it } + record(13)).step)
        assertEquals(12, count("SELECT COUNT(*) FROM faces"))
        assertEquals(1, count("SELECT COUNT(*) FROM catalog WHERE state='queued'"))
    }

    @Test fun peopleOfAnOlderAppGetTheirCountedRowsAtTheFirstPublication() {
        fun current() = count("""SELECT EXISTS(SELECT 1 FROM people_face_generation f
            JOIN people_review_generation r ON r.revision=f.revision)""") == 1
        val rows = List(12) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        scanAll()
        assertTrue(faces.materializeClusters(requireNotNull(faces.activeEpoch())))
        assertTrue(current())
        // Carried unchanged after a restart, and changed because a photo was added.
        for (next in listOf(rows, rows + record(13))) {
            faces.writableDatabase.execSQL("UPDATE people_face_generation SET revision=NULL")
            relaunch()
            publish(next)
            assertTrue("rows=${next.size}", current())
        }
    }

    @Test fun whatAndroidDidNotTellAboutPhotosIsCountedTheSameAfterARelaunch() {
        val rows = List(12) { record(it + 1L) }.map {
            when (it.id) {
                2L, 3L -> it.copy(sizeBytes = 0L) // a photo without its size
                4L -> it.copy(uri = "content://media/external/images/media/4", volumeName = "external")
                else -> it
            }
        }
        fun shown() = requireNotNull(host.status("gallery-$publications").provenance)
        host.start("gallery-0", MediaRecordFaceView(rows))
        val first = shown()
        assertEquals(listOf(2, 1, 10), listOf(first.weakPhotoRows, first.ignoredPhotoRows, first.sourcePhotoRows))
        relaunch()
        assertEquals("none", publish(rows).step)
        assertEquals(first, shown())
        assertEquals("update", publish(rows.drop(2) + record(13).copy(sizeBytes = 0L)).step)
        val changed = shown()
        assertEquals("update", run { relaunch(); publish(rows.drop(2) + record(13).copy(sizeBytes = 0L) + record(14)) }.step)
        assertEquals(changed.copy(permissionEpoch = "", sourcePhotoRows = changed.sourcePhotoRows + 1,
            observedPhotoRows = changed.observedPhotoRows + 1), shown().copy(permissionEpoch = ""))
    }

    @Test fun theVisualIndexCatchesUpInFullWhenItMissedAChange() {
        val rows = List(12) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        assertEquals("update", publish(rows + record(13)).step)
        // Off during one change, on again before the next.
        assertTrue(host.setVisualIndex(false))
        assertEquals("update", publish(rows + record(13) + record(14)).step)
        assertTrue(host.setVisualIndex(true))
        assertServes(rows + record(13) + record(14))
        assertEquals("update", publish(rows + record(14)).step)
        assertServes(rows + record(14))
        // Its catalogue replaced behind the host's back: refused, then written in full.
        visual.invalidatePermissionScope()
        assertEquals("update", publish(rows).step)
        assertServes(rows)
    }

    /** #2726: a search finds its copy of the index, also when the scan has nothing left to index. */
    @Test fun theScanMakesTheCopyForSceneSearchOnceEverythingIsIndexed() {
        val rows = List(40) { record(it + 1L, video = false) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        fun visualEpoch() = requireNotNull(memory.publishedVisual).epoch
        fun scanStep(atRest: Boolean = true) {
            visual.codeSnapshots.renewAt = 30
            requireNotNull(PeopleScanWorkRuntime.acquire(context)).use { session ->
                assertEquals(0, requireNotNull(session.visualStage).run { atRest }?.claimed)
            }
        }
        val model = "synthetic-visual-v1"
        val before = VisualCodeSnapshots.stats
        val leases = visual.claimAuthorized(visualEpoch(), model, MediaRecordFaceView(rows)
            .map { it.durableFaceKeyOrNull()!! }.map { VisualMedia(it.canonicalMediaKey, it.sourceRevision) }, rows.size)
        assertEquals(rows.size, leases.size)
        assertTrue(visual.completeBatch(leases.map { VisualVectorWrite(it, floatArrayOf(1f, 0f, 0f, 0f)) }, emptyList()))
        // Atlas is used: nothing is read for it.
        scanStep(atRest = false)
        assertEquals(before.ahead, VisualCodeSnapshots.stats.ahead)
        scanStep()
        scanStep()
        assertEquals(before.ahead + 1, VisualCodeSnapshots.stats.ahead)
        // Switched off and on again: a whole new catalogue of the same photos.
        assertTrue(host.setVisualIndex(false))
        assertTrue(host.setVisualIndex(true))
        scanStep()
        assertEquals(before.ahead + 2, VisualCodeSnapshots.stats.ahead)
        assertEquals(rows.size, requireNotNull(visual.codeSnapshots.resident(visualEpoch(), model) { true }).snapshot.count)
        assertEquals(before.builds, VisualCodeSnapshots.stats.builds)
        visual.codeSnapshots.awaitKept()
    }

    @Test fun theVisualIndexFollowsWhenAtlasWasClosedBetweenTheTwoCatalogues() {
        val rows = List(12) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        for (more in listOf(emptyList(), listOf(record(14)))) {
            // The visual store and what is remembered of it, from before photo 13.
            assertEquals(if (more.isEmpty()) "none" else "update", publish(rows).step)
            val file = context.getDatabasePath("atlas_visual_index.db")
            val old = File(file.path + ".old")
            val then = requireNotNull(memory.publishedVisual)
            relaunch { file.copyTo(old, overwrite = true) }
            assertEquals("update", publish(rows + record(13)).step)
            relaunch {
                old.copyTo(file, overwrite = true)
                File(file.path + "-wal").delete()
                File(file.path + "-shm").delete()
            }
            memory.publishedVisual = then
            assertNotEquals(memory.published?.epoch, then.faceEpoch)
            val cost = publish(rows + record(13) + more)
            assertEquals(if (more.isEmpty()) "none" else "update", cost.step)
            assertTrue("${cost.visualRows} rows", cost.visualRows <= 8)
            assertServes(rows + record(13) + more)
            // One of another permission is not looked at, let alone shown.
            relaunch { old.copyTo(file, overwrite = true) }
            memory.publishedVisual = then.copy(grant = "images")
            assertTrue(publish(rows + record(13) + more).visualRows > rows.size)
            assertServes(rows + record(13) + more)
        }
    }

    private fun remembered(name: String): Any? = PeopleDiscoveryHost::class.java.getDeclaredField(name)
        .apply { isAccessible = true }.get(host)

    @Test fun aLookAtThePermissionThatFailsHalfwayLeavesNoWrongCatalogue() {
        val rows = List(12) { record(it + 1L) }
        fun visualEpoch() = visual.readableDatabase.rawQuery("SELECT active_epoch FROM control", null)
            .use { check(it.moveToFirst()); it.getString(0) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        var next = rows
        fun other() { next = if (next.size > 12) rows else rows + record(13) }
        for (restarted in listOf(false, true)) {
            var at = 0
            do {
                at++
                other()
                if (restarted) relaunch()
                var asked = 0
                onGrantCheck = { granted = ++asked != at }
                // Building the list of what may be shown stops with this exception.
                try { publish(next) } catch (stopped: IllegalStateException) {
                    assertTrue("$stopped", "media permission" in stopped.message.orEmpty())
                }
                onGrantCheck = {}
                granted = true
                val moment = "look $at of $asked failed, restarted=$restarted"
                // Committed but not shown yet (#1546): the next publication sorts that out.
                assertTrue(moment, faces.activeEpoch() in
                    listOf(null, memory.published?.epoch, memory.published?.stagedEpoch))
                if (remembered("visualScope") == null) assertNull(moment, visualEpoch())
                if (memory.optIn == null) {
                    host.start("gallery-$publications", MediaRecordFaceView(next))
                    assertTrue(host.setVisualIndex(true))
                } else {
                    other()
                    publish(next)
                }
                assertServes(next)
            } while (asked >= at)
            assertTrue("looks=$at", at > 4)
        }
    }

    @Test fun aLibraryAboveACapKeepsItsNewestPhotosAndEverythingInTheVisualIndex() {
        val rows = List(12) { record(it + 1L, video = false) }
        photoCap = 8
        relaunch()
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        relaunch()
        assertEquals("update", publish(rows + record(13, video = false)).step)
        fun keys(of: List<MediaRecord>) = MediaRecordFaceView(of).map {
            requireNotNull(it.durableFaceKeyOrNull()).let { key -> key.canonicalMediaKey to key.sourceRevision }
        }.sortedBy { it.first }
        val all = rows + record(13, video = false)
        assertEquals(keys(all.takeLast(8)), catalogue(faces.readableDatabase))
        assertEquals(keys(all), catalogue(visual.readableDatabase))
    }

    @Test fun moreVideosThanTheVisualIndexTakesStayOutOfIt() {
        val videos = VisualVideoBudget.MAX_CATALOG_VIDEOS + 2
        val rows = List(videos) { record(it + 1L, video = true) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        relaunch()
        assertEquals("update", publish(rows + record(videos + 1L, video = false)).step)
        assertEquals(videos + 1, catalogue(faces.readableDatabase).size)
        assertEquals(VisualVideoBudget.MAX_CATALOG_VIDEOS + 1, catalogue(visual.readableDatabase).size)
    }

    @Test fun whenTheStoredRowsCannotTellTheWholeLibraryIsStagedAndTheReasonKept() {
        val rows = List(12) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        fun refusedFor(reason: String, next: List<MediaRecord>) {
            relaunch()
            assertEquals("restage", publish(next).step)
            val refused = memory.steps.single { it.state == PeopleStepRecord.FAILED }
            assertEquals("update", refused.step)
            assertTrue("${refused.failure}", reason in refused.failure.orEmpty())
            // Kept with the restage too, which is the step diagnostics show.
            assertEquals(refused.failure, memory.steps.last { it.step == "restage" }.failure)
            assertServes(next)
        }
        refusedFor("more than 10000 rows differ", rows + List(10_001) { record(it + 13L, video = false) })
        refusedFor("more than 10000 rows differ", rows)
        // With a list of its own the app knows that already, and reads no rows for it.
        assertEquals("restage", publish(rows + List(10_001) { record(it + 13L, video = false) }).step)
        assertTrue(memory.steps.all { it.failure == null })
        assertEquals("restage", publish(rows).step)
        // Something reads badly in the middle of the comparison, and nowhere else.
        onGrantCheck = {
            if (Throwable().stackTrace.any { "storedChanges" in it.methodName }) error("a synthetic fault")
        }
        refusedFor("a synthetic fault", rows + record(13))
        onGrantCheck = {}
        // Another catalogue than the one that is remembered as this one's list.
        relaunch()
        faces.writableDatabase.execSQL("UPDATE control SET detector_version='another'")
        assertEquals("restage", publish(rows).step)
        assertTrue(memory.steps.any { "made by detector" in it.failure.orEmpty() || "another" in it.failure.orEmpty() })
        assertServes(rows)
    }

    @Test fun turningPeopleOffInTheMiddleOfAChangeLeavesNothingReadableOrRemembered() {
        val rows = List(12) { record(it + 1L) }
        host.start("gallery-0", MediaRecordFaceView(rows))
        assertTrue(host.setVisualIndex(true))
        var next = rows
        for (restarted in listOf(false, true)) {
          next = if (next.size > 12) rows else rows + record(13)
          var checks = 0
          if (restarted) relaunch()
          onGrantCheck = { checks++ }
          assertEquals("update", publish(next).step)
          val during = checks
          assertTrue("checks=$during", during >= 4)
          for (at in 1..during) {
            next = if (next.size > 12) rows else rows + record(13)
            onGrantCheck = {}
            if (restarted) relaunch()
            var asked = 0
            onGrantCheck = { if (++asked == at) host.revoke() }
            publish(next)
            onGrantCheck = {}
            val moment = "off at look $at of $during, restarted=$restarted"
            assertTrue(moment, asked >= at)
            assertNull(moment, faces.activeEpoch())
            assertNull(moment, host.publishedAvatarEpoch("gallery-$publications"))
            assertNull(moment, memory.published)
            assertNull(moment, memory.publishedVisual)
            assertNull(moment, remembered("catalogued"))
            assertNull(moment, remembered("visualCatalogued"))
            assertEquals(moment, 0, visual.readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM control WHERE active_epoch IS NOT NULL", null)
                .use { check(it.moveToFirst()); it.getInt(0) })
            // And on again: served in full, and the next change is compared as before.
            host.start("gallery-$publications", MediaRecordFaceView(next))
            assertTrue(host.setVisualIndex(true))
            assertServes(next)
          }
        }
        // Off while the finished publication is being remembered, after all looks at the permission.
        var remembers = 0
        memory.onRemember = { remembers++ }
        next = if (next.size > 12) rows else rows + record(13)
        publish(next)
        val writes = remembers
        assertTrue("writes=$writes", writes >= 1)
        for (at in 1..writes) {
            next = if (next.size > 12) rows else rows + record(13)
            remembers = 0
            memory.onRemember = { if (++remembers == at) host.revoke() }
            publish(next)
            memory.onRemember = {}
            assertTrue(remembers >= at)
            assertNull("off at write $at of $writes", memory.published)
            host.start("gallery-$publications", MediaRecordFaceView(next))
            assertTrue(host.setVisualIndex(true))
            assertServes(next)
        }
    }

    @Test fun oneNewPhotoInAQuarterMillion() {
        val n = 272_000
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
        // #2375: photos taken while Atlas was closed.
        relaunch()
        val afterRestart = publish(added)
        assertEquals("update", afterRestart.step)
        assertTrue("${afterRestart.faceRows}+${afterRestart.visualRows} rows",
            afterRestart.faceRows <= 8 && afterRestart.visualRows <= 8)
        assertEquals(n + 1, visual.progress(requireNotNull(memory.publishedVisual).epoch)?.total)
        // What that cost before: the whole library staged and compared again.
        relaunch()
        onGrantCheck = { if (Throwable().stackTrace.any { "storedChanges" in it.methodName }) error("not this time") }
        val staged = publish(rows)
        onGrantCheck = {}
        assertEquals("restage", staged.step)
        assertTrue(staged.faceRows > n)
        println("PERF-PUB-3 rows=$n first_face_ms=$full first_visual_ms=$visualFull " +
            "restage_ms=${staged.ms} restage_rows=${staged.faceRows}+${staged.visualRows} " +
            "after_restart_ms=${afterRestart.ms} after_restart_rows=${afterRestart.faceRows}+${afterRestart.visualRows} " +
            "one_added_ms=${one.ms} one_added_rows=${one.faceRows}+${one.visualRows} " +
            "one_removed_ms=${removed.ms} one_removed_rows=${removed.faceRows}+${removed.visualRows} " +
            "unchanged_ms=${same.ms} unchanged_rows=${same.faceRows}+${same.visualRows}")
    }
}
