package nl.atlas.gallery.featurepeople.attire

import java.time.ZoneId
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.identity.EvidenceLayer
import nl.atlas.gallery.featurepeople.identity.EvidenceReading
import nl.atlas.gallery.featurepeople.identity.EvidenceSource
import nl.atlas.gallery.featurepeople.identity.GroupPair
import nl.atlas.gallery.featurepeople.identity.SamePersonHypotheses

/**
 * In-memory attire features for one face observation, tagged with which crop methods succeeded.
 * Never persisted or exported off-device in WHOLE-1.
 */
class AttireFaceFeature(
    val moment: AttireFaceMoment,
    val cropAMethod: TorsoCropMethod? = null,
    val cropBMethod: TorsoCropMethod? = null,
    val s1Histogram: AttireHistogram? = null,
    s2Embedding: FloatArray? = null,
    s3Embedding: FloatArray? = null
) {
    private val s2 = s2Embedding?.copyOf()
    private val s3 = s3Embedding?.copyOf()

    fun s2Vector(): FloatArray? = s2?.copyOf()
    fun s3Vector(): FloatArray? = s3?.copyOf()

    internal fun s2Raw(): FloatArray? = s2
    internal fun s3Raw(): FloatArray? = s3
}

/**
 * WHOLE-1 (#735) bounded same-session attire [EvidenceSource].
 *
 * Contract:
 * - Only evaluates a face-proposed [GroupPair] (never originates a pair or merges identities).
 * - Returns `EvidenceReading(EvidenceLayer.ATTIRE, 0f, veto = true)` if any sampled cross-pair
 *   shares the same photo/frame.
 * - Otherwise compares only cross-pairs passing [AttireSessionGate] (known capture times, same
 *   local calendar day, at most 3 h apart, different photos) using [signal].
 * - Abstains (`null`) when no eligible cross-pair has features for [signal].
 *
 * Built and tested in WHOLE-1, kept **dormant** (not wired into the live question queue) until
 * owner-phone aggregate measurements pass the go/no-go rule in `docs/people/WHOLE_PERSON_L1.md`.
 */
class AttireEvidenceSource(
    private val signal: AttireSignalKind,
    private val features: (NativeFaceObservationId) -> AttireFaceFeature?,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val maxSamplePerGroup: Int = SamePersonHypotheses.MAX_SAMPLE
) : EvidenceSource {
    init {
        require(maxSamplePerGroup in 1..SamePersonHypotheses.MAX_SAMPLE * 4) {
            "Invalid maxSamplePerGroup: $maxSamplePerGroup"
        }
    }

    override fun read(pair: GroupPair): EvidenceReading? {
        val left = sampleMembers(pair.first.members)
        val right = sampleMembers(pair.second.members)
        val leftFeats = left.mapNotNull { features(it) }
        val rightFeats = right.mapNotNull { features(it) }
        if (leftFeats.isEmpty() || rightFeats.isEmpty()) return null

        val supports = ArrayList<Float>()
        for (a in leftFeats) {
            for (b in rightFeats) {
                when (AttireSessionGate.check(a.moment, b.moment, zone)) {
                    AttireSessionVerdict.SAME_PHOTO_VETO ->
                        return EvidenceReading(EvidenceLayer.ATTIRE, 0f, veto = true)
                    AttireSessionVerdict.ELIGIBLE -> {
                        supportFor(a, b)?.let { s ->
                            if (s.isFinite()) supports += s.coerceIn(0f, 1f)
                        }
                    }
                    AttireSessionVerdict.ABSTAIN_UNKNOWN_TIME,
                    AttireSessionVerdict.ABSTAIN_DIFFERENT_DAY,
                    AttireSessionVerdict.ABSTAIN_EXCEEDS_WINDOW -> Unit
                }
            }
        }
        if (supports.isEmpty()) return null
        supports.sort()
        val n = supports.size
        val median = if (n % 2 == 1) supports[n / 2] else (supports[n / 2 - 1] + supports[n / 2]) * 0.5f
        return EvidenceReading(EvidenceLayer.ATTIRE, median.coerceIn(0f, 1f), veto = false)
    }

    private fun supportFor(a: AttireFaceFeature, b: AttireFaceFeature): Float? = when (signal) {
        AttireSignalKind.S1_HISTOGRAM -> {
            val ha = a.s1Histogram ?: return null
            val hb = b.s1Histogram ?: return null
            AttireHistogramExtractor.similarity(ha, hb)
        }
        AttireSignalKind.S2_SIGLIP_CROP_A -> {
            val va = a.s2Raw() ?: return null
            val vb = b.s2Raw() ?: return null
            AttireCosine.cosineToSupport(AttireCosine.cosine(va, vb))
        }
        AttireSignalKind.S3_SIGLIP_CROP_B -> {
            val va = a.s3Raw() ?: return null
            val vb = b.s3Raw() ?: return null
            AttireCosine.cosineToSupport(AttireCosine.cosine(va, vb))
        }
    }

    private fun sampleMembers(members: List<NativeFaceObservationId>): List<NativeFaceObservationId> {
        if (members.size <= maxSamplePerGroup) return members
        val count = maxSamplePerGroup
        return List(count) { i -> members[(i.toLong() * members.size / count).toInt()] }
    }
}
