package nl.atlas.gallery.featurecollections

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionsFixtures.FULL
import nl.atlas.gallery.featurecollections.CollectionsFixtures.PRIMARY
import nl.atlas.gallery.featurecollections.CollectionsFixtures.VERSION_B
import nl.atlas.gallery.featurecollections.CollectionsFixtures.fingerprint
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** ORG-1 (#1567): the runtime resolves per catalogue, fences snapshots and reads only album members. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CollectionsRuntimeTest {
    private class FakeEnvironment : CollectionsEnvironment {
        var exists = true
        var opened = 0
        var mayRead = true
        /** Record id to content seed; absent = unreadable. */
        val bytes = HashMap<Long, Long>()
        val reads = ArrayList<Long>()
        /** Real bytes by record id, for tests that write over a photo; wins over [bytes]. */
        val files = HashMap<Long, ByteArray>()
        var view = MediaByteView.REDACTED
        /** What a redacted read of a file hands out. */
        var redact: (ByteArray) -> ByteArray = { it }
        private fun sample(id: Long, view: MediaByteView) = files[id]?.let {
            MediaFingerprinter.of(if (view == MediaByteView.REDACTED) redact(it) else it, view)
        }
        val ledger by lazy { CollectionLedger(RuntimeEnvironment.getApplication(), name = null) }
        override fun ledgerExists() = exists
        override fun openLedger(): CollectionLedger { opened++; return ledger }
        override fun currentView() = view
        override fun fingerprint(record: MediaRecord, view: MediaByteView, checkActive: () -> Unit): MediaFingerprint? {
            reads.add(record.id)
            return sample(record.id, view)?.takeIf { it.sizeBytes == record.sizeBytes }
                ?: bytes[record.id]?.let { fingerprint(it, record.sizeBytes, view) }
        }
        override fun fingerprint(uri: String, view: MediaByteView) = sample(uri.substringAfterLast('/').toLong(), view)
        override fun mayReadInBackground() = mayRead
        override fun elapsedMillis() = 0L
    }

    private lateinit var environment: FakeEnvironment
    private lateinit var scope: CoroutineScope
    private lateinit var runtime: CollectionsRuntime

    @Before fun setUp() {
        environment = FakeEnvironment()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        runtime = CollectionsRuntime(environment, scope, Dispatchers.Unconfined, batchSize = 4, pauseMillis = 0)
    }

    @After fun tearDown() { scope.cancel(); runtime.close() }

    private fun catalogue(records: List<MediaRecord>, scope: MediaCatalogueScope = FULL) =
        CollectionsCatalogue(Any(), 1L, records, scope)

    private fun refresh(catalogue: CollectionsCatalogue) = runBlocking {
        runtime.refresh(catalogue)
        runtime.awaitBackground()
    }

    @Test
    fun withoutAnyAlbumNothingIsOpenedOrRead() {
        environment.exists = false
        assertNull("not looked yet", runtime.noneFor.value)
        val catalogue = catalogue(listOf(photo(1), photo(2)))
        refresh(catalogue)
        assertEquals(0, environment.opened)
        assertTrue(environment.reads.isEmpty())
        assertNull(runtime.snapshot.value)
        assertSame("and it says for which library", catalogue.source, runtime.noneFor.value)
    }

    @Test
    fun aSnapshotIsOnlyEverShownForTheCatalogueItWasComputedFrom() {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        val records = listOf(photo(1), photo(2))
        ledger.add(album.id, records, 2)
        val first = catalogue(records)
        refresh(first)
        val snapshot = assertNotNull(runtime.snapshot.value).let { runtime.snapshot.value!! }
        assertSame(snapshot, snapshot.takeIfFor(first.source))
        assertNull(snapshot.takeIfFor(catalogue(records).source))
        assertNull(snapshot.takeIfFor(null))
        assertEquals(listOf(1L, 2L), snapshot.views.getValue(album.id).records.map { it.id })
    }

    @Test
    fun moveTrashAndRestoreFollowTheAlbumWithoutCopying() {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        ledger.add(album.id, listOf(photo(1), photo(2)), 2)

        // Photo 1 moved to another folder by a file manager; photo 2 went to Trash.
        refresh(catalogue(listOf(photo(1, folder = "Pictures/Moved/"))))
        val after = runtime.snapshot.value!!.views.getValue(album.id)
        assertEquals(listOf("Pictures/Moved/"), after.records.map { it.relativePath })
        assertEquals(1, after.missing)
        assertEquals(2, after.total)

        refresh(catalogue(listOf(photo(1, folder = "Pictures/Moved/"), photo(2))))
        val restored = runtime.snapshot.value!!.views.getValue(album.id)
        assertEquals(listOf(1L, 2L), restored.records.map { it.id })
        assertEquals(0, restored.missing)
        assertEquals(0, runtime.diagnostics().unresolved.values.sum())
    }

    @Test
    fun fingerprintsAreTakenForAlbumMembersOnlyInSmallBatches() {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        val library = (1L..200L).map { photo(it) }
        ledger.add(album.id, library.take(6), 2)
        library.forEach { environment.bytes[it.id] = it.id }
        refresh(catalogue(library))
        assertEquals((1L..6L).toList(), environment.reads.sorted())
        assertTrue(ledger.refsToSample(MediaByteView.REDACTED, 10).isEmpty())
        assertEquals(6, runtime.diagnostics().fingerprintsTaken)
        assertEquals(0, runtime.diagnostics().withoutFingerprint)

        // Second publication of the same library: nothing left to read.
        environment.reads.clear()
        refresh(catalogue(library))
        assertTrue(environment.reads.isEmpty())

        // An album change reads only the photo it adds, not the members already there.
        runBlocking { runtime.edit { it.add(album.id, listOf(library[6]), 3) } }
        runBlocking { runtime.awaitBackground() }
        assertEquals(listOf(7L), environment.reads)

        // One member's row changed: only that photo is checked, before it is shown.
        environment.reads.clear()
        environment.mayRead = false
        refresh(catalogue(library.map { if (it.id == 3L) it.copy(generationModified = 900) else it }))
        assertEquals(listOf(3L), environment.reads)
        assertEquals(7, runtime.snapshot.value!!.views.getValue(album.id).records.size)
        assertEquals(0, runtime.diagnostics().replacedFound)
    }

    @Test
    fun noBackgroundReadsWhenNotAllowed() {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        ledger.add(album.id, listOf(photo(1)), 2)
        environment.bytes[1L] = 1L
        environment.mayRead = false
        refresh(catalogue(listOf(photo(1))))
        assertTrue(environment.reads.isEmpty())
        assertEquals(1, runtime.diagnostics().withoutFingerprint)
        assertEquals(listOf(1L), runtime.snapshot.value!!.views.getValue(album.id).records.map { it.id })
    }

    @Test
    fun anUnreadableFileIsCountedAndNotRetriedInALoop() {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        ledger.add(album.id, listOf(photo(1), photo(2)), 2)
        environment.bytes[2L] = 2L
        refresh(catalogue(listOf(photo(1), photo(2))))
        assertEquals(listOf(1L, 2L), environment.reads.sorted())
        assertEquals(1, runtime.diagnostics().fingerprintFailures)
        assertEquals(1, runtime.diagnostics().withoutFingerprint)
    }

    @Test
    fun otherBytesAtAConfirmedPathBecomeAChoiceAndStaySoUntilProven() {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        val original = photo(5)
        val refId = ledger.add(album.id, listOf(original), 2).refIds.single()
        assertTrue(ledger.setFingerprint(refId, fingerprint(55, original.sizeBytes)))

        // Provider rebuilt: row 5 now holds a different file with the same folder, name, size and date.
        val impostor = photo(5, size = original.sizeBytes, taken = original.takenAtMillis, version = VERSION_B)
        environment.bytes[5L] = 99L
        environment.mayRead = false
        runBlocking { runtime.refresh(catalogue(listOf(impostor))) }
        val view = runtime.snapshot.value!!.views.getValue(album.id)
        assertTrue(view.records.isEmpty())
        assertEquals(1, view.needsChoice)
        assertEquals(listOf(5L), environment.reads)
        assertEquals(1, runtime.diagnostics().replacedFound)
        environment.mayRead = true
        assertEquals(MediaRefReason.REPLACED_AT_PATH, ledger.ref(refId)!!.reason)

        // Next publication: still not shown, the impostor's row and path are byte-checked.
        refresh(catalogue(listOf(impostor)))
        assertTrue(runtime.snapshot.value!!.views.getValue(album.id).records.isEmpty())
        assertEquals("counted once", 1, runtime.diagnostics().replacedFound)

        // The real photo turns up elsewhere: found by its bytes.
        val real = photo(40, name = "IMG_5.jpg", folder = "Pictures/Kept/", size = original.sizeBytes,
            taken = original.takenAtMillis, version = VERSION_B)
        environment.bytes[40L] = 55L
        refresh(catalogue(listOf(impostor, real)))
        assertEquals(listOf(40L), runtime.snapshot.value!!.views.getValue(album.id).records.map { it.id })
        assertEquals(MediaRefState.LIVE, ledger.ref(refId)!!.state)
    }

    @Test
    fun weakResetAndGrantChangesAreVisibleAtFirstPublicationAndAfterBackground() = runBlocking {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        val original = photo(5, source = nl.atlas.gallery.MediaDateSource.MODIFIED)
        ledger.add(album.id, listOf(original), 2)
        val replacement = original.copy(providerVersion = VERSION_B)
        environment.bytes[5L] = 99L
        val limited = FULL.copy(fullAccess = false)
        for ((access, reason) in listOf(
            limited.copy(mountedVolumes = emptySet()) to MediaRefReason.VOLUME_NOT_MOUNTED,
            limited to MediaRefReason.ACCESS_LIMITED,
            FULL to MediaRefReason.REPLACED_AT_PATH
        )) {
            runtime.refresh(catalogue(listOf(replacement), access))
            val view = runtime.snapshot.value!!.views.getValue(album.id)
            assertTrue(view.records.isEmpty())
            assertEquals(1, view.total)
            assertEquals(if (access.fullAccess) 0 else 1, view.inaccessible)
            val stored = ledger.refs().single()
            assertEquals(reason, stored.reason)
            assertEquals(mapOf("${stored.state}/$reason" to 1), runtime.diagnostics().unresolved)
            runtime.awaitBackground()
            assertEquals(view, runtime.snapshot.value!!.views.getValue(album.id))
            assertTrue(environment.reads.isEmpty())
        }
    }

    private fun screenshot(id: Long) = photo(id, source = nl.atlas.gallery.MediaDateSource.MODIFIED)

    private fun albumOf(records: List<MediaRecord>): Long = runBlocking {
        runtime.edit { ledger -> ledger.createList("Trip", 1).id.also { ledger.add(it, records, 2) } }
            .also { runtime.awaitBackground() }
    }!!

    private fun shownIn(album: Long) = runtime.snapshot.value!!.views.getValue(album).records.map { it.id }

    /** Android 10 has no row generation, so records carry 0 and the bytes are the only proof. */
    @Test
    fun onAndroid10AScreenshotAddedToAnAlbumStaysInIt() {
        val records = (1L..20L).map { screenshot(it).copy(generationModified = 0) }
        records.forEach { environment.bytes[it.id] = it.id }
        environment.mayRead = false
        refresh(catalogue(records))
        val album = albumOf(records)
        assertEquals(records.map { it.id }, shownIn(album))
        refresh(catalogue(records))
        assertEquals(records.map { it.id }, shownIn(album))
        assertEquals(20, runtime.diagnostics().fingerprintsTaken)

        // Another file in the same row is still not the photo.
        environment.bytes[1L] = 99L
        refresh(catalogue(records))
        assertEquals(records.drop(1).map { it.id }, shownIn(album))
    }

    @Test
    fun onAndroid10APhotoTakenOutOfALivingAlbumStaysOut() {
        val record = screenshot(1).copy(generationModified = 0)
        environment.bytes[1L] = 1L
        refresh(catalogue(listOf(record)))
        val album = runBlocking {
            runtime.edit { ledger -> ledger.createLiving("Screens", LivingRule(), 1).id
                .also { ledger.exclude(it, listOf(record), 2) } }
        }!!
        refresh(catalogue(listOf(record)))
        assertEquals(listOf(1L),
            runtime.snapshot.value!!.living.getValue(album).excluded.records.map { it.id })
    }

    @Test
    fun aPhotoThatCannotBeSampledSaysSoInsteadOfReplaced() {
        val record = screenshot(1).copy(generationModified = 0)
        refresh(catalogue(listOf(record)))
        val album = albumOf(listOf(record))
        repeat(2) {
            assertTrue(shownIn(album).isEmpty())
            assertEquals(MediaRefReason.NEVER_SAMPLED, environment.ledger.refs().single().reason)
            assertEquals(0, runtime.diagnostics().replacedFound)
            refresh(catalogue(listOf(record)))
        }
        assertEquals(1, runtime.diagnostics().fingerprintFailures)
    }

    /** Android 11 and later: a heart moves the generation before the background took its sample. */
    @Test
    fun aHeartBeforeTheFirstBackgroundSampleKeepsAScreenshotInItsAlbum() {
        val record = screenshot(1)
        environment.bytes[1L] = 1L
        environment.mayRead = false
        refresh(catalogue(listOf(record)))
        val album = albumOf(listOf(record))
        val hearted = catalogue(listOf(record.copy(generationModified = 900)))
        refresh(hearted)
        assertEquals(listOf(1L), shownIn(album))
    }

    /** What Android hands out without the media-location permission: the tag byte of a photo with a location is blank. */
    private fun located(id: Long) = ByteArray(600) { (it * 7 + id).toByte() }.also { it[10] = 1 }
    private fun blankLocation() { environment.redact = { bytes -> bytes.copyOf().also { it[10] = 0 } } }

    @Test
    fun theLocationPermissionNeverTakesPhotosOutOfAnAlbum() {
        for (generation in listOf(0L, 5L)) for (weakDate in listOf(false, true)) for (granted in listOf(true, false)) {
            tearDown(); setUp()
            blankLocation()
            val case = "generation $generation weakDate $weakDate granted $granted"
            val (before, after) = if (granted) MediaByteView.REDACTED to MediaByteView.ORIGINAL
                else MediaByteView.ORIGINAL to MediaByteView.REDACTED
            environment.view = before
            environment.files[1] = located(1)
            val record = (if (weakDate) screenshot(1) else photo(1)).copy(sizeBytes = 600, generationModified = generation)
            refresh(catalogue(listOf(record)))
            val album = albumOf(listOf(record))
            refresh(catalogue(listOf(record)))
            assertEquals(case, before, environment.ledger.refs().single().ref.fingerprint!!.view)

            environment.view = after
            environment.mayRead = false
            refresh(catalogue(listOf(record)))
            assertEquals(case, listOf(1L), shownIn(album))
            // A heart moves only the generation, here before any new sample was taken.
            val hearted = record.copy(generationModified = if (generation == 0L) 0 else 900)
            refresh(catalogue(listOf(hearted)))
            assertEquals("$case, heart", listOf(1L), shownIn(album))

            // The background takes the new sample, and that one tells a replacement apart again.
            environment.mayRead = true
            refresh(catalogue(listOf(hearted)))
            assertEquals(case, after, environment.ledger.refs().single().ref.fingerprint!!.view)
            environment.files[1] = located(2)
            refresh(catalogue(listOf(hearted.copy(generationModified = if (generation == 0L) 0 else 901))))
            assertTrue("$case, replaced", shownIn(album).isEmpty())
        }
    }

    /** Back to schema 2 as it was, then the app's own update. */
    private fun updateFromSchema2() {
        val db = environment.ledger.writableDatabase
        for (column in listOf("installation", "bound_generation", "bound_modified", "own_algorithm", "own_view",
            "own_size", "own_sha256", "live_before_update")) db.execSQL("ALTER TABLE refs DROP COLUMN $column")
        environment.ledger.onUpgrade(db, 2, 3)
    }

    /** Photos 1 (camera date) and 2 (none) carry location, 3 does not; the permission changed before the update. */
    private fun updatedAlbum(): Pair<Long, List<MediaRecord>> {
        blankLocation()
        val records = listOf(photo(1), screenshot(2), screenshot(3)).map { it.copy(sizeBytes = 600) }
        environment.files[1] = located(1)
        environment.files[2] = located(2)
        environment.files[3] = ByteArray(600) { (it * 3).toByte() }.also { it[10] = 0 }
        refresh(catalogue(records))
        val album = albumOf(records)
        refresh(catalogue(records))
        updateFromSchema2()
        environment.view = MediaByteView.ORIGINAL
        return album to records
    }

    private fun waiting() = environment.ledger.refs().filter { it.liveBeforeUpdate }.map { it.ref.row.mediaId }

    @Test
    fun anUpdatedLedgerSurvivesAnEarlierPermissionChange() {
        val (album, records) = updatedAlbum()
        assertEquals(listOf(1L, 2L, 3L), waiting())
        repeat(2) {
            refresh(catalogue(records))
            assertEquals(listOf(1L, 2L, 3L), shownIn(album))
            assertTrue(waiting().isEmpty())
        }
    }

    @Test
    fun anUpdateWaitsForAccessAndStorageBeforeItsOneLook() {
        val (album, records) = updatedAlbum()
        val none = MediaCatalogueScope(emptySet(), fullAccess = true)
        val limited = MediaCatalogueScope(FULL.mountedVolumes, fullAccess = false)
        for ((access, reason) in listOf(none to MediaRefReason.VOLUME_NOT_MOUNTED,
            limited to MediaRefReason.ACCESS_LIMITED)) {
            runBlocking { runtime.refresh(catalogue(emptyList(), access)); runtime.awaitBackground() }
            assertTrue(shownIn(album).isEmpty())
            assertEquals(setOf(reason), environment.ledger.refs().map { it.reason }.toSet())
            assertEquals(listOf(1L, 2L, 3L), waiting())
        }
        refresh(catalogue(records))
        assertEquals(listOf(1L, 2L, 3L), shownIn(album))
    }

    /** The mark is for the photo that was there, once: a file that changed is a choice, also when it looks right later. */
    @Test
    fun anUpdateHoldsNoChangedFileAndLooksOnlyOnce() {
        val (album, records) = updatedAlbum()
        environment.files[1] = located(8)
        environment.files[2] = located(9)
        val changed = listOf(records[0].copy(takenAtMillis = records[0].takenAtMillis + 5_000),
            records[1].copy(takenAtMillis = records[1].takenAtMillis + 5_000), records[2])
        refresh(catalogue(changed))
        assertEquals(listOf(3L), shownIn(album))
        assertTrue(waiting().isEmpty())
        refresh(catalogue(records))
        assertEquals(listOf(3L), shownIn(album))
    }

    /** A date read from the file name repeats the name: with location tags and no other date it stays a choice. */
    @Test
    fun anUpdateDoesNotHoldALocatedPhotoDatedOnlyByItsName() {
        blankLocation()
        val record = photo(1, source = nl.atlas.gallery.MediaDateSource.FILENAME_TIMESTAMP).copy(sizeBytes = 600)
        environment.files[1] = located(1)
        refresh(catalogue(listOf(record)))
        val album = albumOf(listOf(record))
        refresh(catalogue(listOf(record)))
        updateFromSchema2()
        environment.view = MediaByteView.ORIGINAL
        refresh(catalogue(listOf(record)))
        assertTrue(shownIn(album).isEmpty())
        assertEquals(1, runtime.snapshot.value!!.views.getValue(album).total)
    }

    @Test
    fun aPermissionChangeProvesNothingForAChangedFileACopyOrAReplacedMember() {
        blankLocation()
        environment.files[1] = located(1)
        val record = photo(1).copy(sizeBytes = 600)
        refresh(catalogue(listOf(record)))
        val album = albumOf(listOf(record))
        refresh(catalogue(listOf(record)))

        // Same size and date, but the file was written again.
        environment.view = MediaByteView.ORIGINAL
        environment.mayRead = false
        environment.files[1] = located(2)
        refresh(catalogue(listOf(record.copy(generationModified = 900, modifiedAtSeconds = record.modifiedAtSeconds + 5))))
        assertTrue(shownIn(album).isEmpty())
        // Being set aside is not undone by the catalogue looking right again.
        refresh(catalogue(listOf(record)))
        assertTrue(shownIn(album).isEmpty())
        // A copy with blanked tags equals the old sample and is still not the photo.
        environment.files[2] = environment.redact(located(1))
        refresh(catalogue(listOf(photo(2).copy(sizeBytes = 600))))
        assertTrue(shownIn(album).isEmpty())
        // The original bytes in the original view are proof once the permission is gone again.
        environment.files[1] = located(1)
        environment.view = MediaByteView.REDACTED
        refresh(catalogue(listOf(record)))
        assertEquals(listOf(1L), shownIn(album))
    }

    @Test
    fun aLargeAddOfBoundPhotosReadsOneBatchAndLeavesTheRestToTheBackground() {
        val records = (1L..10L).map { screenshot(it) } + photo(11)
        records.forEach { environment.bytes[it.id] = it.id }
        environment.mayRead = false
        refresh(catalogue(records))
        val album = albumOf(records)
        assertEquals("batchSize of this test's runtime", (1L..4L).toList(), environment.reads)
        assertEquals(records.map { it.id }, shownIn(album))
        environment.mayRead = true
        refresh(catalogue(records))
        assertEquals((1L..11L).toList(), environment.reads.sorted())
    }

    @Test
    fun afterCloseNothingIsOpenedAgain() {
        val ledger = environment.ledger
        ledger.createList("Trip", 1).also { ledger.add(it.id, listOf(photo(1)), 2) }
        runtime.close()
        refresh(catalogue(listOf(photo(1))))
        assertEquals(0, environment.opened)
        assertNull(runtime.snapshot.value)
    }

    @Test
    fun onlyAScanBoundCatalogueIsUsed() {
        val full = GalleryMediaGrant(images = true, videos = true, selected = false)
        val selected = GalleryMediaGrant(images = false, videos = false, selected = true)
        val items = listOf(photo(1))
        assertNull(collectionsCatalogueOf(GalleryPublishedInventory(3, items, full, fromCache = true)) { setOf(PRIMARY) })
        assertNull(collectionsCatalogueOf(GalleryPublishedInventory(3, items)) { setOf(PRIMARY) })
        val fullCatalogue = collectionsCatalogueOf(GalleryPublishedInventory(3, items, full)) { setOf(PRIMARY) }!!
        assertTrue(fullCatalogue.scope.fullAccess)
        assertEquals(3L, fullCatalogue.epoch)
        assertFalse(collectionsCatalogueOf(GalleryPublishedInventory(4, items, selected)) { setOf(PRIMARY) }!!.scope.fullAccess)
    }

    @Test
    fun anAlbumChangeCreatesTheLedgerAndIsShownAtOnceWithoutReadingAnyFile() {
        environment.exists = false
        val records = listOf(photo(1), photo(2), photo(3))
        val current = catalogue(records)
        refresh(current)
        assertNull(runtime.snapshot.value)

        val made = runBlocking {
            runtime.edit { ledger ->
                val album = ledger.createList("Honeymoon", 10)
                ledger.add(album.id, records.take(2), 11)
                album
            }
        }!!
        runBlocking { runtime.awaitBackground() }
        val snapshot = runtime.snapshot.value!!.takeIfFor(current.source)!!
        assertEquals(listOf(1L, 2L), snapshot.views.getValue(made.id).records.map { it.id })
        val entry = albumEntries(snapshot).single()
        assertEquals(setOf(MediaKey(PRIMARY, 1), MediaKey(PRIMARY, 2)), entry.memberKeys)

        // Remove one, then Undo puts it back with its original time.
        val refIds = entry.refIdsOf(setOf(records[0].uri))
        val before = runBlocking {
            runtime.edit { ledger ->
                ledger.membershipsOf(made.id, refIds).also { ledger.remove(made.id, refIds, 12) }
            }
        }!!
        assertEquals(listOf(2L), runtime.snapshot.value!!.views.getValue(made.id).records.map { it.id })
        runBlocking { runtime.edit { it.readd(made.id, before, 13) } }
        assertEquals(listOf(1L, 2L), runtime.snapshot.value!!.views.getValue(made.id).records.map { it.id })
        assertEquals(11L, environment.ledger.members(made.id).first().addedAtMillis)
    }

    @Test
    fun addReportsOnlyNewMembersSoUndoNeverRemovesAnOlderOne() {
        val ledger = environment.ledger
        val album = ledger.createList("Trip", 1)
        ledger.add(album.id, listOf(photo(1)), 2)
        val second = ledger.add(album.id, listOf(photo(1), photo(2)), 3)
        assertEquals(1, second.added)
        assertEquals(1, second.alreadyThere)
        assertEquals(1, second.newMembers.size)
        // Adding counts as using the album: it moves up in the Add sheet even when nothing was new.
        ledger.add(album.id, listOf(photo(1)), 5)
        assertEquals(5L, ledger.collection(album.id)!!.updatedAtMillis)
        ledger.remove(album.id, second.newMembers, 6)
        assertEquals(listOf(1L), ledger.members(album.id).map { it.stored.ref.row.mediaId })
    }

    // ORG-FIX-a (#1584): a photo the editor saved over stays in its albums.

    private fun content(seed: Int, size: Int) = ByteArray(size) { (it * 31 + seed).toByte() }

    /** The catalogue row of photo 1 after write number [write]. */
    private fun row(write: Int) = photo(1, size = environment.files.getValue(1).size.toLong())
        .copy(generationModified = 100L + write, modifiedAtSeconds = 100L + write)

    private fun savedAlbum(first: ByteArray, fingerprinted: Boolean = true): Long {
        environment.files[1] = first
        val album = environment.ledger.createList("Trip", 1)
        environment.ledger.add(album.id, listOf(row(0)), 2)
        environment.mayRead = fingerprinted
        refresh(catalogue(listOf(row(0))))
        assertEquals(fingerprinted, environment.ledger.refs().single().ref.fingerprint != null)
        return album.id
    }

    private fun saveOver(next: ByteArray, duringWrite: () -> Unit = {}) {
        runtime.beforeWrite(PRIMARY, 1, row(0).uri, environment.files.getValue(1), next)
        environment.files[1] = next
        duringWrite()
        runtime.afterWrite(PRIMARY, 1, row(0).uri, next)
    }

    private fun shown(album: Long) = runtime.snapshot.value!!.views.getValue(album).records.map { it.id }

    private fun assertProvenAs(bytes: ByteArray) {
        val stored = environment.ledger.refs().single()
        val read = if (environment.view == MediaByteView.REDACTED) environment.redact(bytes) else bytes
        assertEquals(MediaRefState.LIVE, stored.state)
        assertEquals(MediaFingerprinter.of(read, environment.view), stored.ref.fingerprint)
        assertEquals(bytes.size.toLong(), stored.ref.signature.sizeBytes)
        assertNull(stored.ref.ownWrite)
    }

    @Test
    fun aMemberSavedInPlaceStaysInItsAlbumWithTheNewFingerprint() {
        for (view in MediaByteView.entries) {
            tearDown(); setUp()
            environment.view = view
            environment.redact = { bytes -> bytes.copyOf().also { it[10] = 0 } }
            val original = content(1, 500)
            val album = savedAlbum(original)

            // Two Saves and a Revert, each followed by the scan that shows it.
            for ((write, next) in listOf(content(2, 420), content(3, 420), original).withIndex()) {
                saveOver(next)
                refresh(catalogue(listOf(row(write + 1))))
                assertEquals("$view write $write", listOf(1L), shown(album))
                assertProvenAs(next)
            }
            assertEquals(0, runtime.diagnostics().replacedFound)
            // Bound to the new row: nothing is read again.
            environment.reads.clear()
            refresh(catalogue(listOf(row(3))))
            assertTrue(environment.reads.isEmpty())
        }
    }

    @Test
    fun aScanDuringTheWriteOrASecondSaveBeforeAnyScanKeepsTheMember() {
        for (view in MediaByteView.entries) {
            tearDown(); setUp()
            environment.view = view
            environment.redact = { bytes -> bytes.copyOf().also { it[10] = 0 } }
            val album = savedAlbum(content(1, 500))
            val second = content(2, 420)
            saveOver(second) { refresh(catalogue(listOf(row(1)))) }
            runBlocking { runtime.awaitBackground() }
            assertEquals("$view", listOf(1L), shown(album))
            assertProvenAs(second)

            saveOver(content(3, 430))
            val last = content(4, 440)
            saveOver(last)
            refresh(catalogue(listOf(row(3))))
            assertEquals("$view", listOf(1L), shown(album))
            assertProvenAs(last)
        }
    }

    @Test
    fun aMemberSavedBeforeItsFirstFingerprintStays() {
        val album = savedAlbum(content(1, 500), fingerprinted = false)
        val next = content(2, 420)
        saveOver(next)
        refresh(catalogue(listOf(row(1))))
        assertEquals(listOf(1L), shown(album))
        assertProvenAs(next)
    }

    @Test
    fun aSaveRightAfterThePermissionChangeKeepsTheMember() {
        environment.redact = { bytes -> bytes.copyOf().also { it[10] = 0 } }
        val album = savedAlbum(content(1, 500))
        environment.view = MediaByteView.ORIGINAL
        environment.mayRead = false
        val next = content(2, 420)
        saveOver(next)
        refresh(catalogue(listOf(row(1))))
        assertEquals(listOf(1L), shown(album))
        assertProvenAs(next)
    }

    @Test
    fun aSaveThatNeverReachedTheFileKeepsTheOldProof() {
        val original = content(1, 500)
        val album = savedAlbum(original)
        runtime.beforeWrite(PRIMARY, 1, row(0).uri, original, content(2, 420))
        refresh(catalogue(listOf(row(1))))
        assertEquals(listOf(1L), shown(album))
        assertEquals(MediaFingerprinter.of(original, MediaByteView.REDACTED),
            environment.ledger.refs().single().ref.fingerprint)
    }

    @Test
    fun bytesAtlasDidNotWriteAreStillSetAside() {
        // Another app edits the photo.
        val album = savedAlbum(content(1, 500))
        environment.files[1] = content(9, 420)
        refresh(catalogue(listOf(row(1))))
        assertTrue(shown(album).isEmpty())
        // Atlas saving over that other photo does not make it the member.
        saveOver(content(10, 430))
        refresh(catalogue(listOf(row(2))))
        assertTrue(shown(album).isEmpty())
        assertEquals(MediaRefReason.REPLACED_AT_PATH, environment.ledger.refs().single().reason)

        // Another app replaces what Atlas announced.
        tearDown(); setUp()
        val other = savedAlbum(content(1, 500))
        runtime.beforeWrite(PRIMARY, 1, row(0).uri, content(1, 500), content(2, 420))
        environment.files[1] = content(9, 420)
        refresh(catalogue(listOf(row(1))))
        assertTrue(shown(other).isEmpty())
    }

    @Test
    fun withoutAnAlbumAnEditorSaveOpensNothing() {
        environment.exists = false
        environment.files[1] = content(1, 500)
        saveOver(content(2, 420))
        assertEquals(0, environment.opened)
    }
}
