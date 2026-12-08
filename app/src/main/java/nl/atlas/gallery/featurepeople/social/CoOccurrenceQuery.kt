package nl.atlas.gallery.featurepeople.social

/** Equality binds a caller to the same authorized publication; not an authorization check itself. */
data class CoOccurrenceToken(
    val authorizationEpoch: Long,
    val modelVersion: String,
    val publicationGeneration: Long
)

enum class CoOccurrenceMedia { PHOTO, VIDEO }
enum class CoOccurrenceProvenance { MATCHED, CONFIRMED }

data class CoOccurrenceRow(
    val token: CoOccurrenceToken,
    val personKey: String,
    val mediaKey: String,
    val revision: Long,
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
    val revision: Long,
    val effectiveMs: Long?,
    val provenance: Map<String, CoOccurrenceProvenance>
)

sealed interface CoOccurrenceResult<out T> {
    data class Available<T>(val value: T) : CoOccurrenceResult<T>
    data object Unavailable : CoOccurrenceResult<Nothing>
}
