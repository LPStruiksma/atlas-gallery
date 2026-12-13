package nl.atlas.gallery.featurepeople.attire

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Whole1MetricsAndSamplerTest {
    private val utc = ZoneId.of("UTC")

    private fun epochMs(day: Int, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(2026, 8, day, hour, minute, 0, 0, utc).toInstant().toEpochMilli()

    @Test
    fun rocAucHandlesPerfectReversedTiedAndEmptyInputs() {
        assertEquals(1.0, Whole1Metrics.rocAuc(listOf(0.8f, 0.9f), listOf(0.1f, 0.2f))!!, 1e-6)
        assertEquals(0.0, Whole1Metrics.rocAuc(listOf(0.1f, 0.2f), listOf(0.8f, 0.9f))!!, 1e-6)
        assertEquals(0.5, Whole1Metrics.rocAuc(listOf(0.5f, 0.5f), listOf(0.5f, 0.5f))!!, 1e-6)
        assertNull(Whole1Metrics.rocAuc(emptyList(), listOf(0.1f)))
        assertNull(Whole1Metrics.rocAuc(listOf(0.8f), emptyList()))
    }

    @Test
    fun negOnePercentRescueCountsOnlyHardPositivesAbove99thPercentileOfNegatives() {
        // 100 negatives: 0.01 .. 1.00 -> 99th percentile (index 98) is 0.99.
        val negs = (1..100).map { it / 100f }
        val thr = Whole1Metrics.negOnePercentThreshold(negs)!!
        assertEquals(0.99f, thr, 1e-5f)

        // Hard positives: 0.995 beats 0.99; 0.99 ties (not >); 0.50 below; null missing crop_b.
        val rescued = Whole1Metrics.countRescued(listOf(0.995f, 0.99f, 0.50f, null), thr)
        assertEquals(1, rescued)
    }

    @Test
    fun formatLineMatchesContractAndNeverLeaksNamesOrIdsOrPaths() {
        val obs = listOf(
            Whole1PairObservation(positive = true, hardPositive = true, s1 = 0.85f, s2 = 0.92f, s3 = 0.94f),
            Whole1PairObservation(positive = true, hardPositive = true, s1 = 0.40f, s2 = 0.88f, s3 = null),
            Whole1PairObservation(positive = true, hardPositive = false, s1 = 0.90f, s2 = 0.95f, s3 = 0.96f),
            Whole1PairObservation(positive = false, hardPositive = false, s1 = 0.30f, s2 = 0.20f, s3 = 0.15f),
            Whole1PairObservation(positive = false, hardPositive = false, s1 = 0.50f, s2 = 0.40f, s3 = 0.35f)
        )
        val summary = Whole1Metrics.summarize(
            observations = obs,
            s1Ms = listOf(1.0, 2.0, 3.0, 4.0),
            s2Ms = listOf(40.0, 50.0, 60.0, 70.0),
            s3Ms = listOf(80.0, 90.0, 100.0),
            cropBFound = 3,
            cropBTotal = 4,
            stopReason = "ok"
        )
        val line = Whole1Metrics.formatLine(summary)
        assertEquals(
            "whole1: v=1 pos=3 neg=2 hard_pos=2 | S1 auc=0.833 S2 auc=1.000 S3 auc=1.000 | " +
                "at neg-1%: S1 rescued=1/2 S2 rescued=2/2 S3 rescued=1/2 | crop_b_found=3/4 | " +
                "ms p50/p95 S1 2.0/4.0 S2 50.0/70.0 S3 90.0/100.0 | stop=ok",
            line
        )

        // Exact stop reason is preserved, never swapped for UNKNOWN/error; embedded paths are stripped.
        val errLine = Whole1Metrics.formatLine(
            Whole1Metrics.empty("model_load_failed:siglip2:IOException:missing /data/user/0/nl.atlas/model.onnx")
        )
        assertTrue(errLine.contains("stop=model_load_failed:siglip2:IOException:missing <path>"))
        assertFalse(errLine.contains("/data/user"))
        assertFalse(errLine.contains("UNKNOWN"))
    }

    @Test
    fun pairSamplerSeparatesPositiveNegativeHardPositiveAndRespectsSessionAndCap() {
        val box = NormalizedBox(0.3f, 0.2f, 0.5f, 0.4f)
        val vAliceFront = floatArrayOf(1f, 0f, 0f, 0f)
        val vAliceBack = floatArrayOf(0.1f, 0.995f, 0f, 0f) // cosine 0.1 < 0.30 -> hard positive!
        val vBob = floatArrayOf(0f, 0f, 1f, 0f)

        val faces = listOf(
            // Session 1: Alice front (p1), Alice back (p2, +30m), Bob (p2, same photo as Alice back!),
            // Bob (p3, +60m), Alice front next day (p4 -> excluded)
            ConfirmedFaceCandidate("f1", "person-alice", "p1", null, epochMs(10, 10, 0), box, vAliceFront),
            ConfirmedFaceCandidate("f2", "person-alice", "p2", null, epochMs(10, 10, 30), box, vAliceBack),
            ConfirmedFaceCandidate("f3", "person-bob", "p2", null, epochMs(10, 10, 30), box, vBob),
            ConfirmedFaceCandidate("f4", "person-bob", "p3", null, epochMs(10, 11, 0), box, vBob),
            ConfirmedFaceCandidate("f5", "person-alice", "p4", null, epochMs(11, 10, 0), box, vAliceFront)
        )
        val pairs = Whole1PairSampler.sample(faces, maxPairs = 100, zone = utc, faceMetric = null)
        // Qualifying pairs:
        // (f1, f2): pos, hardPos (cos 0.1 < 0.30)
        // (f1, f3): neg (p1 vs p2)
        // (f1, f4): neg (p1 vs p3)
        // (f2, f3): same photo p2 -> VETOED (not sampled!)
        // (f2, f4): neg (p2 vs p3)
        // (f3, f4): pos, NOT hardPos (cos 1.0 >= 0.30)
        // f5: different day -> excluded!
        assertEquals(5, pairs.size)
        assertEquals(2, pairs.count { it.positive })
        assertEquals(1, pairs.count { it.hardPositive })
        assertEquals(3, pairs.count { !it.positive })
        assertFalse(pairs.any { it.first.mediaKey == it.second.mediaKey })

        // Cap respected deterministically.
        val capped1 = Whole1PairSampler.sample(faces, maxPairs = 3, zone = utc, faceMetric = null)
        val capped2 = Whole1PairSampler.sample(faces, maxPairs = 3, zone = utc, faceMetric = null)
        assertEquals(3, capped1.size)
        assertEquals(capped1.map { it.first.faceUid to it.second.faceUid },
            capped2.map { it.first.faceUid to it.second.faceUid })
    }
}
