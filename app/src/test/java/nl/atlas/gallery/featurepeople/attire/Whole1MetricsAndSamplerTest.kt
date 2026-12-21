package nl.atlas.gallery.featurepeople.attire

import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
    fun rawDiagnosticsPreserveUnicodeNeverTruncateWithoutFullRecordAndPointToPersistedStoreWhenShortened() {
        val nonAsciiLongReason = "model_load_failed:siglip2:IOException:décodage échoué — café naïve 日本語 " +
            "detail=".repeat(45) + "TAIL_MARKER_Ω"
        assertTrue(nonAsciiLongReason.length > Whole1Metrics.EXPORT_STOP_MAX_CHARS)

        // Without a fullRecordRef, the export line is the only copy: must NEVER truncate and must keep Unicode.
        val noRefLine = Whole1Metrics.formatLine(Whole1Metrics.empty(nonAsciiLongReason))
        assertTrue("Unicode details must survive", noRefLine.contains("décodage échoué — café naïve 日本語"))
        assertTrue("Untruncated tail must survive when no fullRecordRef exists", noRefLine.contains("TAIL_MARKER_Ω"))
        assertFalse(noRefLine.contains("[truncated"))

        // With a persisted full diagnostic record, the size-bound export is explicitly marked and points to it.
        val tmpDir = createTempDirectory("whole1-diag-test").toFile()
        try {
            val file = File(tmpDir, Whole1DiagnosticStore.RELATIVE_PATH)
            val store = Whole1DiagnosticStore(file)
            val cause = IOException("root cause façade /storage/emulated/0/DCIM/private.jpg")
            val top = IllegalStateException(nonAsciiLongReason, cause)
            assertTrue(
                store.write(
                    timestampUtc = "2026-12-21T09:00:00Z",
                    stage = "model_load:siglip2",
                    stopReason = nonAsciiLongReason,
                    state = mapOf("sampled_pairs" to 12, "elapsed_ms" to 42),
                    failures = listOf(Whole1FailureEntry.fromThrowable("model_load:siglip2", top))
                )
            )
            val persisted = store.read()
            assertNotNull(persisted)
            assertTrue("Persisted record must keep full Unicode reason", persisted!!.contains("TAIL_MARKER_Ω"))
            assertTrue("Persisted record must keep non-ASCII text", persisted.contains("décodage échoué — café naïve 日本語"))
            assertTrue("Persisted record must keep stack trace", persisted.contains("stack_trace:"))
            assertTrue("Persisted record must keep root cause", persisted.contains("root cause façade <path>"))
            assertFalse("Private path must be omitted by content", persisted.contains("/storage/emulated/0"))

            val withRefLine = Whole1Metrics.formatLine(
                Whole1Metrics.empty(nonAsciiLongReason, fullRecordRef = Whole1DiagnosticStore.DISPLAY_PATH)
            )
            assertTrue("Shortened export preserves Unicode prefix", withRefLine.contains("décodage échoué — café naïve 日本語"))
            assertTrue(
                "Shortened export marks truncation and points to full record",
                withRefLine.contains("[truncated ${nonAsciiLongReason.length}c; full=${Whole1DiagnosticStore.DISPLAY_PATH}]")
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun partialAndTotalDecodeFailuresRetainEveryFailureAndNeverReportUnqualifiedOk() = runBlocking {
        val box = NormalizedBox(0.3f, 0.2f, 0.5f, 0.4f)
        val vec = floatArrayOf(1f, 0f, 0f, 0f)
        val faces = listOf(
            ConfirmedFaceCandidate("f1", "person-a", "p1", null, epochMs(10, 10, 0), box, vec),
            ConfirmedFaceCandidate("f2", "person-a", "p2", null, epochMs(10, 10, 10), box, vec),
            ConfirmedFaceCandidate("f3", "person-b", "p3", null, epochMs(10, 10, 20), box, vec),
            ConfirmedFaceCandidate("f4", "person-b", "p4", null, epochMs(10, 10, 30), box, vec)
        )
        val sampled = Whole1PairSampler.sample(faces, maxPairs = 100, zone = utc, faceMetric = null)
        assertEquals(6, sampled.size)
        val photoByKey = faces.associate { f ->
            f.mediaKey to Whole1DiagnosticsRunner.AuthorizedPhotoEntry(
                mediaKey = f.mediaKey,
                revision = "rev-1",
                uri = "content://synthetic/${f.mediaKey}",
                takenAtMillis = f.capturedAtMs
            )
        }

        val tmpDir = createTempDirectory("whole1-partial-test").toFile()
        try {
            val diagFile = File(tmpDir, Whole1DiagnosticStore.RELATIVE_PATH)
            val store = Whole1DiagnosticStore(diagFile)
            val logged = ArrayList<Pair<String, Throwable?>>()
            val dummyHist = AttireHistogram(
                colorBins = FloatArray(AttireHistogram.COLOR_BINS) { 1f / AttireHistogram.COLOR_BINS },
                textureBins = FloatArray(AttireHistogram.TEXTURE_BINS) { 1f / AttireHistogram.TEXTURE_BINS }
            )

            // p1 throws IOException (with non-ASCII + path), p4 returns null frame; p2 and p3 succeed!
            val partial = Whole1DiagnosticsRunner.evaluateSampledPairsCore(
                sampled = sampled,
                photoByKey = photoByKey,
                grantStillCurrent = { true },
                timeBudgetMs = 60_000L,
                startMs = 1_000L,
                clockMs = { 1_100L },
                decodePhoto = { entry ->
                    when (entry.mediaKey) {
                        "p1" -> throw IOException("corrupt EXIF café at content://media/external/images/media/99")
                        "p4" -> null
                        else -> Whole1DiagnosticsRunner.DecodedFrame(IntArray(4), 2, 2)
                    }
                },
                evaluatePhoto = { _, inputs ->
                    inputs.map { input ->
                        AttirePhotoFaceResult(
                            faceUid = input.faceUid,
                            feature = AttireFaceFeature(
                                moment = input.moment,
                                cropAMethod = TorsoCropMethod.GEOMETRIC_A,
                                cropBMethod = null,
                                s1Histogram = dummyHist,
                                s2Embedding = floatArrayOf(1f, 0f),
                                s3Embedding = null
                            ),
                            s1Ms = 1.0,
                            s2Ms = 10.0,
                            s3Ms = null,
                            cropBFound = false
                        )
                    }
                },
                diagnosticStore = store,
                logFailure = { msg, err -> logged += msg to err }
            )

            // Pair (p2, p3) succeeded (1 negative), while 5 pairs involving p1/p4 were skipped.
            assertEquals(0, partial.pos)
            assertEquals(1, partial.neg)
            assertFalse("Partial failure must never report stop=ok", partial.stopReason == "ok")
            assertTrue("Expected partial_decode_failures prefix, got ${partial.stopReason}",
                partial.stopReason.startsWith("partial_decode_failures(photos=2,errors=2,skipped_pairs=5:"))
            assertTrue("First decode error must be retained", partial.stopReason.contains("corrupt EXIF café at <path>"))
            assertTrue("Second null-frame error must be retained", partial.stopReason.contains("decode_photo_null:decoder returned null frame"))
            assertEquals(Whole1DiagnosticStore.DISPLAY_PATH, partial.fullRecordRef)
            assertEquals(2, logged.size)
            assertTrue(logged[0].second is IOException)

            val partialLine = Whole1Metrics.formatLine(partial)
            assertTrue(partialLine.contains("[full=${Whole1DiagnosticStore.DISPLAY_PATH}]"))
            assertFalse(partialLine.contains("content://"))

            val savedRecord = store.read()!!
            assertTrue(savedRecord.contains("failure_count=2"))
            assertTrue(savedRecord.contains("--- failure #1 stage=decode_photo ---"))
            assertTrue(savedRecord.contains("--- failure #2 stage=decode_photo_null ---"))
            assertTrue(savedRecord.contains("corrupt EXIF café at <path>"))
            assertTrue(savedRecord.contains("stack_trace:"))
            assertFalse(savedRecord.contains("content://media/external"))

            // Total decode failure with two distinct exceptions keeps BOTH reasons (never overwrites first).
            val total = Whole1DiagnosticsRunner.evaluateSampledPairsCore(
                sampled = sampled,
                photoByKey = photoByKey,
                grantStillCurrent = { true },
                timeBudgetMs = 60_000L,
                startMs = 1_000L,
                clockMs = { 1_100L },
                decodePhoto = { entry ->
                    when (entry.mediaKey) {
                        "p1", "p2" -> throw IOException("first_err_alpha")
                        else -> throw SecurityException("second_err_beta")
                    }
                },
                evaluatePhoto = { _, _ -> emptyList() },
                diagnosticStore = store,
                logFailure = { _, _ -> }
            )
            assertEquals(0, total.pos)
            assertEquals(0, total.neg)
            assertTrue(total.stopReason.startsWith("decode_failed(photos=4,errors=4,skipped_pairs=6:"))
            assertTrue("First exception must survive", total.stopReason.contains("first_err_alpha"))
            assertTrue("Second exception must survive", total.stopReason.contains("second_err_beta"))
            assertEquals(Whole1DiagnosticStore.DISPLAY_PATH, total.fullRecordRef)
            val totalRecord = store.read()!!
            assertTrue(totalRecord.contains("failure_count=4"))
            assertTrue(totalRecord.contains("first_err_alpha"))
            assertTrue(totalRecord.contains("second_err_beta"))
        } finally {
            tmpDir.deleteRecursively()
        }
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

    @Test
    fun pairSamplerHonorsDeadlineAndCancellationOnLargeSingleSession() {
        val box = NormalizedBox(0.3f, 0.2f, 0.5f, 0.4f)
        val vec = floatArrayOf(1f, 0f, 0f, 0f)
        val baseTime = epochMs(10, 10, 0)
        // 400 faces in one 3-hour session -> 79,800 candidate pairs.
        val largeSession = (0 until 400).map { i ->
            ConfirmedFaceCandidate(
                faceUid = "f$i",
                personKey = "person-${i % 20}",
                mediaKey = "photo-$i",
                frameMs = null,
                capturedAtMs = baseTime + i * 1_000L,
                box = box,
                faceVector = vec
            )
        }

        // Deadline fires after a few polls: stops far short of all 79,800 pairs.
        var deadlinePolls = 0
        val timedOut = Whole1PairSampler.sampleWithBudget(
            faces = largeSession,
            maxPairs = 3_000,
            zone = utc,
            faceMetric = null,
            isDeadlineExceeded = { ++deadlinePolls > 5 },
            checkInterval = 32
        )
        assertTrue("Expected budgetExceeded=true when deadline fires", timedOut.budgetExceeded)
        assertTrue(
            "Expected early stop well below 79,800 pairs, inspected=${timedOut.pairsInspected}",
            timedOut.pairsInspected < 1_000L
        )

        // Cooperative cancellation propagates CancellationException immediately.
        var cancelPolls = 0
        try {
            Whole1PairSampler.sampleWithBudget(
                faces = largeSession,
                maxPairs = 3_000,
                zone = utc,
                faceMetric = null,
                checkCancelled = {
                    if (++cancelPolls > 4) throw CancellationException("cancelled mid-sampling")
                },
                checkInterval = 32
            )
            fail("Expected CancellationException during sampling")
        } catch (expected: CancellationException) {
            assertEquals("cancelled mid-sampling", expected.message)
        }
    }
}
