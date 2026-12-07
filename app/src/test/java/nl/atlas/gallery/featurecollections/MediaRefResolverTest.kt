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
    fun editInPlaceOnTheSameRowStaysLiveAndFlagsChangedContent() {
        val ref = MediaRef.of(photo(1), "ref-00001", fingerprint(1, photo(1).sizeBytes))
        val edited = photo(1, size = 777_777L)
        val result = one(ref, listOf(edited))
        assertEquals(MediaRefState.LIVE, result.state)
        assertEquals(setOf(MediaRefDrift.CONTENT_CHANGED), result.drift)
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
}
