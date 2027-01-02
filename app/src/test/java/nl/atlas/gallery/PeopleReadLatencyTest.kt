package nl.atlas.gallery

import android.app.Application
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import nl.atlas.gallery.featureface.FaceAuthorizedMediaDirectory
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.toDurableFaceKey
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featurevisual.store.VisualIndexProgress
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import nl.atlas.gallery.featurevisual.store.VisualMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * PERF-PEOPLE-READS-1 (#2157): People status, Swap person and person open
 * must not wait behind background People work. Synthetic rows only.
 *
 * On the owner phone (speed test v3, 338,619 faces) the three reads took up to
 * 5-7 s while the background worker ran. Causes, each pinned here:
 * 1. a face-quality backfill evicted the People home after every photo, so each
 *    read rebuilt the whole-library summary ([heldHomeCoversCurrent]);
 * 2. People status's visual-index counts queued behind the indexer's
 *    @Synchronized writes ([VisualIndexStore.progress]);
 * 3. person open checked the grant twice per photo
 *    ([FaceAuthorizedMediaDirectory.authorizedUris]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeopleReadLatencyTest {
    private val app get() = RuntimeEnvironment.getApplication()

    /** A writer that holds [hold] for [holdMs] on another thread, started before the reads. */
    private fun holding(holdMs: Long, hold: (started: () -> Unit, release: CountDownLatch) -> Unit,
                        reads: () -> Unit) {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = thread(name = "synthetic-long-writer") {
            hold({ started.countDown() }, release)
        }
        assertTrue("writer did not start", started.await(10, TimeUnit.SECONDS))
        val t0 = System.nanoTime()
        try {
            reads()
        } finally {
            release.countDown()
        }
        val readMs = (System.nanoTime() - t0) / 1_000_000
        writer.join(holdMs + 10_000)
        assertTrue("reads waited $readMs ms for a writer that held ${holdMs} ms", readMs < holdMs / 2)
    }

    @Test fun visualCountsDoNotQueueBehindTheIndexersLongWrite() {
        VisualIndexStore(app).use { store ->
            store.beginSnapshot("visual-a")
            store.stageBatch("visual-a", List(40) { VisualMedia("synthetic-$it", "r1", null) })
            store.commitSnapshot("visual-a", "model-a", 4)
            // Nothing has asked yet, so the first read below has to count (#1218 keeps counts after that).
            assertEquals(0, store.countsMade)
            holding(3_000, { started, release ->
                // As the indexer does: a @Synchronized store method around one write transaction.
                synchronized(store) {
                    val db = store.writableDatabase
                    db.beginTransaction()
                    try {
                        db.execSQL("UPDATE catalog SET state='running'")
                        started()
                        release.await(3, TimeUnit.SECONDS)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
            }) {
                // The last committed counts, read now; the uncommitted claim is not visible.
                assertEquals(VisualIndexProgress(queued = 40, running = 0, indexed = 0, skipped = 0),
                    store.progress("visual-a"))
                assertEquals(1, store.countsMade)
                assertNull(store.progress("visual-other"))
            }
        }
    }

    @Test fun faceStatusAndReferenceReadsDoNotWaitForALongWriterTransaction() {
        FaceIndexStore(app).use { store ->
            val one = IndexedMedia("synthetic-one", "r1")
            store.beginSnapshot("faces-a")
            store.stageBatch("faces-a", listOf(one, IndexedMedia("synthetic-two", "r1")))
            store.commitSnapshot("faces-a", "detector")
            val lease = requireNotNull(store.claim("faces-a", 1_000))
            assertTrue(store.complete(lease, List(2) { IndexedFaceBox(0f, 0f, 1f, 1f) }))
            val face = store.pendingFaceReviewPage("faces-a", limit = 1).single().observation.nativeFaceUid
            val progress = store.progress("faces-a")
            val counts = store.reviewCounts("faces-a")
            holding(3_000, { started, release ->
                // A publication part: the cluster writer keeps one write transaction open.
                val db = store.writableDatabase
                db.beginTransaction()
                try {
                    db.execSQL("UPDATE catalog SET attempts=attempts+1")
                    started()
                    release.await(3, TimeUnit.SECONDS)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }) {
                // People status's counts and Swap person's reference reads.
                assertEquals(progress, store.progress("faces-a"))
                assertEquals(counts, store.reviewCounts("faces-a"))
                assertEquals("faces-a", store.activeEpoch())
                assertNotNull(store.faceLocation("faces-a", face))
                assertEquals("UNREVIEWED", store.reviewObservationState("faces-a", face))
            }
        }
    }

    @Test fun aHeldHomeKeepsItsCoversForAMinuteAfterAQualityOnlyWrite() {
        assertTrue(heldHomeCoversCurrent(null, 5_000_000L))
        assertTrue(heldHomeCoversCurrent(1_000L, 1_000L))
        assertTrue(heldHomeCoversCurrent(1_000L, 1_000L + HOME_COVER_REFRESH_MS - 1))
        assertFalse(heldHomeCoversCurrent(1_000L, 1_000L + HOME_COVER_REFRESH_MS))
        // A backfill scores about one photo per second: within one refresh window the
        // held home is served, so a People read rebuilds the summary at most once a minute.
        val writes = (0 until 120).map { 10_000L + it * 1_000L }
        var staleSince: Long? = null
        var rebuilds = 0
        for (now in writes) {
            if (!heldHomeCoversCurrent(staleSince, now)) { rebuilds++; staleSince = null }
            if (staleSince == null) staleSince = now
        }
        assertEquals(1, rebuilds)
    }

    private fun row(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id",
        volumeName = "external_primary", isVideo = false, id = id,
        providerVersion = "synthetic-provider", generationModified = 10 + id,
        sizeBytes = 1_000L + id, modifiedAtSeconds = 1_700_000_000L, editorRevision = 0L,
        widthPixels = 1920, heightPixels = 1080, orientationDegrees = 0, durationMs = 0L)

    @Test fun aPersonAlbumChecksTheGrantPerWindowNotTwicePerPhoto() {
        val rows = List(2_000) { row(it + 1L) }
        val checks = AtomicInteger()
        var granted = true
        val directory = FaceAuthorizedMediaDirectory.build("grant-a", rows, { it }, { "grant-a" },
            { checks.incrementAndGet(); granted })
        val keys = rows.map { it.toDurableFaceKey() } +
            row(9_999).toDurableFaceKey() + // not in this grant
            rows[3].copy(sizeBytes = 1L).toDurableFaceKey() // another revision
        checks.set(0)
        val uris = directory.authorizedUris(keys)
        assertEquals(rows.map { it.uri } + listOf(null, null), uris)
        // Same answers as the per-photo gate.
        assertEquals(rows[7].uri, directory.authorizedUri(rows[7].toDurableFaceKey()))
        assertThrows(SecurityException::class.java) { directory.authorizedUri(row(9_999).toDurableFaceKey()) }
        val windows = keys.size / FaceAuthorizedMediaDirectory.CHECK_EVERY
        checks.set(0)
        directory.authorizedUris(keys)
        assertEquals(windows + 2, checks.get())
        assertTrue("was ${2 * keys.size} checks per album", checks.get() < 10)
        // A grant lost while the album resolves drops the whole answer.
        var budget = Int.MAX_VALUE
        val losing = FaceAuthorizedMediaDirectory.build("grant-b", rows, { it }, { "grant-b" },
            { budget-- > 0 })
        budget = 2 // the start and the first window pass; the grant is gone at the second
        assertThrows(SecurityException::class.java) { losing.authorizedUris(keys) }
        granted = false
        assertThrows(SecurityException::class.java) { directory.authorizedUris(keys.take(1)) }
    }

    /** #2608: the scene index keeps its queue as places in the library. */
    @Test fun aPlaceInTheLibraryLeadsBackToItsKey() {
        val rows = List(700) { at ->
            row(at + 1L).let { if (at % 9 == 4) it.copy(uri = it.uri.replace("images", "video"), isVideo = true) else it }
        }
        var granted = true
        val checks = AtomicInteger()
        val directory = FaceAuthorizedMediaDirectory.build("grant-a", rows, { it }, { "grant-a" },
            { checks.incrementAndGet(); granted })
        val keys = rows.map { it.toDurableFaceKey() }
        checks.set(0)
        val places = keys.map { directory.placeOf(it.canonicalMediaKey) }
        assertEquals("newest first is the order of the rows", rows.indices.toList(), places)
        assertEquals(rows.map { it.isVideo }, places.map(directory::isVideoAt))
        assertEquals("a place is no authority and asks none", 0, checks.get())
        assertEquals(-1, directory.placeOf(row(9_999).toDurableFaceKey().canonicalMediaKey))
        assertEquals(-1, directory.placeOf("not a key"))
        assertEquals(keys.subList(3, 67), directory.keysAt((3 until 67).toList()))
        assertEquals("one grant window for the whole step", 2, checks.get())
        granted = false
        assertThrows(SecurityException::class.java) { directory.keysAt(listOf(0)) }
    }

    @Test fun batchMatchesSingleAuthorizationAndKeepsInvalidRowsInPlace() {
        val first = row(1)
        val second = row(2)
        val directory = FaceAuthorizedMediaDirectory.build("a", listOf(first, second),
            { it }, { "a" }, { true })
        val key = first.toDurableFaceKey()
        // Change only the last hex digit, retaining the entire 44-bit search prefix.
        val full = key.canonicalMediaKey
        val last = if (full.last() == '0') "1" else "0"
        val collision = key.copy(canonicalMediaKey = full.dropLast(1) + last)
        val keys = listOf(key, key.copy(canonicalMediaKey = "malformed"), collision,
            first.copy(sizeBytes = 1L).toDurableFaceKey(), row(3).toDurableFaceKey(),
            second.toDurableFaceKey(), key)
        val singles = keys.map {
            try { directory.authorizedUri(it) } catch (_: SecurityException) { null }
        }
        assertEquals(listOf(first.uri, null, null, null, null, second.uri, first.uri), singles)
        assertEquals(singles, directory.authorizedUris(keys))
    }

    @Test fun scopeChecksBracketEachWindowIncludingTheShortTail() {
        val window = FaceAuthorizedMediaDirectory.CHECK_EVERY
        assertEquals(512, window)
        val photo = row(1)
        val key = photo.toDurableFaceKey()
        var resolved = 0
        val checks = mutableListOf<Int>()
        val directory = FaceAuthorizedMediaDirectory.build("a", listOf(photo),
            { resolved++; it }, { "a" }, { checks.add(resolved); true })
        for (size in listOf(0, 1, window - 1, window, window + 1, 2 * window, 2 * window + 3)) {
            resolved = 0
            checks.clear()
            assertEquals(List(size) { photo.uri }, directory.authorizedUris(List(size) { key }))
            assertEquals("size=$size", listOf(0) + (window until size step window) + size, checks)
        }
    }

    @Test fun revocationBetweenRecordsStopsBeforeTheNextWindow() {
        val window = FaceAuthorizedMediaDirectory.CHECK_EVERY
        val photos = List(window + 1) { row(it + 1L) }
        var granted = true
        var resolved = 0
        val directory = FaceAuthorizedMediaDirectory.build("a", photos,
            { resolved++; it }, { "a" }, { granted })
        resolved = 0
        val keys = photos.map { it.toDurableFaceKey() }
        val revoking = object : AbstractList<FaceMediaKey>() {
            override val size = keys.size
            override fun get(index: Int): FaceMediaKey {
                if (index == 1) granted = false
                return keys[index]
            }
        }
        assertThrows(SecurityException::class.java) { directory.authorizedUris(revoking) }
        assertEquals(window, resolved)
        assertThrows(SecurityException::class.java) { directory.authorizedUri(keys.first()) }
    }

    @Test fun finalCheckRejectsEpochAndProviderChangesAndPropagatesCancellation() {
        val photo = row(1)
        val key = photo.toDurableFaceKey()
        val keys = List(FaceAuthorizedMediaDirectory.CHECK_EVERY + 1) { key }
        var epoch = "a"
        var current = true
        var cancel = false
        val stopped = CancellationException("synthetic stop")
        var resolved = 0
        var onLast: () -> Unit = {}
        val directory = FaceAuthorizedMediaDirectory.build("a", listOf(photo),
            { if (++resolved == keys.size) onLast(); it }, { epoch },
            { if (cancel) throw stopped else current })

        assertEquals(listOf(photo.uri), directory.authorizedUris(listOf(key)))
        resolved = 0
        onLast = { current = false }
        assertThrows(SecurityException::class.java) { directory.authorizedUris(keys) }
        assertThrows(SecurityException::class.java) { directory.authorizedUri(key) }

        current = true
        resolved = 0
        onLast = { cancel = true }
        assertSame(stopped, assertThrows(CancellationException::class.java) { directory.authorizedUris(keys) })
        assertSame(stopped, assertThrows(CancellationException::class.java) { directory.authorizedUri(key) })

        cancel = false
        resolved = 0
        onLast = { epoch = "b" }
        assertThrows(SecurityException::class.java) { directory.authorizedUris(keys) }
        assertThrows(SecurityException::class.java) { directory.authorizedUri(key) }
        val changed = photo.copy(sizeBytes = 1L)
        val replacement = FaceAuthorizedMediaDirectory.build("b", listOf(changed),
            { it }, { epoch }, { true })
        val newKey = changed.toDurableFaceKey()
        assertThrows(SecurityException::class.java) { replacement.authorizedUri(key) }
        assertEquals(listOf(null, changed.uri), replacement.authorizedUris(listOf(key, newKey)))
    }

    @Test fun readStatsLineCarriesNumbersOnly() {
        val stats = PeopleReadStats()
        stats.homeServed(); stats.homeServed()
        stats.homeBuilt(1_200); stats.homeBuilt(300)
        stats.visualCounts(40)
        stats.reviewRead(3_100, followed = false); stats.reviewRead(20, followed = true); stats.reviewRead(9, followed = true)
        stats.reviewRead(700, followed = false, copied = true); stats.copyKept(30); stats.copyKept(12)
        stats.reviewLetGo()
        stats.answered(300); stats.answered(400)
        stats.togetherRead(540); stats.togetherRead(60)
        assertEquals("home served 2, rebuilt 2 (max 1200 ms, total 1500 ms); " +
            "visual counts 1 (max 40 ms, total 40 ms); " +
            "review read 2 (max 3100 ms), 1 from its copy (max 700 ms, 42 ms to keep it), followed 2 (max 20 ms), let go 1; answers 2 (max 400 ms, total 700 ms); " +
            "who is together 2 (max 540 ms)", stats.snapshot().line())
    }
}
