package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionsFixtures.FULL
import nl.atlas.gallery.featurecollections.CollectionsFixtures.VERSION_B
import nl.atlas.gallery.featurecollections.CollectionsFixtures.fingerprint
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * ORG-0 (#1565): the ledger on a real SQLite engine (Robolectric), synthetic
 * rows only. No MediaStore, no file: by construction nothing here can copy,
 * move or delete a photo.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CollectionLedgerTest {
    private lateinit var ledger: CollectionLedger

    @Before fun open() { ledger = CollectionLedger(RuntimeEnvironment.getApplication(), name = null) }
    @After fun close() { ledger.close() }

    private fun view(collectionId: Long, catalogue: List<MediaRecord>): CollectionView {
        val members = ledger.members(collectionId)
        return CollectionView.of(members, MediaRefResolver.resolve(members.map { it.stored.ref }, catalogue, FULL))
    }

    @Test
    fun onePhotoInThreeAlbumsIsOneReferenceAndNoCopy() {
        val catalogue = listOf(photo(1), photo(2), photo(3))
        val honeymoon = ledger.createList("Honeymoon", 10)
        val best = ledger.createList("Best of 2026", 11)
        val uploads = ledger.createList("ChatGPT uploads", 12)
        ledger.add(honeymoon.id, listOf(catalogue[0], catalogue[1]), 20)
        ledger.add(best.id, listOf(catalogue[0]), 21)
        val again = ledger.add(uploads.id, listOf(catalogue[0], catalogue[0]), 22)
        assertEquals(1, again.added)
        assertEquals(1, again.alreadyThere)

        assertEquals(LedgerCounts(collections = 3, refs = 2, memberships = 4, unresolvedRefs = 0), ledger.counts())
        assertEquals(listOf("Honeymoon", "Best of 2026", "ChatGPT uploads"),
            ledger.collectionsOf(catalogue[0].volumeName, 1).map { it.title })
        assertEquals(listOf(1L, 2L), view(honeymoon.id, catalogue).records.map { it.id })
        // The catalogue the albums point into is untouched: same three rows, same folders.
        assertEquals(listOf("DCIM/Camera/", "DCIM/Camera/", "DCIM/Camera/"), catalogue.map { it.relativePath })
    }

    @Test
    fun removingFromAnAlbumRemovesOnlyThatMembershipAndCanBeUndone() {
        val catalogue = listOf(photo(1), photo(2))
        val a = ledger.createList("A", 1)
        val b = ledger.createList("B", 1)
        val added = ledger.add(a.id, catalogue, 5)
        ledger.add(b.id, catalogue, 6)
        val firstRef = added.refIds[0]

        assertEquals(1, ledger.remove(a.id, listOf(firstRef), 7))
        assertEquals(listOf(2L), view(a.id, catalogue).records.map { it.id })
        assertEquals(listOf(1L, 2L), view(b.id, catalogue).records.map { it.id })

        assertEquals(1, ledger.readd(a.id, listOf(firstRef to 5L), 8))
        assertEquals(listOf(1L, 2L), view(a.id, catalogue).records.map { it.id })
    }

    @Test
    fun deletingAnAlbumKeepsOtherAlbumsAndRestoresExactly() {
        val catalogue = listOf(photo(1), photo(2))
        val a = ledger.createList("A", 1)
        val b = ledger.createList("B", 2)
        ledger.add(a.id, catalogue, 5)
        ledger.add(b.id, listOf(catalogue[0]), 6)

        val deleted = ledger.deleteCollection(a.id)!!
        assertNull(ledger.collection(a.id))
        assertEquals(listOf(1L), view(b.id, catalogue).records.map { it.id })

        val restored = ledger.restoreCollection(deleted)
        assertEquals(a.uid, restored.uid)
        assertEquals(listOf(1L, 2L), view(restored.id, catalogue).records.map { it.id })
    }

    @Test
    fun missingMembersAreCountedNotDroppedAndComeBack() {
        val catalogue = listOf(photo(1), photo(2))
        val a = ledger.createList("A", 1)
        ledger.add(a.id, catalogue, 5)

        val without = listOf(catalogue[1])
        val stored = ledger.refs()
        ledger.applyResolutions(stored, MediaRefResolver.resolve(stored.map { it.ref }, without, FULL))
        val gone = view(a.id, without)
        assertEquals(listOf(2L), gone.records.map { it.id })
        assertEquals(1, gone.missing)
        assertEquals(2, gone.total)
        assertEquals(1, ledger.counts().unresolvedRefs)

        // Restored from Trash: the same row returns and the membership with it.
        val back = ledger.refs()
        ledger.applyResolutions(back, MediaRefResolver.resolve(back.map { it.ref }, catalogue, FULL))
        assertEquals(0, ledger.counts().unresolvedRefs)
        assertEquals(listOf(1L, 2L), view(a.id, catalogue).records.map { it.id })
    }

    @Test
    fun aMoveSeenOnTheRowUpdatesTheStoredHints() {
        val a = ledger.createList("A", 1)
        ledger.add(a.id, listOf(photo(1)), 5)
        val moved = listOf(photo(1, name = "new name.jpg", folder = "Pictures/Sorted/"))
        val stored = ledger.refs()
        assertEquals(1, ledger.applyResolutions(stored, MediaRefResolver.resolve(stored.map { it.ref }, moved, FULL)))
        assertEquals(MediaPathHint("Pictures/Sorted/", "new name.jpg"), ledger.refs().single().ref.path)
    }

    @Test
    fun changedContentPreservesTheOriginalFingerprintAndMembership() {
        val original = photo(1)
        val a = ledger.createList("A", 1)
        val refId = ledger.add(a.id, listOf(original), 5).refIds.single()
        assertTrue(ledger.setFingerprint(refId, fingerprint(1, original.sizeBytes)))
        assertTrue(ledger.refsToSample(MediaByteView.REDACTED, 10).isEmpty())

        val edited = listOf(photo(1, size = 123L))
        val stored = ledger.refs()
        ledger.applyResolutions(stored, MediaRefResolver.resolve(stored.map { it.ref }, edited, FULL))
        val retained = ledger.members(a.id).single().stored
        assertEquals(refId, retained.id)
        assertEquals(MediaRefReason.REPLACED_AT_PATH, retained.reason)
        assertEquals(stored.single().ref.fingerprint, retained.ref.fingerprint)
        assertEquals(original.sizeBytes, retained.ref.signature.sizeBytes)
        assertNull(retained.ref.binding)
        assertTrue(ledger.refsToSample(MediaByteView.REDACTED, 10).isEmpty())
    }

    @Test
    fun aRelinkedPhotoThatWasAddedAgainMergesIntoOneReference() {
        val original = photo(1)
        val a = ledger.createList("A", 1)
        val b = ledger.createList("B", 1)
        ledger.add(a.id, listOf(original), 5)
        // The provider is rebuilt: the photo is now row 9 under a new version.
        val rebuilt = listOf(photo(9, name = original.name, size = original.sizeBytes,
            taken = original.takenAtMillis, version = VERSION_B))
        // Before any resolve pass runs, the person adds the same photo to another album.
        ledger.applyResolutions(ledger.refs(), ledger.refs().map {
            MediaRefResolution(it.ref, MediaRefState.MISSING, reason = MediaRefReason.NO_CANDIDATE)
        })
        ledger.add(b.id, rebuilt, 6)
        assertEquals(2, ledger.counts().refs)

        val stored = ledger.refs()
        ledger.applyResolutions(stored, MediaRefResolver.resolve(stored.map { it.ref }, rebuilt, FULL))
        assertEquals(LedgerCounts(collections = 2, refs = 1, memberships = 2, unresolvedRefs = 0), ledger.counts())
        assertEquals(listOf(9L), view(a.id, rebuilt).records.map { it.id })
        assertEquals(listOf(9L), view(b.id, rebuilt).records.map { it.id })
    }

    @Test
    fun duplicateOrderNeverChoosesTheUidOrTheMembershipTime() {
        val records = listOf(photo(1))
        val shared = ledger.createList("Shared", 1)
        val left = ledger.createList("Left", 1)
        val right = ledger.createList("Right", 1)
        ledger.add(shared.id, records, 50)
        ledger.add(left.id, records, 10)
        val oldest = ledger.refs().single()
        ledger.applyResolutions(listOf(oldest), MediaRefResolver.resolve(listOf(oldest.ref), emptyList(), FULL))
        ledger.add(shared.id, records, 20)
        ledger.add(right.id, records, 30)
        val before = ledger.exportManifest(60)
        val stored = ledger.refs().reversed()
        val resolved = MediaRefResolver.resolve(stored.map { it.ref }, records, FULL)
        repeat(2) {
            ledger.applyResolutions(stored, resolved)
            assertEquals(oldest.id, ledger.refs().single().id)
            val exported = ledger.exportManifest(70)
            assertEquals(oldest.ref.uid, exported.refs.single().uid)
            assertEquals(listOf(20L, 10L, 30L).map { ManifestItem(oldest.ref.uid, it) },
                exported.collections.map { it.items.single() })
            assertEquals(ManifestImportResult(0, 0, 0), ledger.importManifest(before))
            assertEquals(exported, ledger.exportManifest(70))
        }
    }

    @Test
    fun removeUndoFollowsTwoMergesAndRestoresTheEarliestTimeOnlyOnce() {
        val records = listOf(photo(1))
        val shared = ledger.createList("Shared", 1)
        val removed = ledger.createList("Removed", 1)
        for (time in listOf(50L, 40L, 12L)) {
            val refs = ledger.refs()
            ledger.applyResolutions(refs, MediaRefResolver.resolve(refs.map { it.ref }, emptyList(), FULL))
            ledger.add(shared.id, records, time)
        }
        val ids = ledger.add(removed.id, records, 12).refIds
        val earlier = ledger.membershipsOf(shared.id, ids)
        ledger.remove(shared.id, ids, 52)
        ledger.add(shared.id, records, 30)
        val undo = ledger.membershipsOf(removed.id, ids)
        assertEquals(1, ledger.remove(removed.id, ids, 60))
        val oldest = ledger.refs().first()
        val newest = ledger.refs().drop(1)
        ledger.applyResolutions(newest, MediaRefResolver.resolve(newest.map { it.ref }, records, FULL))
        val remaining = ledger.refs()
        assertEquals(2, remaining.size)
        ledger.applyResolutions(remaining, MediaRefResolver.resolve(remaining.map { it.ref }, records, FULL))
        assertEquals(listOf(oldest.id to 30L), ledger.membershipsOf(shared.id, listOf(oldest.id)))
        assertEquals(0, ledger.readd(shared.id, earlier, 70))
        assertEquals(listOf(oldest.id to 12L), ledger.membershipsOf(shared.id, listOf(oldest.id)))
        assertEquals(1, ledger.readd(removed.id, undo, 70))
        assertEquals(0, ledger.readd(removed.id, undo, 80))
        assertEquals(listOf(oldest.id to 12L), ledger.membershipsOf(removed.id, listOf(oldest.id)))
        assertEquals(LedgerCounts(2, 1, 2, 0), ledger.counts())
    }

    @Test
    fun failedMergeRollsBackRedirectsAndBothMemberships() {
        val records = listOf(photo(1))
        val album = ledger.createList("Both", 1)
        ledger.add(album.id, records, 50)
        val first = ledger.refs().single()
        ledger.applyResolutions(listOf(first), MediaRefResolver.resolve(listOf(first.ref), emptyList(), FULL))
        ledger.add(album.id, records, 20)
        val before = ledger.exportManifest(60)
        val stored = ledger.refs()
        val resolved = MediaRefResolver.resolve(stored.map { it.ref }, records, FULL)
        val db = ledger.writableDatabase
        db.execSQL("CREATE TRIGGER fail_merge BEFORE DELETE ON refs BEGIN SELECT RAISE(ABORT, 'merge failed'); END")
        assertThrows(android.database.sqlite.SQLiteException::class.java) {
            ledger.applyResolutions(stored, resolved)
        }
        assertEquals(before, ledger.exportManifest(60))
        assertEquals(stored, ledger.refs())
        db.execSQL("DROP TRIGGER fail_merge")
        ledger.applyResolutions(stored, resolved)
        assertEquals(20L, ledger.members(album.id).single().addedAtMillis)
    }

    @Test
    fun aProviderResetThatHandsOneRowToAnotherAlbumsPhotoKeepsEachAlbumOnItsOwnPhoto() {
        // Review finding on #1571: P1 was row 5 and P2 row 9; after the reset P1 is row 9 and P2 row 12.
        val p1 = photo(5, name = "A.jpg")
        val p2 = photo(9, name = "B.jpg")
        val a = ledger.createList("A", 1)
        val b = ledger.createList("B", 1)
        ledger.add(a.id, listOf(p1), 5)
        ledger.add(b.id, listOf(p2), 6)
        val reset = listOf(
            photo(9, name = "A.jpg", size = p1.sizeBytes, taken = p1.takenAtMillis, version = VERSION_B),
            photo(12, name = "B.jpg", size = p2.sizeBytes, taken = p2.takenAtMillis, version = VERSION_B)
        )
        for (order in listOf(ledger.refs(), ledger.refs().reversed())) {
            ledger.applyResolutions(order, MediaRefResolver.resolve(order.map { it.ref }, reset, FULL))
            assertEquals(LedgerCounts(collections = 2, refs = 2, memberships = 2, unresolvedRefs = 0), ledger.counts())
            assertEquals(listOf("A.jpg"), view(a.id, reset).records.map { it.name })
            assertEquals(listOf("B.jpg"), view(b.id, reset).records.map { it.name })
        }
    }

    @Test
    fun anUncheckedHolderOfARowIsSetAsideNotMergedAndComesBackOnItsOwnProof() {
        // Only album A's reference is resolved in the first batch; B's stale claim on row 9 must not absorb it.
        val p1 = photo(5, name = "A.jpg")
        val p2 = photo(9, name = "B.jpg")
        val a = ledger.createList("A", 1)
        val b = ledger.createList("B", 1)
        val refA = ledger.add(a.id, listOf(p1), 5).refIds.single()
        ledger.add(b.id, listOf(p2), 6)
        val reset = listOf(
            photo(9, name = "A.jpg", size = p1.sizeBytes, taken = p1.takenAtMillis, version = VERSION_B),
            photo(12, name = "B.jpg", size = p2.sizeBytes, taken = p2.takenAtMillis, version = VERSION_B)
        )
        val onlyA = ledger.refs().filter { it.id == refA }
        ledger.applyResolutions(onlyA, MediaRefResolver.resolve(onlyA.map { it.ref }, reset, FULL))
        assertEquals(LedgerCounts(collections = 2, refs = 2, memberships = 2, unresolvedRefs = 1), ledger.counts())
        assertEquals(listOf("A.jpg"), view(a.id, reset).records.map { it.name })

        val all = ledger.refs()
        ledger.applyResolutions(all, MediaRefResolver.resolve(all.map { it.ref }, reset, FULL))
        assertEquals(0, ledger.counts().unresolvedRefs)
        assertEquals(listOf("A.jpg"), view(a.id, reset).records.map { it.name })
        assertEquals(listOf("B.jpg"), view(b.id, reset).records.map { it.name })
    }

    @Test
    fun exportThenRestoreOnAnotherPhoneFindsPhotosByProofAndReportsTheRest() {
        val old = listOf(photo(1), photo(2), photo(3), photo(4))
        val trip = ledger.createList("Trip", 1)
        val added = ledger.add(trip.id, old, 5)
        ledger.setFingerprint(added.refIds[1], fingerprint(22, old[1].sizeBytes))
        val text = CollectionManifestCodec.encode(ledger.exportManifest(nowMillis = 99))

        // New phone: new provider, new row numbers. Photo 1 kept its folder, photo 2 was renamed
        // on the way, photo 3 did not come along, photo 4's old number now names a stranger.
        val newPhone = listOf(
            photo(101, name = old[0].name, size = old[0].sizeBytes, taken = old[0].takenAtMillis, version = VERSION_B),
            photo(102, name = "renamed.jpg", folder = "Pictures/Moved/", size = old[1].sizeBytes,
                taken = old[1].takenAtMillis, version = VERSION_B),
            photo(4, name = "stranger.jpg", size = 5L, version = VERSION_B)
        )
        val fresh = CollectionLedger(RuntimeEnvironment.getApplication(), name = null)
        try {
            val result = fresh.importManifest(CollectionManifestCodec.decode(text))
            assertEquals(ManifestImportResult(newCollections = 1, newRefs = 4, newMemberships = 4), result)
            // Importing the same file again changes nothing.
            assertEquals(ManifestImportResult(0, 0, 0), fresh.importManifest(CollectionManifestCodec.decode(text)))

            val stored = fresh.refs()
            val resolutions = MediaRefResolver.resolve(stored.map { it.ref }, newPhone, FULL, { record, view ->
                if (record.id == 102L) fingerprint(22, record.sizeBytes, view) else null
            })
            fresh.applyResolutions(stored, resolutions)
            assertEquals(listOf(MediaRefEvidence.PATH_AND_SIGNATURE, MediaRefEvidence.FINGERPRINT, null, null),
                resolutions.map { it.evidence })

            val restored = fresh.collections().single()
            assertEquals(trip.uid, restored.uid)
            val members = fresh.members(restored.id)
            val shown = CollectionView.of(members, MediaRefResolver.resolve(members.map { it.stored.ref }, newPhone, FULL,
                { record, view -> if (record.id == 102L) fingerprint(22, record.sizeBytes, view) else null }))
            assertEquals(listOf(101L, 102L), shown.records.map { it.id })
            assertEquals(2, shown.missing)
            assertEquals(2, fresh.counts().unresolvedRefs)
        } finally {
            fresh.close()
        }
    }

    @Test
    fun manifestRefusesDamageNewerVersionsAndForeignFiles() {
        val a = ledger.createList("A", 1)
        ledger.add(a.id, listOf(photo(1)), 5)
        val text = CollectionManifestCodec.encode(ledger.exportManifest(1))
        assertNotNull(CollectionManifestCodec.decode(text))
        assertThrows(CollectionManifestException::class.java) { CollectionManifestCodec.decode(text.dropLast(20)) }
        assertThrows(CollectionManifestException::class.java) {
            CollectionManifestCodec.decode(text.replace("\"version\":1", "\"version\":2"))
        }
        assertThrows(CollectionManifestException::class.java) { CollectionManifestCodec.decode("{\"format\":\"other\"}") }
        assertThrows(CollectionManifestException::class.java) {
            CollectionManifestCodec.decode(text.replace("\"sizeBytes\":", "\"sizeBytes\":\"x"))
        }
    }


    @Test
    fun bindingSurvivesReopenButNotARestoredDatabaseFromAnotherInstallation() {
        val context = RuntimeEnvironment.getApplication()
        val name = "binding-${CollectionLedger.newUid()}.db"
        val record = photo(7, source = nl.atlas.gallery.MediaDateSource.MODIFIED)
        try {
            CollectionLedger(context, name).use { local ->
                local.add(local.createList("Trip", 1).id, listOf(record), 2)
            }
            CollectionLedger(context, name).use { reopened ->
                assertEquals(LocalRowBinding(7, 0), reopened.refs().single().ref.binding)
                reopened.writableDatabase.execSQL("UPDATE refs SET installation='other-installation'")
            }
            CollectionLedger(context, name).use { restored ->
                val member = restored.members(restored.collections().single().id).single()
                assertNull(member.stored.ref.binding)
                assertEquals(MediaRefState.MISSING, member.stored.state)
                assertEquals(2L, member.addedAtMillis)
                assertNull(MediaRefResolver.resolve(listOf(member.stored.ref), listOf(record), FULL).single().record)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun anEmptyOrDamagedInstallationFileIsReplacedAndTheAlbumSurvives() {
        val context = RuntimeEnvironment.getApplication()
        val file = java.io.File(context.noBackupFilesDir, "collections-installation")
        val name = "damaged-${CollectionLedger.newUid()}.db"
        val record = photo(7)
        try {
            CollectionLedger(context, name).use { it.add(it.createList("Trip", 1).id, listOf(record), 2) }
            for (damaged in listOf("", "1-1-1-1-1", "\u0000\u0000\u0000")) {
                file.writeText(damaged)
                CollectionLedger(context, name).use { reopened ->
                    val stored = reopened.refs()
                    assertNull(stored.single().ref.binding)
                    val resolved = MediaRefResolver.resolve(stored.map { it.ref }, listOf(record), FULL)
                    reopened.applyResolutions(stored, resolved)
                    assertEquals(MediaRefState.LIVE, reopened.refs().single().state)
                }
                val written = file.readText()
                assertEquals(written, java.util.UUID.fromString(written).toString())
                // The new ID holds: the next open keeps the binding.
                CollectionLedger(context, name).use { assertNotNull(it.refs().single().ref.binding) }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun anOwnWriteIsKeptLocallyAndNeverExported() {
        val record = photo(8)
        val before = fingerprint(1, record.sizeBytes)
        val next = fingerprint(2, 500)
        ledger.add(ledger.createList("Trip", 1).id, listOf(record), 2)
        assertEquals(0, ledger.expectOwnWrite(record.volumeName, 9, listOf(before), next))
        assertEquals(1, ledger.expectOwnWrite(record.volumeName, 8, listOf(before), next))
        val stored = ledger.refs().single().ref
        assertEquals(before, stored.fingerprint)
        assertEquals(next, stored.ownWrite)
        assertNull(ledger.exportManifest(3).refs.single().ownWrite)
        // Different bytes in the row take no part.
        assertEquals(0, ledger.expectOwnWrite(record.volumeName, 8, listOf(fingerprint(3, record.sizeBytes)), next))
    }

    @Test
    fun transplantCannotCarryLocalBindingEvenWithIdenticalRowVersionAndGeneration() {
        val record = photo(8, source = nl.atlas.gallery.MediaDateSource.MODIFIED)
        ledger.add(ledger.createList("Trip", 1).id, listOf(record), 2)
        val local = ledger.refs().single().ref
        assertNotNull(local.binding)
        val exported = ledger.exportManifest(3)
        assertNull(exported.refs.single().binding)
        val text = CollectionManifestCodec.encode(exported)
        assertTrue(!text.contains("binding") && !text.contains("generation") && !text.contains("installation"))
        for (manifest in listOf(CollectionManifestCodec.decode(text), exported.copy(refs = listOf(local)))) {
            CollectionLedger(RuntimeEnvironment.getApplication(), name = null).use { other ->
                other.importManifest(manifest)
                val imported = other.refs().single().ref
                assertNull(imported.binding)
                assertEquals(local.uid, imported.uid)
                assertEquals(MediaRefState.AMBIGUOUS,
                    MediaRefResolver.resolve(listOf(imported), listOf(record), FULL).single().state)
                assertEquals(1, other.counts().memberships)
            }
        }
    }

    @Test
    fun foreignV1ManifestIsAdditiveAndKeepsLocalTitle() {
        val existing = ledger.createList("Local title", 1, uid = "album-0001")
        val ref = ledger.add(existing.id, listOf(photo(1)), 4).refIds.single()
        val before = ledger.counts()
        val foreign = java.io.File("../test-fixtures/collections-v1/same-uid-title.json").readText()
        val parsed = CollectionManifestCodec.decode(foreign)
        val result = ledger.importManifest(parsed)
        assertEquals(0, result.newCollections)
        assertEquals(1, result.newRefs)
        assertEquals(1, result.newMemberships)
        assertEquals("Local title", ledger.collection(existing.id)!!.title)
        assertEquals(before.memberships + 1, ledger.counts().memberships)
        val conflicts = listOf(ManifestTitleConflict("album-0001", "Local title", "Foreign rename"))
        assertEquals(conflicts, result.titleConflicts)
        assertEquals(ManifestImportResult(0, 0, 0, conflicts), ledger.importManifest(parsed))
        assertEquals("Local title", ledger.collection(existing.id)!!.title)
        assertTrue(ledger.refs().any { it.ref.uid == "photo-0001" && it.state == MediaRefState.MISSING })
        assertTrue(ledger.refs().any { it.id == ref })
    }

    @Test
    fun invalidTitleOnExistingUidRollsBackNewRefs() {
        ledger.createList("Local title", 1, uid = "album-0001")
        val before = ledger.exportManifest(3)
        val parsed = CollectionManifestCodec.decode(
            java.io.File("../test-fixtures/collections-v1/same-uid-title.json").readText())
        val invalid = parsed.collections.single().copy(title = "   ")
        assertThrows(IllegalArgumentException::class.java) {
            ledger.importManifest(parsed.copy(collections = listOf(invalid)))
        }
        assertEquals(before, ledger.exportManifest(3))
    }

    @Test
    fun rejectedV1FilesLeaveLedgerUnchanged() {
        val album = ledger.createList("Unchanged", 1)
        ledger.add(album.id, listOf(photo(1)), 2)
        val beforeCounts = ledger.counts()
        val beforeExport = CollectionManifestCodec.encode(ledger.exportManifest(3))
        for (name in listOf("future-version.json", "duplicate-ref-uid.json")) {
            assertThrows(CollectionManifestException::class.java) {
                val parsed = CollectionManifestCodec.decode(
                    java.io.File("../test-fixtures/collections-v1/$name").readText())
                ledger.importManifest(parsed)
            }
            assertEquals(beforeCounts, ledger.counts())
            assertEquals(beforeExport, CollectionManifestCodec.encode(ledger.exportManifest(3)))
        }
    }

    @Test
    fun titlesAreValidatedAndUnknownAlbumsRefused() {
        assertThrows(IllegalArgumentException::class.java) { ledger.createList("  ", 1) }
        assertThrows(IllegalArgumentException::class.java) { ledger.add(404, listOf(photo(1)), 1) }
        val a = ledger.createList("  Trip  ", 1)
        assertEquals("Trip", a.title)
        assertTrue(ledger.rename(a.id, "Trip 2", 2))
        assertEquals("Trip 2", ledger.collection(a.id)!!.title)
    }

    /** Scale: 2,000 albums, 100,000 photos, 250,000 memberships in one private file. */
    @Test
    fun quarterMillionMembershipsStaySmallAndQuick() {
        val catalogue = (1L..100_000L).map { photo(it) }
        val big = ledger.createList("Everything", 1)
        val start = System.nanoTime()
        ledger.add(big.id, catalogue, 2)
        repeat(1_999) { index ->
            val album = ledger.createList("Album $index", 3)
            val from = (index * 47) % 99_900
            ledger.add(album.id, catalogue.subList(from, from + 75), 4)
        }
        val writeMillis = (System.nanoTime() - start) / 1_000_000
        val counts = ledger.counts()
        assertEquals(2_000, counts.collections)
        assertEquals(100_000, counts.refs)
        assertEquals(100_000 + 1_999 * 75, counts.memberships)

        // The read and resolve run in their own function so their objects can
        // be collected. The 250k-membership manifest is not encoded here: the
        // in-memory JSON tree plus its 46 MiB string ran the shared 512 MiB test
        // JVM out of memory (main run 47937200199, PR #1604 run 47949021384).
        // A streaming export at this size belongs to ORG-7; the codec's own
        // round-trip tests cover the format.
        val (readMillis, resolveMillis) = readAndResolveEverything(big.id, catalogue)
        val oneStart = System.nanoTime()
        val albumsOfOne = ledger.collectionsOf(catalogue[5_000].volumeName, catalogue[5_000].id)
        val oneMicros = (System.nanoTime() - oneStart) / 1_000
        println("ORG-0 ledger at ${counts.memberships} memberships: write ${writeMillis} ms, " +
            "read 100k-member album ${readMillis} ms, resolve ${resolveMillis} ms, " +
            "albums of one photo ${oneMicros} us (${albumsOfOne.size} albums)")
        assertTrue(albumsOfOne.isNotEmpty())
    }

    private fun readAndResolveEverything(albumId: Long, catalogue: List<MediaRecord>): Pair<Long, Long> {
        val readStart = System.nanoTime()
        val members = ledger.members(albumId)
        val readMillis = (System.nanoTime() - readStart) / 1_000_000
        val resolveStart = System.nanoTime()
        val shown = CollectionView.of(members, MediaRefResolver.resolve(members.map { it.stored.ref }, catalogue, FULL))
        val resolveMillis = (System.nanoTime() - resolveStart) / 1_000_000
        assertEquals(100_000, shown.records.size)
        return readMillis to resolveMillis
    }
}
