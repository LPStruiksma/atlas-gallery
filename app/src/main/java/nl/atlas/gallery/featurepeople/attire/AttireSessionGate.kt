package nl.atlas.gallery.featurepeople.attire

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * Capture provenance and photo identity for one face observation.
 *
 * [capturedAtMs] must be null when capture time is unknown or only backed by
 * a filesystem fallback (e.g., modified/added time or date-only filename);
 * WHOLE-1 never silently falls back to file time.
 */
data class AttireFaceMoment(
    val mediaKey: String,
    val frameMs: Long? = null,
    val capturedAtMs: Long? = null
) {
    init {
        require(frameMs == null || frameMs >= 0L) { "frameMs must be non-negative" }
    }
}

/** Result of evaluating the WHOLE-1 same-session gate for two faces. */
enum class AttireSessionVerdict {
    /** Different photos, known capture times, same local calendar day, at most 3 h apart. */
    ELIGIBLE,
    /** Same photo or same video frame: two detections in one picture are a veto. */
    SAME_PHOTO_VETO,
    /** One or both capture times are unknown / non-positive. */
    ABSTAIN_UNKNOWN_TIME,
    /** Captures fall on different local calendar days (even if under 3 h across midnight). */
    ABSTAIN_DIFFERENT_DAY,
    /** Same local calendar day, but more than 3 h apart. */
    ABSTAIN_EXCEEDS_WINDOW
}

/**
 * Pure Kotlin session gate for bounded same-session attire evidence (WHOLE-1, #735).
 *
 * Two faces qualify for attire comparison only when:
 * 1. They are from different photos/frames (same photo/frame is always a veto, even if time is unknown).
 * 2. Both capture times are known positive epoch milliseconds.
 * 3. Both fall on the same local calendar day in [zone].
 * 4. Their absolute time gap is at most [MAX_SESSION_GAP_MS] (3 hours).
 */
object AttireSessionGate {
    const val MAX_SESSION_GAP_MS: Long = 3L * 60L * 60L * 1000L

    fun check(
        a: AttireFaceMoment,
        b: AttireFaceMoment,
        zone: ZoneId = ZoneId.systemDefault()
    ): AttireSessionVerdict {
        if (a.mediaKey.isNotEmpty() && a.mediaKey == b.mediaKey && a.frameMs == b.frameMs) {
            return AttireSessionVerdict.SAME_PHOTO_VETO
        }
        val ta = a.capturedAtMs
        val tb = b.capturedAtMs
        if (ta == null || tb == null || ta <= 0L || tb <= 0L) {
            return AttireSessionVerdict.ABSTAIN_UNKNOWN_TIME
        }
        val dayA = Instant.ofEpochMilli(ta).atZone(zone).toLocalDate()
        val dayB = Instant.ofEpochMilli(tb).atZone(zone).toLocalDate()
        if (dayA != dayB) {
            return AttireSessionVerdict.ABSTAIN_DIFFERENT_DAY
        }
        if (abs(ta - tb) > MAX_SESSION_GAP_MS) {
            return AttireSessionVerdict.ABSTAIN_EXCEEDS_WINDOW
        }
        return AttireSessionVerdict.ELIGIBLE
    }
}
