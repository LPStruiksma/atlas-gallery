package nl.atlas.gallery.featurepeopleui

/**
 * State published by a REAL on-device face-index owner (Lane P/I).
 * Never infer discovery availability from media count or imported profiles.
 * All counters refer to accessible material in the CURRENT permission epoch.
 */
enum class FaceDiscoveryPhase {
    UNAVAILABLE, READY, QUEUED, SCANNING, GROUPING, PAUSED, FINISHED, FAILED,
    PERMISSION_REQUIRED, BATTERY_LOW, WAITING_FOR_CHARGER, STORAGE_LOW, REVIEW_AVAILABLE
}

data class FaceDiscoveryUiState(
    val phase: FaceDiscoveryPhase = FaceDiscoveryPhase.UNAVAILABLE,
    val processed: Int = 0,
    val eligible: Int = 0,
    val unknownObservations: Int = 0,
    val errorMessage: String? = null,
    /** Authoritative grant epoch from Lane I; never reuse across selection changes. */
    val observedPermissionEpoch: String? = null,
    /** Concrete foreground guard or stop reason; never a media identifier. */
    val statusNote: String? = null
) {
    init {
        require(processed >= 0 && eligible >= 0 && processed <= eligible)
        require(unknownObservations >= 0)
    }

    val progress: Float? get() = if (eligible > 0) processed.toFloat() / eligible else null
    val isBusy: Boolean get() = phase == FaceDiscoveryPhase.QUEUED ||
        phase == FaceDiscoveryPhase.SCANNING ||
        phase == FaceDiscoveryPhase.GROUPING

    /** Revocation/reselection must immediately hide stale scanner status/counts. */
    fun restrictedToGrant(currentPermissionEpoch: String?): FaceDiscoveryUiState =
        if (currentPermissionEpoch != null &&
            observedPermissionEpoch == currentPermissionEpoch) this
        else FaceDiscoveryUiState()
}

data class PeopleProfileUi(
    val personId: Long,
    val name: String,
    val accessiblePhotos: Int,
    val confirmedPhotoReferences: Int,
    /** Only a permission-checked, MediaStore URI may be passed, never a raw imported path. */
    val coverUri: String? = null,
    /** Dates computed from the same authorized distinct-media projection. */
    val firstAppearanceMs: Long? = null,
    val mostRecentAppearanceMs: Long? = null
) {
    init {
        require(accessiblePhotos >= 0 && confirmedPhotoReferences >= accessiblePhotos)
    }
}

data class PeopleHomeUiState(
    val discovery: FaceDiscoveryUiState = FaceDiscoveryUiState(),
    val profiles: List<PeopleProfileUi> = emptyList(),
    val importedConfirmedLabels: Boolean = profiles.isNotEmpty()
)

/**
 * Exactly mirrors Lane P's UNKNOWN observation review journal, not a cross-photo
 * identity decision. "Same person" is deliberately impossible in this API.
 * UNREVIEWED restores a previous reversible skip/not-a-face decision.
 */
enum class DetectionReviewChoice { UNREVIEWED, LATER, NOT_A_FACE }

/**
 * Every observation decision is scoped to one revision of one visible media
 * item, one detector and one Android grant. Face ordinal alone is NEVER an ID.
 * Mirrors Lane P's UnknownFaceObservation; there is no synthetic person_id.
 */
data class DetectedFaceReviewKey(
    /** X's random installation-local 32-lowercase-hex face_uid. NEVER an imported face_id. */
    val nativeFaceUid: String,
    val canonicalMediaKey: String,
    val sourceRevision: String,
    val detectorVersion: String,
    val permissionEpoch: String,
    val ordinal: Int
) {
    init {
        require(nativeFaceUid.length == 32 && nativeFaceUid.all {
            it in '0'..'9' || it in 'a'..'f'
        }) { "Native face observation UID must be a 32-character lowercase hex token" }
        require(listOf(canonicalMediaKey, sourceRevision, detectorVersion,
            permissionEpoch).all { it.isNotBlank() })
        require(ordinal in 0 until 32) // Lane P FaceDiscoveryContract.MAX_FACES_PER_IMAGE
    }

    fun validFor(currentPermissionEpoch: String?): Boolean =
        !currentPermissionEpoch.isNullOrBlank() && permissionEpoch == currentPermissionEpoch
}

/**
 * Exact persistence command: the ONLY native review target is X's stable UID,
 * paired with the current permission grant. The DB, not the UI, must verify
 * that the UID still refers to a processed observation in this active grant.
 */
data class NativeFaceReviewCommand(
    val permissionEpoch: String,
    val nativeFaceUid: String,
    val decision: DetectionReviewChoice
)

/** Prevent old/regranted observation buttons from even constructing a write. */
fun nativeReviewCommandOrNull(
    key: DetectedFaceReviewKey,
    decision: DetectionReviewChoice,
    currentPermissionEpoch: String?
): NativeFaceReviewCommand? = if (key.validFor(currentPermissionEpoch)) {
    NativeFaceReviewCommand(key.permissionEpoch, key.nativeFaceUid, decision)
} else null

/** UI title and description are not an identity match score or recognized name. */
data class DetectedFaceReviewCandidate(
    val key: DetectedFaceReviewKey,
    val title: String,
    val explanation: String,
    val decision: DetectionReviewChoice = DetectionReviewChoice.UNREVIEWED
)

data class PeopleActionAvailability(
    val mayStartScan: Boolean = false,
    val mayPauseScan: Boolean = false,
    val mayResumeScan: Boolean = false,
    val mayOpenReview: Boolean = false
)
