package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionsFixtures.FULL
import nl.atlas.gallery.featurecollections.CollectionsFixtures.PRIMARY
import nl.atlas.gallery.featurecollections.CollectionsFixtures.VERSION_A
import nl.atlas.gallery.featurecollections.CollectionsFixtures.VERSION_B
import nl.atlas.gallery.featurecollections.CollectionsFixtures.fingerprint
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** ORG-0 (#1565): a reference follows its photo on proof and never guesses. */
class MediaRefResolverTest {
    private fun one(
        ref: MediaRef,
        catalogue: List<MediaRecord>,
        scope: MediaCatalogueScope = FULL,
        bytes: Map<Long, Long> = emptyMap()
    ): MediaRefResolution = MediaRefResolver.resolve(listOf(ref), catalogue, scope, { record, view ->
        bytes[record.id]?.let { fingerprint(it, record.sizeBytes, view) }
    }).single()

    @Test
    fun unchangedRowIsLiveWithoutReadingAnyFile() {
        val record = photo(1)
        var reads = 0
        val result = MediaRefResolver.resolve(listOf(MediaRef.of(record, "ref-00001")), listOf(photo(2), record), FULL,
            { _, _ -> reads++; null }).single()
        assertEquals(MediaRefState.LIVE, result.state)
        assertEquals(MediaRefEvidence.ROW, result.evidence)
        assertSame(record, result.record)
        assertTrue(result.drift.isEmpty())
        assertEquals(0, reads)
    }

    @Test
    fun renameAndMoveOnTheSameRowKeepTheReferenceAndReportTheDrift() {
        val ref = MediaRef.of(photo(1), "ref-00001")
        val moved = photo(1, name = "Honeymoon 1.jpg", folder = "Pictures/Trips/")
        val result = one(ref, listOf(moved))
        assertEquals(MediaRefState.LIVE, result.state)
        assertEquals(setOf(MediaRefDrift.RENAMED, MediaRefDrift.MOVED), result.drift)
    }

    @Test
    fun sizeChangeOnTheSameRowCannotDiscardTheOriginalProof() {
        val ref = MediaRef.of(photo(1), "ref-00001", fingerprint(1, photo(1).sizeBytes))
        val edited = photo(1, size = 777_777L)
        val result = one(ref, listOf(edited))
        assertNull(result.record)
        assertEquals(MediaRefReason.REPLACED_AT_PATH, result.reason)
    }

    @Test
    fun anExactLocalBindingKeepsAStoredSampleWithoutReadingAgain() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes))
        fun reads(ref: MediaRef, record: MediaRecord, scope: MediaCatalogueScope = FULL): Pair<MediaRefEvidence?, Int> {
            var reads = 0
            val result = MediaRefResolver.resolve(listOf(ref), listOf(record), scope,
                { row, view -> reads++; fingerprint(11, row.sizeBytes, view) }).single()
            return result.evidence to reads
        }
        assertEquals(MediaRefEvidence.ROW to 0, reads(ref, original))
        assertEquals(MediaRefEvidence.ROW to 0, reads(ref, original, FULL.copy(fullAccess = false)))
        // Any difference, and any reference without a local binding, is proven by its bytes.
        assertEquals(MediaRefEvidence.FINGERPRINT to 1, reads(ref.copy(binding = null), original))
        for (changed in listOf(original.copy(generationModified = 2), original.copy(modifiedAtSeconds = 1),
            original.copy(providerVersion = VERSION_B), original.copy(name = "other.jpg"),
            original.copy(relativePath = "Pictures/")))
            assertEquals(MediaRefEvidence.FINGERPRINT to 1, reads(ref, changed))
    }

    @Test
    fun storedBytesDecideBeforeSameRowOrPathWhenTheRowChangedOrIsNew() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes))
        for (candidate in listOf(original.copy(generationModified = 2), original.copy(id = 9, providerVersion = VERSION_B))) {
            val rows = listOf(candidate)
            assertEquals(MediaRefReason.REPLACED_AT_PATH, one(ref, rows, bytes = mapOf(candidate.id to 99L)).reason)
            assertNull(one(ref, rows).record)
            assertNull(MediaRefResolver.resolve(listOf(ref), rows, FULL, { _, _ ->
                fingerprint(11, original.sizeBytes, MediaByteView.ORIGINAL)
            }).single().record)
            assertEquals(MediaRefEvidence.FINGERPRINT, one(ref, rows, bytes = mapOf(candidate.id to 11L)).evidence)
        }
    }

    @Test
    fun weakDatesCannotSurviveReusedRowOrGenerationChange() {
        val record = photo(7, source = MediaDateSource.MODIFIED).copy(generationModified = 10)
        val ref = MediaRef.of(record, "ref-00007")
        assertEquals(MediaRefState.LIVE, one(ref, listOf(record)).state)
        for (other in listOf(record.copy(generationModified = 11), record.copy(providerVersion = VERSION_B),
            record.copy(modifiedAtSeconds = 1), record.copy(sizeBytes = 775))) {
            assertEquals(MediaRefState.AMBIGUOUS, one(ref, listOf(other)).state)
        }
        assertNull(one(ref.copy(binding = null), listOf(record)).record)
        val unknown = record.copy(generationModified = 0)
        assertNull(one(MediaRef.of(unknown, ref.uid), listOf(unknown)).record)
    }

    @Test
    fun visibilityPrecedesDifferentRowAndOnlyMountedByteProofOverridesLimitedAccess() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes))
        val other = photo(1, name = "other", size = 123)
        val copy = original.copy(id = 2)
        val limited = FULL.copy(fullAccess = false)
        val offline = limited.copy(mountedVolumes = emptySet())
        assertEquals(MediaRefReason.VOLUME_NOT_MOUNTED, one(ref, listOf(copy), offline, mapOf(2L to 11L)).reason)
        assertEquals(MediaRefReason.ACCESS_LIMITED, one(ref, listOf(other), limited).reason)
        assertEquals(MediaRefReason.ACCESS_LIMITED, one(ref.copy(fingerprint = null), listOf(original), limited).reason)
        assertEquals(MediaRefReason.ROW_NOW_DIFFERENT, one(ref, listOf(other)).reason)
        assertEquals(MediaRefReason.NO_CANDIDATE, one(ref, emptyList()).reason)
        assertSame(copy, one(ref, listOf(other, copy), limited, mapOf(2L to 11L)).record)
    }

    @Test
    fun resetWithSevenHundredWeakDatesReadsOnlyFiveHundredStoredSamples() {
        val before = (1L..1000L).map {
            photo(it, size = it, source = if (it <= 700) MediaDateSource.MODIFIED else MediaDateSource.TAKEN)
        }
        val refs = before.map {
            MediaRef.of(it, "ref-1000${it.id}", if (it.id % 2 == 0L) fingerprint(it.id, it.sizeBytes) else null)
        }
        val reset = before.map { it.copy(id = it.id + 1000, providerVersion = VERSION_B) }
        var reads = 0
        val results = MediaRefResolver.resolve(refs, reset, FULL, { row, view ->
            reads++
            fingerprint(row.id - 1000, row.sizeBytes, view)
        })
        assertEquals(mapOf(MediaRefState.RELINKED to 650, MediaRefState.AMBIGUOUS to 350),
            results.groupingBy { it.state }.eachCount())
        assertTrue(results.all { it.record == null || it.record.id == it.ref.row.mediaId + 1000 })
        assertEquals(500, reads)
    }

    @Test
    fun providerResetNeverTrustsARowNumberThatNowNamesAnotherPhoto() {
        val original = photo(7, name = "A.jpg", size = 500L)
        val ref = MediaRef.of(original, "ref-00007")
        // After the reset, id 7 belongs to a different file, and the original has id 41.
        val impostor = photo(7, name = "B.jpg", size = 900L, version = VERSION_B)
        val rehomed = photo(41, name = "A.jpg", size = 500L, taken = original.takenAtMillis, version = VERSION_B)
        val result = one(ref, listOf(impostor, rehomed))
        assertEquals(MediaRefState.RELINKED, result.state)
        assertEquals(MediaRefEvidence.PATH_AND_SIGNATURE, result.evidence)
        assertSame(rehomed, result.record)
    }

    @Test
    fun providerResetWithOnlyAnImpostorOnTheRowIsMissingNotAttached() {
        val ref = MediaRef.of(photo(7, name = "A.jpg", size = 500L), "ref-00007")
        val impostor = photo(7, name = "B.jpg", size = 900L, version = VERSION_B)
        val result = one(ref, listOf(impostor))
        assertEquals(MediaRefState.MISSING, result.state)
        assertEquals(MediaRefReason.ROW_NOW_DIFFERENT, result.reason)
        assertNull(result.record)
    }

    @Test
    fun providerResetWithTheSameRowIsConfirmedByPathAndSignature() {
        val ref = MediaRef.of(photo(7), "ref-00007")
        val result = one(ref, listOf(photo(7, version = VERSION_B)))
        assertEquals(MediaRefState.LIVE, result.state)
        assertEquals(MediaRefEvidence.ROW_CONFIRMED, result.evidence)
    }

    @Test
    fun recycledRowAndPathCannotBreakATieBetweenCaptureMatches() {
        val original = photo(7)
        val reset = original.copy(providerVersion = VERSION_B)
        val other = reset.copy(id = 8, relativePath = "Pictures/")
        val result = one(MediaRef.of(original, "ref-00007"), listOf(reset, other))
        assertEquals(MediaRefReason.SEVERAL_LOOKALIKES, result.reason)
        assertNull(result.record)
    }

    @Test
    fun unknownProviderVersionIsNotProofOnItsOwn() {
        val ref = MediaRef.of(photo(7, version = null), "ref-00007")
        val other = photo(7, name = "Other.jpg", size = 1L, version = null)
        assertEquals(MediaRefState.MISSING, one(ref, listOf(other)).state)
    }

    @Test
    fun movedToANewRowIsFoundByFingerprintEvenWhenRenamed() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes))
        val moved = photo(90, name = "renamed.jpg", folder = "Pictures/Sorted/", size = original.sizeBytes,
            taken = original.takenAtMillis)
        val lookalike = photo(91, name = "IMG_1.jpg", folder = "Download/", size = original.sizeBytes,
            taken = original.takenAtMillis)
        val result = one(ref, listOf(lookalike, moved), bytes = mapOf(90L to 11L, 91L to 12L))
        assertEquals(MediaRefState.RELINKED, result.state)
        assertEquals(MediaRefEvidence.FINGERPRINT, result.evidence)
        assertSame(moved, result.record)
    }

    @Test
    fun byteIdenticalCopiesAreTheSamePhotoAndTheChoiceIsStable() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes))
        val copyElsewhere = photo(60, folder = "Pictures/ChatGPT/", name = "IMG_1.jpg", size = original.sizeBytes)
        val copyRenamed = photo(50, folder = "Pictures/ChatGPT/", name = "upload.jpg", size = original.sizeBytes)
        val forward = one(ref, listOf(copyRenamed, copyElsewhere), bytes = mapOf(50L to 11L, 60L to 11L))
        val reverse = one(ref, listOf(copyElsewhere, copyRenamed), bytes = mapOf(50L to 11L, 60L to 11L))
        assertEquals(MediaRefEvidence.FINGERPRINT, forward.evidence)
        assertSame(copyElsewhere, forward.record)
        assertSame(copyElsewhere, reverse.record)
    }

    @Test
    fun aDifferentFileWithTheSameNameSizeAndDateIsRefusedByFingerprint() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes))
        val twin = photo(70, name = "IMG_1.jpg", folder = "Pictures/Other/", size = original.sizeBytes,
            taken = original.takenAtMillis)
        val result = one(ref, listOf(twin), bytes = mapOf(70L to 99L))
        assertEquals(MediaRefState.MISSING, result.state)
        assertNull(result.record)
    }

    @Test
    fun withoutAFingerprintOneNamedMatchWithCaptureDateRelinks() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001")
        val moved = photo(80, name = "IMG_1.jpg", folder = "Pictures/Sorted/", size = original.sizeBytes,
            taken = original.takenAtMillis)
        val result = one(ref, listOf(moved))
        assertEquals(MediaRefState.RELINKED, result.state)
        assertEquals(MediaRefEvidence.NAME_AND_SIGNATURE, result.evidence)
    }

    @Test
    fun withoutAFingerprintTwoNamedMatchesAreAmbiguousAndListed() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001")
        val a = photo(80, name = "IMG_1.jpg", folder = "Pictures/A/", size = original.sizeBytes, taken = original.takenAtMillis)
        val b = photo(81, name = "IMG_1.jpg", folder = "Pictures/B/", size = original.sizeBytes, taken = original.takenAtMillis)
        val result = one(ref, listOf(b, a))
        assertEquals(MediaRefState.AMBIGUOUS, result.state)
        assertEquals(MediaRefReason.SEVERAL_LOOKALIKES, result.reason)
        assertEquals(listOf(80L, 81L), result.candidates.map { it.id })
        assertNull(result.record)
    }

    @Test
    fun aWeakDateNeverRelinksOnNameAndSizeAlone() {
        val original = photo(1, source = MediaDateSource.MODIFIED)
        val ref = MediaRef.of(original, "ref-00001")
        val candidate = photo(80, name = "IMG_1.jpg", folder = "Pictures/A/", size = original.sizeBytes,
            taken = original.takenAtMillis, source = MediaDateSource.MODIFIED)
        val result = one(ref, listOf(candidate))
        assertEquals(MediaRefState.AMBIGUOUS, result.state)
        assertEquals(MediaRefReason.WEAK_MATCH_ONLY, result.reason)
    }

    @Test
    fun aCandidateWithoutACaptureDateNeverRelinksOnNameAndSize() {
        // Review finding on #1571: the stored side has a camera date, the only candidate lost its own.
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001")
        val resaved = photo(80, name = "IMG_1.jpg", folder = "Download/", size = original.sizeBytes,
            taken = original.takenAtMillis + 86_400_000L, source = MediaDateSource.MODIFIED, version = VERSION_B)
        val result = one(ref, listOf(resaved))
        assertEquals(MediaRefState.AMBIGUOUS, result.state)
        assertEquals(MediaRefReason.WEAK_MATCH_ONLY, result.reason)
        assertNull(result.record)
        assertEquals(listOf(80L), result.candidates.map { it.id })
    }

    @Test
    fun aDateReadFromTheFileNameIsNotCaptureEvidence() {
        val original = photo(1, name = "IMG-20240101-WA0001.jpg", source = MediaDateSource.FILENAME_TIMESTAMP)
        val ref = MediaRef.of(original, "ref-00001")
        assertFalse(ref.signature.isDiscriminating)
        val moved = photo(80, name = original.name, folder = "Pictures/A/", size = original.sizeBytes,
            taken = original.takenAtMillis, source = MediaDateSource.FILENAME_TIMESTAMP)
        val result = one(ref, listOf(moved))
        assertEquals(MediaRefState.AMBIGUOUS, result.state)
        assertEquals(MediaRefReason.WEAK_MATCH_ONLY, result.reason)
    }

    @Test
    fun anUnreadableLookalikeStaysAChoiceWhenAnotherWasRuledOutByItsBytes() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes))
        val other = photo(70, name = "IMG_1.jpg", folder = "Pictures/A/", size = original.sizeBytes,
            taken = original.takenAtMillis)
        val unreadable = photo(71, name = "IMG_1.jpg", folder = "Pictures/B/", size = original.sizeBytes,
            taken = original.takenAtMillis)
        val result = one(ref, listOf(other, unreadable), bytes = mapOf(70L to 99L))
        assertEquals(MediaRefState.AMBIGUOUS, result.state)
        assertEquals(MediaRefReason.WEAK_MATCH_ONLY, result.reason)
        assertEquals(listOf(71L), result.candidates.map { it.id })
        assertNull(result.record)
    }

    @Test
    fun aNewFileAtTheOldPathWithOtherContentAsksInsteadOfAttaching() {
        val ref = MediaRef.of(photo(1), "ref-00001")
        val replaced = photo(300, name = "IMG_1.jpg", size = 42L)
        val result = one(ref, listOf(replaced))
        assertEquals(MediaRefState.AMBIGUOUS, result.state)
        assertEquals(MediaRefReason.REPLACED_AT_PATH, result.reason)
        assertEquals(listOf(300L), result.candidates.map { it.id })
    }

    @Test
    fun aPhotoNeverResolvesToAVideoWithTheSameNumbers() {
        val ref = MediaRef.of(photo(1), "ref-00001")
        val video = photo(1, video = true)
        assertFalse(one(ref, listOf(video)).isResolved)
    }

    @Test
    fun unmountedStorageIsInaccessibleNotMissing() {
        val ref = MediaRef.of(photo(1, volume = "1a2b-3c4d"), "ref-00001")
        val result = one(ref, listOf(photo(2)))
        assertEquals(MediaRefState.INACCESSIBLE, result.state)
        assertEquals(MediaRefReason.VOLUME_NOT_MOUNTED, result.reason)
    }

    @Test
    fun limitedPhotoAccessIsInaccessibleNotMissing() {
        val ref = MediaRef.of(photo(1), "ref-00001")
        val result = one(ref, listOf(photo(2)), scope = MediaCatalogueScope(setOf(PRIMARY), fullAccess = false))
        assertEquals(MediaRefState.INACCESSIBLE, result.state)
        assertEquals(MediaRefReason.ACCESS_LIMITED, result.reason)
    }

    @Test
    fun fingerprintsFromDifferentByteViewsAreNotCompared() {
        val original = photo(1)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, original.sizeBytes, MediaByteView.ORIGINAL))
        val moved = photo(90, name = "x.jpg", folder = "Pictures/S/", size = original.sizeBytes, taken = original.takenAtMillis)
        // The reader can only supply the redacted view now.
        val result = MediaRefResolver.resolve(listOf(ref), listOf(moved), FULL, { record, view ->
            if (view == MediaByteView.REDACTED) fingerprint(11, record.sizeBytes, view) else null
        }).single()
        assertFalse(result.isResolved)
    }

    @Test
    fun tooManySameSizeCandidatesAreNotHashedWithoutBound() {
        val original = photo(1, size = 4096L)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, 4096L))
        var reads = 0
        val crowd = (100L until 100L + MediaRefResolver.FINGERPRINT_BUDGET_PER_REF + 1).map {
            photo(it, name = "s$it.png", folder = "Pictures/Screens/", size = 4096L)
        }
        val result = MediaRefResolver.resolve(listOf(ref), crowd, FULL, { _, _ -> reads++; null }).single()
        assertEquals(MediaRefState.AMBIGUOUS, result.state)
        assertEquals(MediaRefReason.TOO_MANY_CANDIDATES, result.reason)
        assertEquals(0, reads)
    }

    @Test
    fun crowdedBucketChecksRowAndPathOnceWithinTheSameBudget() {
        val original = photo(1, size = 4096L)
        val ref = MediaRef.of(original, "ref-00001", fingerprint(11, 4096L))
        val row = original.copy(name = "other.jpg")
        val restored = original.copy(id = 2)
        val crowd = (3L..30L).map { photo(it, size = 4096L) }
        val reads = mutableListOf<Long>()
        val result = MediaRefResolver.resolve(listOf(ref), crowd + restored + row, FULL, { candidate, view ->
            reads.add(candidate.id)
            fingerprint(if (candidate === restored) 11L else 22L, candidate.sizeBytes, view)
        }).single()
        assertSame(restored, result.record)
        assertEquals(listOf(1L, 2L), reads)
    }

    @Test
    fun signatureToleratesSwappedSidesAndUnknownFields() {
        val a = MediaSignature(10, 5, true, 4000, 3000, 0)
        assertTrue(a.agreesWith(MediaSignature(10, 5, true, 3000, 4000, 0)))
        assertTrue(a.agreesWith(MediaSignature(10, 999, false, 0, 0, 0)))
        assertFalse(a.agreesWith(MediaSignature(10, 6, true, 4000, 3000, 0)))
        assertFalse(a.agreesWith(MediaSignature(11, 5, true, 4000, 3000, 0)))
        assertFalse(MediaSignature(0, 5, true, 1, 1, 0).agreesWith(MediaSignature(0, 5, true, 1, 1, 0)))
    }

    /**
     * Scale and the falsifier for the design: a 250k catalogue, 20k references,
     * then a provider reset that renumbers every row (the new-phone case).
     * Every reference must come back to its own photo by proof, none to
     * another, with no file read.
     */
    @Test
    fun providerResetAt250kRelinksEveryReferenceToItsOwnPhoto() {
        val before = (1L..250_000L).map { photo(it, folder = "DCIM/Camera/${it % 97}/") }
        val refs = (1L..250_000L step 12).take(20_000).map { MediaRef.of(before[(it - 1).toInt()], "ref-" + it.toString().padStart(8, '0')) }
        val liveStart = System.nanoTime()
        val live = MediaRefResolver.resolve(refs, before, FULL)
        val liveMillis = (System.nanoTime() - liveStart) / 1_000_000
        assertTrue(live.all { it.state == MediaRefState.LIVE && it.evidence == MediaRefEvidence.ROW })

        // Reset: new provider version, ids shifted so every old number names a different photo.
        val after = before.map { old ->
            photo(old.id + 5, name = old.name, folder = old.relativePath, size = old.sizeBytes,
                taken = old.takenAtMillis, version = VERSION_B)
        }
        var reads = 0
        val resetStart = System.nanoTime()
        val relinked = MediaRefResolver.resolve(refs, after, FULL, { _, _ -> reads++; null })
        val resetMillis = (System.nanoTime() - resetStart) / 1_000_000
        println("ORG-0 resolver at 250,000 rows and ${refs.size} references: live ${liveMillis} ms, " +
            "after provider reset ${resetMillis} ms, file reads $reads")
        assertEquals(0, reads)
        relinked.forEach { resolution ->
            assertEquals(MediaRefState.RELINKED, resolution.state)
            assertEquals(resolution.ref.path.displayName, resolution.record!!.name)
            assertEquals(resolution.ref.signature.sizeBytes, resolution.record!!.sizeBytes)
            assertEquals(resolution.ref.row.mediaId + 5, resolution.record!!.id)
        }
        assertEquals(VERSION_A, refs.first().row.providerVersion)
        assertTrue("live pass took $liveMillis ms", liveMillis < 5_000)
        assertTrue("reset pass took $resetMillis ms", resetMillis < 10_000)
    }

    @Test
    fun bytesAtlasWroteProveOnlyTheRowTheyWereWrittenTo() {
        val own = fingerprint(5, 777_777L)
        val ref = MediaRef.of(photo(1), "ref-00001", fingerprint(1, photo(1).sizeBytes)).copy(ownWrite = own)
        fun resolve(vararg rows: MediaRecord) = MediaRefResolver.resolve(listOf(ref), rows.toList(), FULL,
            { row, view -> fingerprint(5, row.sizeBytes, view) }).single()
        val saved = resolve(photo(1, size = 777_777L))
        assertEquals(MediaRefState.LIVE, saved.state)
        assertEquals(own, saved.ownWrite)
        // The same bytes in another file are not the member.
        assertNull(resolve(photo(2, size = 777_777L)).record)
        assertNull(resolve(photo(1, size = 777_777L, video = true)).record)
    }
}
