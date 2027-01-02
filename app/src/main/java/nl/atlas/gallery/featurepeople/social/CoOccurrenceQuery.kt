package nl.atlas.gallery.featurepeople.social

/** A typed, non-identifying refusal or projection failure. */
data class CoOccurrenceFailure(
    val code: String,
    val stage: String,
    /** Exact non-private stop/error detail; never include person/media keys, names or URIs. */
    val detail: String,
    val membershipRows: Int? = null,
    val moments: Int? = null
)
/** Equality binds a caller to the same authorized publication; not an authorization check itself. */
data class CoOccurrenceToken(
    val authorizationEpoch: String,
    val modelVersion: String,
    val publicationGeneration: String
)

enum class CoOccurrenceMedia { PHOTO, VIDEO }
enum class CoOccurrenceProvenance { MATCHED, CONFIRMED }

data class CoOccurrenceRow(
    val token: CoOccurrenceToken,
    val personKey: String,
    val mediaKey: String,
    val revision: String,
    val media: CoOccurrenceMedia,
    val captureMs: Long?,
    val frameMs: Long?,
    val provenance: CoOccurrenceProvenance
)

/** The adapter must supply an immutable, authorized projection of published People. */
data class CoOccurrenceSnapshot(val token: CoOccurrenceToken, val rows: List<CoOccurrenceRow>)

data class CoOccurrenceMomentKey(val mediaKey: String, val frameMs: Long?)

data class CoOccurrencePair(
    val personKey: String,
    val photoCount: Int,
    val frameCount: Int,
    val sessionCount: Int,
    val firstDirectMs: Long?,
    val lastDirectMs: Long?,
    val firstSessionMs: Long?,
    val lastSessionMs: Long?
) {
    val directCount: Int get() = photoCount + frameCount
}

/** Provenance is for the selected people in this exact moment, not a relationship inference. */
data class CoOccurrenceEvidence(
    val key: CoOccurrenceMomentKey,
    val revision: String,
    val effectiveMs: Long?,
    val provenance: Map<String, CoOccurrenceProvenance>
)

sealed interface CoOccurrenceResult<out T> {
    data class Available<T>(val value: T) : CoOccurrenceResult<T>
    data class Unavailable(val failure: CoOccurrenceFailure) : CoOccurrenceResult<Nothing>
}
