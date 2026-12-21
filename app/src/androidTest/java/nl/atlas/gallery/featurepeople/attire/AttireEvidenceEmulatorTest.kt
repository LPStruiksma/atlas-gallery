package nl.atlas.gallery.featurepeople.attire

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featurepersistence.FaceEmbeddingVectorCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WHOLE-1 (#735) emulator proof on synthetic rendered standing figures (never real photos).
 *
 * Runs the bundled MediaPipe person detector + BlazePose + SigLIP 2 models end to end on
 * synthetic figures wearing two distinct shirts in one session, verifies S1/S2/S3 separation,
 * crop (b) detection, confirmed-only DB filtering, and emits the synthetic `whole1:` line to
 * `ATLAS_SCALE` logcat so CI logs capture the exact measured line and ms/crop.
 */
@RunWith(AndroidJUnit4::class)
class AttireEvidenceEmulatorTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val utc = ZoneId.of("UTC")

    @Test
    fun bundledModelsRunS1S2S3EndToEndOnSyntheticFiguresAndReportWhole1Line() = runBlocking {
        val t0 = ZonedDateTime.of(2026, 7, 15, 14, 0, 0, 0, utc).toInstant().toEpochMilli()

        // Same synthetic figure geometry proven in OnnxPoseEstimatorTest, rendered in two
        // distinct shirts (Person A: solid royal blue; Person B: bright crimson with light band)
        // with small horizontal shifts and background tone shifts across photos in one session.
        val frames = mapOf(
            "syn-a1" to figureArgb(dx = -16, shirtRgb = 0x224EA8, striped = false, bgRgb = 0xF0F0F0),
            "syn-a2" to figureArgb(dx = 16, shirtRgb = 0x224EA8, striped = false, bgRgb = 0xE2E8F0),
            "syn-b1" to figureArgb(dx = -12, shirtRgb = 0xD02424, striped = true, bgRgb = 0xECEAE6),
            "syn-b2" to figureArgb(dx = 14, shirtRgb = 0xD02424, striped = true, bgRgb = 0xE5E0DC)
        )

        fun faceBox(dx: Int): NormalizedBox = NormalizedBox(
            left = (218 + dx).toFloat() / W,
            top = 192f / H,
            right = (262 + dx).toFloat() / W,
            bottom = 244f / H
        )

        // Orthogonal synthetic 4-d face vectors so both same-person pairs have face cosine 0.0
        // (< 0.30 question floor) and exercise the `hard_pos` rescue metric end to end.
        val candidates = listOf(
            ConfirmedFaceCandidate(
                "00000000000000000000000000000001", "synthetic-person-a", "syn-a1", null,
                t0, faceBox(-16), floatArrayOf(1f, 0f, 0f, 0f)
            ),
            ConfirmedFaceCandidate(
                "00000000000000000000000000000002", "synthetic-person-a", "syn-a2", null,
                t0 + 20 * 60_000L, faceBox(16), floatArrayOf(0f, 1f, 0f, 0f)
            ),
            ConfirmedFaceCandidate(
                "00000000000000000000000000000003", "synthetic-person-b", "syn-b1", null,
                t0 + 35 * 60_000L, faceBox(-12), floatArrayOf(0f, 0f, 1f, 0f)
            ),
            ConfirmedFaceCandidate(
                "00000000000000000000000000000004", "synthetic-person-b", "syn-b2", null,
                t0 + 50 * 60_000L, faceBox(14), floatArrayOf(0f, 0f, 0f, 1f)
            )
        )

        val sampled = Whole1PairSampler.sample(candidates, maxPairs = 100, zone = utc, faceMetric = null)
        assertEquals(6, sampled.size) // 2 hard positives + 4 co-occurring negatives

        val photoByKey = candidates.associate { c ->
            c.mediaKey to Whole1DiagnosticsRunner.AuthorizedPhotoEntry(
                mediaKey = c.mediaKey,
                revision = "rev-1",
                uri = "content://synthetic/${c.mediaKey}",
                takenAtMillis = c.capturedAtMs
            )
        }

        val summary = Whole1DiagnosticsRunner.evaluateSampledPairs(
            context = context,
            sampled = sampled,
            photoByKey = photoByKey,
            grantStillCurrent = { true },
            timeBudgetMs = Whole1DiagnosticsRunner.DEFAULT_TIME_BUDGET_MS,
            decodePhoto = { entry ->
                Whole1DiagnosticsRunner.DecodedFrame(frames.getValue(entry.mediaKey), W, H)
            }
        )
        val line = Whole1Metrics.formatLine(summary)
        Log.i("ATLAS_SCALE", "WHOLE1_SYNTHETIC $line")
        println("WHOLE1_SYNTHETIC $line")

        assertEquals(2, summary.pos)
        assertEquals(4, summary.neg)
        assertEquals(2, summary.hardPos)
        assertEquals("ok", summary.stopReason)
        assertEquals(4, summary.cropBTotal)
        assertTrue("Expected MediaPipe/BlazePose crop_b on synthetic figures, got ${summary.cropBFound}/4",
            summary.cropBFound >= 2)

        assertTrue("S1 AUC should separate two distinct shirts, got ${summary.s1.auc}",
            (summary.s1.auc ?: 0.0) >= 0.90)
        assertTrue("S2 AUC should separate two distinct shirts, got ${summary.s2.auc}",
            (summary.s2.auc ?: 0.0) >= 0.90)
        assertTrue("S3 AUC should separate two distinct shirts, got ${summary.s3.auc}",
            (summary.s3.auc ?: 0.0) >= 0.90)
        assertTrue("S1 timing should be recorded", (summary.s1.p95Ms ?: -1.0) >= 0.0)
        assertTrue("S2 timing should be recorded", (summary.s2.p95Ms ?: -1.0) > 0.0)
        assertTrue("S3 timing should be recorded", (summary.s3.p95Ms ?: -1.0) > 0.0)

        // Strict aggregate-only line check: never leaks person keys, face UIDs or URIs.
        assertTrue(line.startsWith("whole1: v=1 pos=2 neg=4 hard_pos=2 | "))
        assertFalse(line.contains("synthetic-person"))
        assertFalse(line.contains("syn-a1"))
        assertFalse(line.contains("content://"))
    }

    @Test
    fun diagnosticsRunnerExcludesAutoAddedFacesAndReportsExactStopReasons() = runBlocking {
        // Explicit stop reasons when grant or People opt-in is missing.
        assertEquals(
            "no_photo_access",
            Whole1DiagnosticsRunner.measure(
                context = context,
                authorized = emptyList(),
                grantCurrent = false,
                peopleOptedIn = true,
                grantStillCurrent = { false }
            ).stopReason
        )
        assertEquals(
            "people_not_opted_in",
            Whole1DiagnosticsRunner.measure(
                context = context,
                authorized = emptyList(),
                grantCurrent = true,
                peopleOptedIn = false,
                grantStillCurrent = { true }
            ).stopReason
        )

        // Build a synthetic read-only FaceIndexStore-shaped SQLite DB containing one confirmed face
        // and two auto-added (`people_matched`) faces in the same session: because only
        // `people_confirmed` is read, 0 qualifying pairs exist -> exact stop `no_qualifying_pairs`.
        val tmpDb = File(context.cacheDir, "whole1-confirmed-only-test.db").apply { delete() }
        try {
            val t0 = ZonedDateTime.of(2026, 7, 15, 14, 0, 0, 0, utc).toInstant().toEpochMilli()
            val records = listOf(1L, 2L, 3L).map { id ->
                MediaRecord(
                    id = id,
                    uri = "content://media/external_primary/images/media/$id",
                    name = "IMG_20260715_14000$id.jpg",
                    relativePath = "DCIM/Camera/",
                    sizeBytes = 12_345L,
                    takenAtMillis = t0 + id * 60_000L,
                    isVideo = false,
                    modifiedAtSeconds = t0 / 1000L,
                    volumeName = "external_primary",
                    providerVersion = "v1",
                    generationModified = 10L + id,
                    widthPixels = W,
                    heightPixels = H,
                    orientationDegrees = 0,
                    dateSource = MediaDateSource.TAKEN
                )
            }
            val keys = records.map { it.toFaceVisibleMedia(0L).durableFaceKeyOrNull()!! }
            val unitVec = FaceEmbeddingVectorCodec.encode(FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f })

            SQLiteDatabase.openOrCreateDatabase(tmpDb, null).use { db ->
                db.execSQL("CREATE TABLE control(singleton INTEGER PRIMARY KEY, embedder_version TEXT)")
                db.execSQL("INSERT INTO control(singleton, embedder_version) VALUES(1, 'sface-v1')")
                db.execSQL("CREATE TABLE catalog(media_key TEXT PRIMARY KEY, revision TEXT, state TEXT)")
                db.execSQL(
                    "CREATE TABLE faces(media_key TEXT, ordinal INTEGER, face_uid TEXT UNIQUE, " +
                        "l REAL, t REAL, r REAL, b REAL, frame_ms INTEGER)"
                )
                db.execSQL(
                    "CREATE TABLE embeddings(face_uid TEXT PRIMARY KEY, source_revision TEXT, " +
                        "model_version TEXT, vector BLOB)"
                )
                db.execSQL("CREATE TABLE people_confirmed(face_uid TEXT PRIMARY KEY, person_key TEXT)")
                db.execSQL("CREATE TABLE people_matched(face_uid TEXT PRIMARY KEY, person_key TEXT)")

                keys.forEachIndexed { idx, key ->
                    val uid = "%032x".format(idx + 1)
                    db.insertOrThrow("catalog", null, ContentValues().apply {
                        put("media_key", key.canonicalMediaKey)
                        put("revision", key.sourceRevision)
                        put("state", "processed")
                    })
                    db.insertOrThrow("faces", null, ContentValues().apply {
                        put("media_key", key.canonicalMediaKey)
                        put("ordinal", 0)
                        put("face_uid", uid)
                        put("l", 0.4f); put("t", 0.25f); put("r", 0.55f); put("b", 0.40f)
                        putNull("frame_ms")
                    })
                    db.insertOrThrow("embeddings", null, ContentValues().apply {
                        put("face_uid", uid)
                        put("source_revision", key.sourceRevision)
                        put("model_version", "sface-v1")
                        put("vector", unitVec)
                    })
                    if (idx == 0) {
                        db.insertOrThrow("people_confirmed", null, ContentValues().apply {
                            put("face_uid", uid); put("person_key", "person-confirmed-1")
                        })
                    } else {
                        db.insertOrThrow("people_matched", null, ContentValues().apply {
                            put("face_uid", uid); put("person_key", "person-confirmed-1")
                        })
                    }
                }
            }

            val result = Whole1DiagnosticsRunner.measure(
                context = context,
                authorized = records,
                grantCurrent = true,
                peopleOptedIn = true,
                grantStillCurrent = { true },
                zone = utc,
                dbFileOverride = tmpDb
            )
            assertEquals("no_qualifying_pairs", result.stopReason)
            assertEquals(0, result.pos)
            assertEquals(0, result.neg)

            // Shared deadline started before DB read / sampling stops cleanly without loading models.
            var tick = 0L
            val budgetResult = Whole1DiagnosticsRunner.measure(
                context = context,
                authorized = records,
                grantCurrent = true,
                peopleOptedIn = true,
                grantStillCurrent = { true },
                timeBudgetMs = 1_000L,
                zone = utc,
                dbFileOverride = tmpDb,
                clockMs = { tick.also { tick += 2_000L } }
            )
            assertTrue(
                "Expected time_budget_1s stop before model load, got ${budgetResult.stopReason}",
                budgetResult.stopReason.startsWith("time_budget_1s:")
            )
        } finally {
            tmpDb.delete()
        }
    }

    companion object {
        private const val W = 480
        private const val H = 640
        private const val SKIN = 0xDCAA8C
        private const val PANTS = 0x32323C
        private const val DARK = 0x1E1E1E
        private const val HAIR = 0x3C2814

        private class Shape(
            val kind: Char,
            val a: Int,
            val b: Int,
            val c: Int,
            val d: Int,
            val r: Int,
            val rgb: Int,
            val isShirt: Boolean = false
        )

        private fun inside(s: Shape, x: Int, y: Int): Boolean {
            val a = s.a.toLong(); val b = s.b.toLong(); val c = s.c.toLong(); val d = s.d.toLong(); val r = s.r.toLong()
            val px = x.toLong(); val py = y.toLong()
            return when (s.kind) {
                'r' -> px in a..c && py in b..d
                'e' -> (px - a) * (px - a) * d * d + (py - b) * (py - b) * c * c <= c * c * d * d
                else -> {
                    val vx = c - a; val vy = d - b; val wx = px - a; val wy = py - b
                    val ll = vx * vx + vy * vy; val t = wx * vx + wy * vy
                    when {
                        t <= 0 -> wx * wx + wy * wy <= r * r
                        t >= ll -> (px - c) * (px - c) + (py - d) * (py - d) <= r * r
                        else -> { val cr = wx * vy - wy * vx; cr * cr <= r * r * ll }
                    }
                }
            }
        }

        private fun figureArgb(dx: Int, shirtRgb: Int, striped: Boolean, bgRgb: Int): IntArray {
            val shapes = listOf(
                Shape('c', 226 + dx, 336, 218 + dx, 396, 10, PANTS),
                Shape('c', 218 + dx, 396, 214 + dx, 452, 9, PANTS),
                Shape('c', 254 + dx, 336, 262 + dx, 396, 10, PANTS),
                Shape('c', 262 + dx, 396, 266 + dx, 452, 9, PANTS),
                Shape('r', 213 + dx, 248, 267 + dx, 340, 0, shirtRgb, isShirt = true),
                Shape('c', 213 + dx, 254, 184 + dx, 296, 6, shirtRgb, isShirt = true),
                Shape('c', 184 + dx, 296, 176 + dx, 340, 5, SKIN),
                Shape('c', 267 + dx, 254, 296 + dx, 296, 6, shirtRgb, isShirt = true),
                Shape('c', 296 + dx, 296, 304 + dx, 340, 5, SKIN),
                Shape('c', 240 + dx, 240, 240 + dx, 250, 6, SKIN),
                Shape('e', 240 + dx, 218, 19, 24, 0, SKIN),
                Shape('e', 233 + dx, 213, 2, 2, 0, DARK),
                Shape('e', 247 + dx, 213, 2, 2, 0, DARK),
                Shape('e', 240 + dx, 200, 21, 11, 0, HAIR)
            )
            return IntArray(W * H) { i ->
                val x = i % W
                val y = i / W
                var rgb = bgRgb
                for (s in shapes.asReversed()) {
                    if (inside(s, x, y)) {
                        rgb = if (s.isShirt && striped && ((y / 8) % 2 == 0)) 0xF5D042 else s.rgb
                        break
                    }
                }
                (0xFF shl 24) or rgb
            }
        }
    }
}
