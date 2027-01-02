package nl.atlas.gallery.featurepeopleui

import java.util.Locale
import nl.atlas.gallery.peopleScanLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleContractTest {
    private val mediaUri = "content://media/external/images/media/42"

    @Test fun unavailableDiscoveryNeverOffersFalseIndexingClaim() {
        val state = FaceDiscoveryUiState()
        assertEquals(FaceDiscoveryPhase.UNAVAILABLE, state.phase)
        assertNull("nothing true to say without a scanner", peopleScanLine(state, Locale.US))
        assertFalse(state.isBusy)
    }

    @Test fun staleScannerStatusCannotEscapePermissionReselection() {
        val old = FaceDiscoveryUiState(
            phase = FaceDiscoveryPhase.SCANNING, processed = 4, eligible = 8,
            unknownObservations = 3, observedPermissionEpoch = "grant-7"
        )
        assertEquals(FaceDiscoveryPhase.UNAVAILABLE, old.restrictedToGrant("grant-8").phase)
        assertEquals(0, old.restrictedToGrant(null).unknownObservations)
        assertTrue(old.restrictedToGrant("grant-7") === old)
        val malformed = FaceDiscoveryUiState(
            FaceDiscoveryPhase.UNAVAILABLE, unknownObservations = 88,
            observedPermissionEpoch = "old")
        assertEquals(0, malformed.restrictedToGrant("new").unknownObservations)
    }

    @Test fun detectorReviewCannotApproveIdentityOrMergePeople() {
        assertEquals(
            setOf(DetectionReviewChoice.UNREVIEWED, DetectionReviewChoice.LATER,
                DetectionReviewChoice.NOT_A_FACE),
            DetectionReviewChoice.entries.toSet()
        )
        val key = DetectedFaceReviewKey(
            nativeFaceUid = "a".repeat(32),
            canonicalMediaKey = "content://media/fictional/images/42",
            sourceRevision = "revision-1", detectorVersion = "detector-1",
            permissionEpoch = "grant-7", ordinal = 0
        )
        val obs = DetectedFaceReviewCandidate(
            key = key, title = "Unknown face", explanation = "Detection only"
        )
        assertEquals(DetectionReviewChoice.UNREVIEWED, obs.decision)
        assertTrue(key.validFor("grant-7"))
        assertFalse(key.validFor("grant-8"))
        assertFalse(key.validFor(null))
        assertEquals(
            NativeFaceReviewCommand("grant-7", "a".repeat(32), DetectionReviewChoice.LATER),
            nativeReviewCommandOrNull(key, DetectionReviewChoice.LATER, "grant-7")
        )
        assertNull(nativeReviewCommandOrNull(key, DetectionReviewChoice.NOT_A_FACE, "grant-8"))
        assertNull(nativeReviewCommandOrNull(key, DetectionReviewChoice.UNREVIEWED, null))
        try {
            key.copy(nativeFaceUid = "7") // Numeric face IDs MUST NOT be usable.
            throw AssertionError("numeric face ID accepted as native observation")
        } catch (_: IllegalArgumentException) { }
        try {
            key.copy(nativeFaceUid = "A".repeat(32))
            throw AssertionError("uppercase or noncanonical observation UID accepted")
        } catch (_: IllegalArgumentException) { }
        try {
            key.copy(ordinal = 32)
            throw AssertionError("out-of-range detector ordinal was accepted")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun holdStatesAreExplicitAndDoNotSuggestScanning() {
        val permissions = FaceDiscoveryUiState(
            FaceDiscoveryPhase.PERMISSION_REQUIRED, observedPermissionEpoch = "grant-7")
        assertEquals("Needs photo access", peopleScanLine(permissions, Locale.US))
        assertEquals("Paused, storage almost full",
            peopleScanLine(FaceDiscoveryUiState(FaceDiscoveryPhase.STORAGE_LOW), Locale.US))
        assertEquals("Paused, battery low",
            peopleScanLine(FaceDiscoveryUiState(FaceDiscoveryPhase.BATTERY_LOW), Locale.US))
    }

    @Test fun zeroFaceCountNeedsVerifiedCurrentGrantAndRevision() {
        assertNull(IndexedFaceCount(0, false, "epoch", "grant", "rev", mediaUri)
            .knownTotalFor(mediaUri, "grant", "rev"))
        assertNull(IndexedFaceCount(0, true, "", "grant", "rev", mediaUri)
            .knownTotalFor(mediaUri, "grant", "rev"))
        val count = IndexedFaceCount(0, true, "sealed", "grant1", "media-rev1", mediaUri)
        assertNull(count.knownTotalFor(mediaUri, null, "media-rev1"))
        assertNull(count.knownTotalFor(mediaUri, "grant2", "media-rev1"))
        assertNull(count.knownTotalFor(mediaUri, "grant1", "media-rev2"))
        assertEquals(0, count.knownTotalFor(mediaUri, "grant1", "media-rev1"))
        assertNull(count.knownTotalFor("content://media/another/item", "grant1", "media-rev1"))
    }
}
