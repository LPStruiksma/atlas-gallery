package nl.atlas.gallery.featurepeople.attire

import java.time.ZoneId
import kotlin.random.Random
import nl.atlas.gallery.featurepeople.cluster.FaceMetric
import nl.atlas.gallery.featurepeople.identity.SamePersonHypothesis

/**
 * One human-confirmed face candidate eligible for WHOLE-1 measurement.
 * Auto-added (`people_matched`) faces must never be passed here.
 */
class ConfirmedFaceCandidate(
    val faceUid: String,
    val personKey: String,
    val mediaKey: String,
    val frameMs: Long?,
    val capturedAtMs: Long,
    val box: NormalizedBox,
    faceVector: FloatArray
) {
    private val vector = faceVector.copyOf()

    internal fun rawVector(): FloatArray = vector
    fun copyVector(): FloatArray = vector.copyOf()

    val moment: AttireFaceMoment get() = AttireFaceMoment(mediaKey, frameMs, capturedAtMs)
}

/** One sampled same-session pair of confirmed faces. */
data class SampledFacePair(
    val first: ConfirmedFaceCandidate,
    val second: ConfirmedFaceCandidate,
    val positive: Boolean,
    val hardPositive: Boolean,
    val faceScore: Float
)

/**
 * Deterministic sliding-window sampler for WHOLE-1 same-session confirmed-face pairs.
 *
 * - Positive = same confirmed [ConfirmedFaceCandidate.personKey], different photos, same session.
 * - Negative = different confirmed [ConfirmedFaceCandidate.personKey], different photos, same session.
 * - Hard positive = positive whose face similarity is below [HARD_POS_FACE_FLOOR]
 *   ([SamePersonHypothesis.MEAN_PAIR_FLOOR] = 0.30, using [FaceMetric.SFACE] crowd-corrected
 *   cosine for 128-d SFace vectors, or plain cosine otherwise).
 * - Samples at most [maxPairs] (default 3,000) via deterministic stratified reservoir sampling
 *   (up to 50% negatives, 25% hard positives, 25% regular positives, redistributing unused quota).
 */
object Whole1PairSampler {
    const val DEFAULT_MAX_PAIRS = 3_000
    const val DEFAULT_SEED = 0x57484F4C4531L // "WHOLE1"
    const val HARD_POS_FACE_FLOOR = SamePersonHypothesis.MEAN_PAIR_FLOOR

    fun sample(
        faces: List<ConfirmedFaceCandidate>,
        maxPairs: Int = DEFAULT_MAX_PAIRS,
        zone: ZoneId = ZoneId.systemDefault(),
        seed: Long = DEFAULT_SEED,
        faceMetric: FaceMetric? = FaceMetric.SFACE
    ): List<SampledFacePair> {
        require(maxPairs in 1..100_000) { "Invalid maxPairs: $maxPairs" }
        if (faces.size < 2) return emptyList()

        val sorted = faces
            .filter { it.capturedAtMs > 0L }
            .sortedWith(compareBy<ConfirmedFaceCandidate> { it.capturedAtMs }
                .thenBy { it.mediaKey }
                .thenBy { it.faceUid })
        if (sorted.size < 2) return emptyList()

        // Precompute transformed face vectors once so pair scoring is fast O(d).
        val transformed = Array(sorted.size) { idx ->
            val raw = sorted[idx].rawVector()
            if (faceMetric != null && raw.size == faceMetric.dimension) {
                faceMetric.apply(raw)
            } else {
                null
            }
        }

        val negCap = (maxPairs / 2).coerceAtLeast(1)
        val hardCap = (maxPairs / 4).coerceAtLeast(1)
        val easyCap = (maxPairs - negCap - hardCap).coerceAtLeast(1)

        // Over-sample reservoirs up to maxPairs so unused capacity in one stratum can be
        // redistributed to others without a second full O(N*W) scan.
        val negRes = Reservoir<SampledFacePair>(maxPairs, Random(seed xor 0x1111L))
        val hardRes = Reservoir<SampledFacePair>(maxPairs, Random(seed xor 0x2222L))
        val easyRes = Reservoir<SampledFacePair>(maxPairs, Random(seed xor 0x3333L))

        val n = sorted.size
        for (i in 0 until n) {
            val a = sorted[i]
            val ma = a.moment
            for (j in i + 1 until n) {
                val b = sorted[j]
                if (b.capturedAtMs - a.capturedAtMs > AttireSessionGate.MAX_SESSION_GAP_MS) break
                if (AttireSessionGate.check(ma, b.moment, zone) != AttireSessionVerdict.ELIGIBLE) continue
                val positive = a.personKey == b.personKey
                val faceScore = pairFaceScore(a, transformed[i], b, transformed[j])
                val hardPositive = positive && faceScore < HARD_POS_FACE_FLOOR
                val pair = SampledFacePair(a, b, positive, hardPositive, faceScore)
                when {
                    !positive -> negRes.offer(pair)
                    hardPositive -> hardRes.offer(pair)
                    else -> easyRes.offer(pair)
                }
            }
        }

        val negList = negRes.items()
        val hardList = hardRes.items()
        val easyList = easyRes.items()

        var takeNeg = minOf(negList.size, negCap)
        var takeHard = minOf(hardList.size, hardCap)
        var takeEasy = minOf(easyList.size, easyCap)
        var remaining = maxPairs - (takeNeg + takeHard + takeEasy)

        // Redistribute any unused quota cleanly: negatives -> hard positives -> easy positives.
        if (remaining > 0 && negList.size > takeNeg) {
            val add = minOf(remaining, negList.size - takeNeg)
            takeNeg += add
            remaining -= add
        }
        if (remaining > 0 && hardList.size > takeHard) {
            val add = minOf(remaining, hardList.size - takeHard)
            takeHard += add
            remaining -= add
        }
        if (remaining > 0 && easyList.size > takeEasy) {
            val add = minOf(remaining, easyList.size - takeEasy)
            takeEasy += add
            remaining -= add
        }

        val out = ArrayList<SampledFacePair>(takeNeg + takeHard + takeEasy)
        for (i in 0 until takeNeg) out += negList[i]
        for (i in 0 until takeHard) out += hardList[i]
        for (i in 0 until takeEasy) out += easyList[i]

        // Order by session time so photos from the same session decode together and reuse cache,
        // while keeping positives and negatives naturally interleaved across sessions if time-capped.
        out.sortWith(compareBy<SampledFacePair> { it.first.capturedAtMs }
            .thenBy { it.first.mediaKey }
            .thenBy { it.second.mediaKey }
            .thenBy { it.first.faceUid }
            .thenBy { it.second.faceUid })
        return out
    }

    internal fun pairFaceScore(
        a: ConfirmedFaceCandidate,
        ta: FaceMetric.Face?,
        b: ConfirmedFaceCandidate,
        tb: FaceMetric.Face?
    ): Float {
        if (ta != null && tb != null) {
            var dot = 0f
            val va = ta.vector
            val vb = tb.vector
            for (d in va.indices) dot += va[d] * vb[d]
            return dot - 0.5f * (ta.crowd + tb.crowd)
        }
        return AttireCosine.cosine(a.rawVector(), b.rawVector())
    }

    private class Reservoir<T>(private val cap: Int, private val rng: Random) {
        private val buf = ArrayList<T>(minOf(cap, 256))
        private var seen = 0L

        fun offer(item: T) {
            seen++
            if (buf.size < cap) {
                buf += item
            } else {
                val slot = rng.nextLong(seen)
                if (slot < cap) buf[slot.toInt()] = item
            }
        }

        fun items(): List<T> = buf
    }
}
