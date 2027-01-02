package nl.atlas.gallery

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import nl.atlas.gallery.featureface.CatalogueChanges
import nl.atlas.gallery.featureface.CatalogueDeltaResult
import nl.atlas.gallery.featureface.FaceAuthorizedMediaDirectory
import nl.atlas.gallery.featureface.FaceCatalogPublication
import nl.atlas.gallery.featureface.FaceCatalogPublisher
import nl.atlas.gallery.featureface.FaceInventoryDelta
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.StoredComparison
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualMoment
import nl.atlas.gallery.featurevisual.store.VisualMomentsWrite
import nl.atlas.gallery.featurevisual.store.VisualVectorWrite
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Random

/**
 * #1211: a publication that writes only the changed rows leaves both stores and
 * the directory exactly as a full restage of the same library would, whether
 * the changes come from two lists or from the stored rows (#2375). Random
 * libraries and scans; invented rows only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeopleChangedRowsTest {
    private val detector = "detector-1"
    private val model = "visual-1"
    private var nextId = 1L

    private fun record(random: Random, id: Long = nextId++): MediaRecord {
        val video = random.nextInt(6) == 0
        // Weak: no size known. Without a fixed volume a row has no identity at all.
        val weak = random.nextInt(12) == 0
        val volume = when (random.nextInt(14)) { 0 -> "external"; 1 -> "0000-0001"; else -> "external_primary" }
        val kind = if (video) "video" else "images"
        return MediaRecord(id, "content://media/$volume/$kind/media/$id", "synthetic-$id", "DCIM/Synthetic/",
            sizeBytes = if (weak) 0L else 1_000L + id,
            // Few capture times, so ties between rows are ordinary here.
            takenAtMillis = 1_700_000_000_000L + random.nextInt(8) * 1_000L, isVideo = video,
            durationMillis = if (video) 4_000L else 0L, modifiedAtSeconds = 1_700_000_000L,
            volumeName = volume, providerVersion = "synthetic-provider", generationModified = id,
            widthPixels = 480, heightPixels = 360)
    }

    private fun changed(random: Random, rows: List<MediaRecord>): List<MediaRecord> {
        val next = rows.toMutableList()
        repeat(random.nextInt(6)) {
            if (next.isEmpty() || random.nextInt(4) == 0) {
                next.add(random.nextInt(next.size + 1), record(random))
                return@repeat
            }
            val at = random.nextInt(next.size)
            val row = next[at]
            when (random.nextInt(6)) {
                0 -> next.removeAt(at)
                // A favourite: another generation, the same pixels.
                1 -> next[at] = row.copy(isFavorite = !row.isFavorite,
                    generationModified = row.generationModified + 1_000)
                // An edit.
                2 -> next[at] = row.copy(sizeBytes = row.sizeBytes + 7, modifiedAtSeconds = row.modifiedAtSeconds + 1,
                    generationModified = row.generationModified + 1_000)
                // Another capture time, with and without another generation.
                3 -> next[at] = row.copy(takenAtMillis = row.takenAtMillis + 500)
                4 -> next[at] = row.copy(takenAtMillis = row.takenAtMillis - 1_500,
                    generationModified = row.generationModified + 1_000)
                // Changed for the gallery only.
                else -> next[at] = row.copy(name = row.name + "x")
            }
        }
        return next
    }

    /**
     * Every row of every table, without rowids and in a fixed order. Not the scene search's own list
     * of what changed (#2322): that is about the way the rows were written, not about the rows.
     */
    private fun dump(db: SQLiteDatabase): Map<String, List<String>> {
        val tables = db.rawQuery("""SELECT name FROM sqlite_master WHERE type='table'
            AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata','scan_changes','scan_copy') ORDER BY name""", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        return tables.associateWith { table ->
            db.rawQuery("SELECT * FROM $table", null).use { c ->
                buildList {
                    while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { i ->
                        c.getColumnName(i) + "=" + when {
                            c.isNull(i) -> "null"
                            c.getType(i) == android.database.Cursor.FIELD_TYPE_BLOB -> c.getBlob(i).contentHashCode()
                            else -> c.getString(i)
                        }
                    })
                }.sorted()
            }
        }
    }

    /** What [write] would leave behind; the store is as before afterwards. */
    private fun <T> tried(store: SQLiteOpenHelper, write: () -> T): Pair<T, Map<String, List<String>>> {
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val result = write()
            return result to dump(db)
        } finally { db.endTransaction() }
    }

    private fun assertSame(step: Int, expected: Map<String, List<String>>, actual: Map<String, List<String>>) {
        assertEquals(expected.keys, actual.keys)
        for (table in expected.keys) assertEquals("step $step, table $table",
            expected.getValue(table).joinToString("\n"), actual.getValue(table).joinToString("\n"))
    }

    private fun publisher(store: FaceIndexStore) = FaceCatalogPublisher(store, { true }, { true },
        keepActiveReadable = true)

    private fun unit(random: Random) = FloatArray(SFaceModel.DIMENSION).also { it[random.nextInt(4)] = 1f }
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)

    /** Some scanning, grouping and naming, so rows are in every state a phone has them in. */
    private fun use(store: FaceIndexStore, epoch: String, random: Random, step: Int) {
        repeat(random.nextInt(8)) {
            val lease = store.claim(epoch, 1_000L) ?: return@repeat
            when (random.nextInt(8)) {
                0 -> assertTrue(store.fail(lease))
                1 -> assertTrue(store.skip(lease, "SYNTHETIC_SKIP"))
                2 -> Unit // still running when the library changes
                else -> {
                    val faces = random.nextInt(3)
                    assertTrue(store.completeEmbeddings(lease, List(faces) { box }, List(faces) { unit(random) },
                        SFaceModel.EMBEDDER_VERSION))
                }
            }
        }
        if (random.nextInt(3) == 0) return
        store.materializeClusters(epoch)
        val stored = store.peopleReview(epoch) ?: return
        val group = stored.clusters.unknownClusters.firstOrNull() ?: return
        val person = PersonKey("person-$step")
        val named = reviewPeopleCluster(
            PeopleClusterReviewState(epoch, stored.generation, stored.clusters, stored.names),
            PeopleReviewAction.NameCluster(group.id, person, "Synthetic $step")) ?: return
        assertNotNull(store.commitPeopleReview(epoch, stored.generation, named.clusters, named.names))
        assertTrue(store.setPersonCoverOverride(epoch, person, group.members.first().localHex))
        // The journal a changed detector leaves, for a row that is still current.
        store.writableDatabase.execSQL("""INSERT OR IGNORE INTO people_model_carry
            SELECT f.media_key,c.revision,c.detector_version,f.ordinal,f.l,f.t,f.r,f.b,f.frame_ms,?
            FROM faces f JOIN catalog c ON c.media_key=f.media_key LIMIT 2""", arrayOf(person.value))
    }

    private fun use(store: VisualIndexStore, epoch: String, random: Random) {
        val wanted = requireNotNull(store.queuedCandidates(epoch, random.nextInt(6) + 1))
        for (lease in store.claimAuthorized(epoch, model, wanted, 8)) when (random.nextInt(6)) {
            0 -> store.recordFailure(lease)
            1 -> Unit // still running when the library changes
            2 -> assertTrue(store.completeBatch(emptyList(), listOf(lease)))
            3 -> assertTrue(store.completeBatch(emptyList(), emptyList(),
                listOf(VisualMomentsWrite(lease, listOf(VisualMoment(0L, unit4(random)),
                    VisualMoment(900L, unit4(random)))))))
            else -> assertTrue(store.completeBatch(listOf(VisualVectorWrite(lease, unit4(random))), emptyList()))
        }
    }

    private fun unit4(random: Random) = FloatArray(4).also { it[random.nextInt(4)] = 1f }

    private fun build(epoch: String, rows: List<FaceVisibleMedia>, toCompare: Boolean = false) =
        FaceAuthorizedMediaDirectory.build(epoch, rows, { it }, { epoch }, { true }, toCompare = toCompare)

    private fun packed(directory: FaceAuthorizedMediaDirectory<*>): LongArray =
        directory.javaClass.getDeclaredField("packedIndex").apply { isAccessible = true }
            .get(directory) as LongArray

    @Test fun writingOnlyTheChangesLeavesBothStoresAsAFullRestageWould() {
        var updates = 0
        var pruned = 0
        for (seed in 1L..12L) {
            val random = Random(seed)
            nextId = 1
            val context = RuntimeEnvironment.getApplication()
            context.deleteDatabase("atlas_face_discovery.db")
            context.deleteDatabase("atlas_visual_index.db")
            FaceIndexStore(context).use { faces -> VisualIndexStore(context).use { visual ->
                var gallery = List(24) { record(random) }
                var before = newestFirst(MediaRecordFaceView(gallery))
                var epoch = "face-$seed-0"
                var publication: FaceCatalogPublication =
                    publisher(faces).publish(epoch, detector, before.asSequence())
                var directory = build(epoch, before)
                stage(visual, "visual-$epoch", before)
                for (step in 1..30) {
                    use(faces, epoch, random, step)
                    use(visual, "visual-$epoch", random)
                    gallery = changed(random, gallery)
                    val after = newestFirst(MediaRecordFaceView(gallery))
                    val next = "face-$seed-$step"
                    val delta = requireNotNull(FaceInventoryDelta.between(before, after))
                    val updated = requireNotNull(FaceAuthorizedMediaDirectory.update(directory, delta, next,
                        { next }, { true }))
                    val built = build(next, after, toCompare = random.nextBoolean())
                    assertArrayEquals("step $step: directory", packed(built), packed(updated))
                    after.mapNotNull { row -> row.durableFaceKeyOrNull()?.let { row to it } }.forEach { (row, key) ->
                        assertEquals(row, updated.authorizedSource(key))
                    }

                    val (expected, full) = tried(faces) {
                        publisher(faces).publish(next, detector, after.asSequence())
                    }
                    val previous = epoch
                    val (result, partial) = tried(faces) {
                        publisher(faces).publishChanges(previous, next, detector, delta, updated.mediaCount)
                    }
                    assertEquals(CatalogueDeltaResult.Committed, result)
                    assertSame(step, full, partial)
                    if (full.getValue("cluster_generation") != dump(faces.readableDatabase)
                            .getValue("cluster_generation")) pruned++
                    publication = delta.publicationAfter(next, publication)
                    assertEquals("step $step: provenance", expected, publication)

                    val visualFull = tried(visual) { stage(visual, "visual-$next", after) }.second
                    val (visualResult, visualPartial) = tried(visual) { change(visual, previous, next, delta, updated.mediaCount) }
                    assertEquals(CatalogueDeltaResult.Committed, visualResult)
                    assertSame(step, visualFull, visualPartial)

                    // A new process has no earlier list, only the stored rows; here five a page.
                    val stored = built.changesFrom { faces.storedCatalogue(previous, it)?.take(5) }
                        as StoredComparison.Changes
                    assertEquals("step $step", delta.goneKeys.toSet(), stored.goneKeys.toSet())
                    assertTrue("step $step", delta.changedMedia.toSet().containsAll(stored.changedMedia))
                    val (byRows, fromRows) = tried(faces) {
                        publisher(faces).publishChanges(previous, next, detector, stored, built.mediaCount)
                    }
                    assertEquals(CatalogueDeltaResult.Committed, byRows)
                    assertSame(step, full, fromRows)
                    assertEquals("step $step: provenance", expected, built.publication(detector))
                    val seen = built.changesFrom { visual.storedCatalogue("visual-$previous", it)?.take(5) }
                        as StoredComparison.Changes
                    val (visualByRows, visualFromRows) = tried(visual) { change(visual, previous, next, seen, built.mediaCount) }
                    assertEquals(CatalogueDeltaResult.Committed, visualByRows)
                    assertSame(step, visualFull, visualFromRows)

                    // Every way is the same, so the next step may build on any of them.
                    if (random.nextInt(4) == 0) {
                        publisher(faces).publish(next, detector, after.asSequence())
                        stage(visual, "visual-$next", after)
                    } else {
                        val rows = random.nextBoolean()
                        assertEquals(CatalogueDeltaResult.Committed, publisher(faces).publishChanges(
                            epoch, next, detector, if (rows) stored else delta, updated.mediaCount))
                        assertEquals(CatalogueDeltaResult.Committed,
                            change(visual, epoch, next, if (rows) seen else delta, updated.mediaCount))
                        updates++
                    }
                    directory = updated
                    before = after
                    epoch = next
                }
            } }
        }
        assertTrue("updates=$updates", updates > 200)
        assertTrue("the random changes never dropped a grouped face", pruned > 20)
    }

    private fun stage(store: VisualIndexStore, epoch: String, rows: List<FaceVisibleMedia>) {
        store.beginSnapshot(epoch, keepActiveReadable = true)
        rows.mapNotNull { it.durableFaceKeyOrNull() }.map { VisualMedia(it.canonicalMediaKey, it.sourceRevision) }
            .chunked(7).forEach { store.stageBatch(epoch, it) }
        store.commitSnapshot(epoch, model, 4)
    }

    private fun change(store: VisualIndexStore, previous: String, epoch: String,
                       delta: CatalogueChanges, rows: Int) =
        store.commitChanges("visual-$previous", "visual-$epoch", model, 4,
            delta.changedMedia.map { VisualMedia(it.key, it.revision) }, delta.goneKeys, rows)

    // ---- when the changes may not be used ----

    private fun photo(id: Long, taken: Long = 1_700_000_000_000L + id) = MediaRecord(id,
        "content://media/external_primary/images/media/$id", "synthetic-$id", "DCIM/Synthetic/",
        sizeBytes = 1_000L + id, takenAtMillis = taken, isVideo = false,
        modifiedAtSeconds = 1_700_000_000L, volumeName = "external_primary",
        providerVersion = "synthetic-provider", generationModified = id,
        widthPixels = 480, heightPixels = 360)
    private fun view(vararg rows: MediaRecord) = newestFirst(MediaRecordFaceView(rows.toList()))

    @Test fun aReadingWithTheSameRowsIsUnchangedAndKeepsTheIndex() {
        val before = view(photo(1), photo(2), photo(3))
        // New objects, and a favourite flag alone: nothing a catalogue holds.
        val after = view(photo(3), photo(1).copy(isFavorite = true), photo(2))
        val delta = requireNotNull(FaceInventoryDelta.between(before, after))
        assertTrue(delta.unchanged)
        assertEquals(faceInventoryDigest(before), faceInventoryDigest(after))
        val directory = build("a", before)
        val updated = requireNotNull(FaceAuthorizedMediaDirectory.update(directory, delta, "a", { "a" }, { true }))
        assertTrue("no index is copied", packed(directory) === packed(updated))
    }

    @Test fun rowsInAnotherOrderAreNotCalledUnchanged() {
        // One capture time and id on two volumes: only the position orders them.
        val primary = photo(7)
        val card = primary.copy(uri = "content://media/0000-0001/images/media/7", volumeName = "0000-0001")
        val before = view(primary, card)
        val after = view(card, primary)
        val delta = requireNotNull(FaceInventoryDelta.between(before, after))
        assertEquals(0, delta.changedRows)
        assertFalse("the stored digest is of the other order", delta.unchanged)
        assertArrayEquals(packed(build("a", after)), packed(requireNotNull(
            FaceAuthorizedMediaDirectory.update(build("a", before), delta, "a", { "a" }, { true }))))
    }

    @Test fun oneItemListedTwiceIsLeftToTheFullBuild() {
        val before = view(photo(1), photo(2))
        val after = view(photo(1), photo(2), photo(2))
        val delta = requireNotNull(FaceInventoryDelta.between(before, after))
        assertNull(FaceAuthorizedMediaDirectory.update(build("a", before), delta, "a", { "a" }, { true }))
        // And back: the index with a repeated row is not a base for changes.
        val back = requireNotNull(FaceInventoryDelta.between(after, before))
        assertNull(FaceAuthorizedMediaDirectory.update(build("a", after), back, "a", { "a" }, { true }))
    }

    @Test fun aReachedCapOrTooManyChangesNeedAFullRestage() {
        val rows = Array(6) { photo(it + 1L) }
        val five = view(*rows.copyOf(5).requireNoNulls())
        val six = view(*rows)
        assertNotNull(FaceInventoryDelta.between(five, six, maxPhotoRows = 6))
        assertNull(FaceInventoryDelta.between(five, six, maxPhotoRows = 5))
        assertNull(FaceInventoryDelta.between(six, five, maxPhotoRows = 5))
        assertNotNull(FaceInventoryDelta.between(view(), six, maxChangedRows = 6))
        assertNull(FaceInventoryDelta.between(view(), six, maxChangedRows = 5))
        val videos = view(photo(1), photo(2).copy(isVideo = true, uri = "content://media/external_primary/video/media/2"))
        assertNotNull(FaceInventoryDelta.between(videos, videos, maxVideoRows = 1))
        assertNull(FaceInventoryDelta.between(videos, videos, maxVideoRows = 0))
        // Everything on one capture time and id cannot be paired off cheaply.
        val tied = view(*Array(100) { photo(1).copy(generationModified = it + 1L) })
        assertNull(FaceInventoryDelta.between(tied, tied))
    }

    @Test fun theStoredRowsSayWhyTheyCannotBeComparedWith() {
        FaceIndexStore(RuntimeEnvironment.getApplication()).use { faces ->
            publisher(faces).publish("one", detector, view(photo(1), photo(2), photo(3)).asSequence())
            var quick = false
            fun compare(most: Int, vararg rows: MediaRecord, epoch: String = "one") =
                build("a", view(*rows), quick).changesFrom(most) { faces.storedCatalogue(epoch, it) }
            fun differ(most: Int, vararg rows: MediaRecord) =
                (compare(most, *rows) as? StoredComparison.Changes)?.let { it.goneKeys.size to it.changedMedia.size }
            quick = true
            assertEquals(0 to 0, differ(0, photo(1), photo(2), photo(3)))
            assertEquals(1 to 2, differ(3, photo(2).copy(sizeBytes = 5L), photo(3), photo(4)))
            quick = false
            assertEquals(0 to 0, differ(0, photo(1), photo(2), photo(3)))
            // Gone, stored differently and new rows count alike.
            assertEquals(1 to 2, differ(3, photo(2).copy(sizeBytes = 5L), photo(3), photo(4)))
            assertNull(differ(2, photo(2).copy(sizeBytes = 5L), photo(3), photo(4)))
            assertNull(differ(0, photo(1), photo(2)))
            var pages = 0
            build("a", view()).changesFrom(1) { pages++; faces.storedCatalogue("one", it)?.take(1) }
            assertEquals("nothing is read past the limit", 2, pages)
            fun reason(found: StoredComparison) = (found as StoredComparison.Unknown).reason
            assertEquals("more than 2 rows differ", reason(compare(2)))
            assertEquals("the stored catalogue or the grant changed meanwhile",
                reason(compare(9, photo(1), epoch = "older")))
            assertEquals("1 rows name media listed before", reason(compare(9, photo(1), photo(1))))
        }
    }

    @Test fun aDirectoryFollowsOnlyTheScopeItIsGiven() {
        val before = view(photo(1), photo(2))
        val after = view(photo(2), photo(3))
        val delta = requireNotNull(FaceInventoryDelta.between(before, after))
        var live = "new"
        var granted = true
        val old = build("old", before)
        val updated = requireNotNull(FaceAuthorizedMediaDirectory.update(old, delta, "new", { live }, { granted }))
        val gone = requireNotNull(before.single { it.id == 1L }.durableFaceKeyOrNull())
        val kept = requireNotNull(before.single { it.id == 2L }.durableFaceKeyOrNull())
        val added = requireNotNull(after.single { it.id == 3L }.durableFaceKeyOrNull())
        assertEquals(listOf(null, before.single { it.id == 2L }.uri, after.single { it.id == 3L }.uri),
            updated.authorizedUris(listOf(gone, kept, added)))
        assertFalse(updated.sourceRevisionCurrent(gone))
        granted = false
        assertFalse(updated.sourceRevisionCurrent(kept))
        granted = true
        live = "newer"
        assertFalse(updated.sourceRevisionCurrent(kept))
        val next = updated.forEpoch("newer", { live }, { granted })
        assertTrue(next.sourceRevisionCurrent(kept))
        assertFalse(updated.sourceRevisionCurrent(kept))
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            updated.forEpoch("other", { live }, { granted })
        }
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            FaceAuthorizedMediaDirectory.update(old, delta, "new", { live }, { granted })
        }
        // Built from another list object: not this one's base.
        assertNull(FaceAuthorizedMediaDirectory.update(build("old", view(photo(1), photo(2))),
            delta, "newer", { live }, { granted }))
    }

    @Test fun accessLostBeforeOrDuringTheWriteLeavesNothingReadable() {
        val context = RuntimeEnvironment.getApplication()
        val before = view(photo(1), photo(2))
        val delta = requireNotNull(FaceInventoryDelta.between(before, view(photo(2), photo(3))))
        FaceIndexStore(context).use { faces ->
            for (lostAt in 1..2) {
                publisher(faces).publish("one-$lostAt", detector, before.asSequence())
                var asked = 0
                val losing = FaceCatalogPublisher(faces, { ++asked < lostAt }, { true }, keepActiveReadable = true)
                org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                    losing.publishChanges("one-$lostAt", "two-$lostAt", detector, delta, 2)
                }
                assertEquals(lostAt, asked)
                assertNull("lost at check $lostAt", faces.activeEpoch())
            }
        }
    }

    @Test fun peopleAreOnlyWorkedOutAgainWhenAFaceOrAChoiceIsLost() {
        val context = RuntimeEnvironment.getApplication()
        val rows = view(photo(1), photo(2), photo(3), photo(4))
        FaceIndexStore(context).use { faces ->
            fun key(id: Long) = requireNotNull(rows.single { it.id == id }.durableFaceKeyOrNull())
            fun groups() = dump(faces.readableDatabase).getValue("cluster_generation")
            publisher(faces).publish("one", detector, rows.asSequence())
            while (true) {
                val lease = faces.claim("one", 1_000L) ?: break
                // A face in photos 1 and 2, none in 3 and 4.
                val found = lease.media.key in setOf(key(1).canonicalMediaKey, key(2).canonicalMediaKey)
                assertTrue(faces.completeEmbeddings(lease, if (found) listOf(box) else emptyList(),
                    if (found) listOf(unit(Random(1))) else emptyList(), SFaceModel.EMBEDDER_VERSION))
            }
            assertTrue(faces.materializeClusters("one"))
            // A photo without a face that a person was given as cover, by hand or by an older detector.
            faces.writableDatabase.execSQL("""INSERT INTO people_model_carry(media_key,revision,
                detector_version,ordinal,l,t,r,b,frame_ms,person_key)
                VALUES(?,?,?,0,0.1,0.2,0.5,0.8,NULL,'person-1')""",
                arrayOf(key(4).canonicalMediaKey, key(4).sourceRevision, detector))
            val before = groups()
            var step = 0
            fun without(id: Long): List<String> {
                val delta = requireNotNull(FaceInventoryDelta.between(rows, newestFirst(MediaRecordFaceView(
                    listOf(photo(1), photo(2), photo(3), photo(4)).filter { it.id != id }))))
                val next = "without-$id-${step++}"
                val full = tried(faces) { publisher(faces).publish(next, detector, delta.after.asSequence()); groups() }
                val partial = tried(faces) {
                    assertEquals(CatalogueDeltaResult.Committed,
                        publisher(faces).publishChanges("one", next, detector, delta, 3)); groups() }
                assertSame(step, full.second, partial.second)
                return partial.first
            }
            assertEquals("no face lost: the groups stand", before, without(3))
            assertFalse("a face lost", before == without(1))
            assertFalse("a choice lost", before == without(4))
        }
    }

    @Test fun aStoreThatHoldsAnotherCatalogueRefusesAndKeepsEverything() {
        val context = RuntimeEnvironment.getApplication()
        val before = view(photo(1), photo(2), photo(3))
        val after = view(photo(2), photo(3), photo(4))
        val delta = requireNotNull(FaceInventoryDelta.between(before, after))
        FaceIndexStore(context).use { faces -> VisualIndexStore(context).use { visual ->
            publisher(faces).publish("one", detector, before.asSequence())
            stage(visual, "visual-one", before)
            assertEquals(3, faces.storedCatalogue("one", 0L)?.size)
            assertEquals(3, visual.storedCatalogue("visual-one", 0L)?.size)
            assertNull(faces.storedCatalogue("older", 0L))
            assertNull(visual.storedCatalogue("visual-older", 0L))
            fun refused(reason: String, previous: String = "one", next: String = "two",
                        by: String = detector, rows: Int = 3, visualToo: Boolean = true) {
                val stored = dump(faces.readableDatabase)
                val seen = dump(visual.readableDatabase)
                val face = publisher(faces).publishChanges(previous, next, by, delta, rows)
                assertTrue("$face", face is CatalogueDeltaResult.Refused && reason in face.reason)
                assertSame(0, stored, dump(faces.readableDatabase))
                if (visualToo) {
                    val result = change(visual, previous, next, delta, rows)
                    assertTrue("$result", result is CatalogueDeltaResult.Refused && reason in result.reason)
                }
                assertSame(0, seen, dump(visual.readableDatabase))
            }
            refused("the readable epoch is", previous = "older")
            refused("was used before", next = "one")
            refused("made by detector", by = "detector-2", visualToo = false)
            refused("holds 3 rows, not 4", rows = 4)
            faces.beginSnapshot("staging", keepActiveReadable = true)
            visual.beginSnapshot("visual-staging", keepActiveReadable = true)
            refused("is staging")
            // The same change once more: that catalogue already lost photo 1.
            publisher(faces).publish("three", detector, after.asSequence())
            stage(visual, "visual-three", after)
            val stored = dump(faces.readableDatabase) + dump(visual.readableDatabase)
            val again = listOf(publisher(faces).publishChanges("three", "four", detector, delta, 3),
                change(visual, "three", "four", delta, 3))
            assertTrue("$again", again.all { it is CatalogueDeltaResult.Refused })
            assertSame(0, stored, dump(faces.readableDatabase) + dump(visual.readableDatabase))
        } }
    }
}
