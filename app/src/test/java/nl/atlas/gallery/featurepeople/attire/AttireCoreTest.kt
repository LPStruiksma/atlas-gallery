package nl.atlas.gallery.featurepeople.attire

import java.time.ZoneId
import java.time.ZonedDateTime
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterLinkage
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.identity.EvidenceLayer
import nl.atlas.gallery.featurepeople.identity.SamePersonHypotheses
import nl.atlas.gallery.featurevisual.pose.BlazePoseMath
import nl.atlas.gallery.featurevisual.pose.PersonDetection
import nl.atlas.gallery.featurevisual.pose.PoseDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttireCoreTest {
    private val amsterdam = ZoneId.of("Europe/Amsterdam")

    private fun epochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, second, 0, amsterdam).toInstant().toEpochMilli()

    // --- Session gate ---

    @Test
    fun sessionGateAcceptsSameLocalDayWithinThreeHoursAcrossDifferentPhotos() {
        val t0 = epochMs(2026, 7, 15, 14, 0)
        val tExact = t0 + AttireSessionGate.MAX_SESSION_GAP_MS
        val a = AttireFaceMoment("photo-a", null, t0)
        val b = AttireFaceMoment("photo-b", null, tExact)
        assertEquals(AttireSessionVerdict.ELIGIBLE, AttireSessionGate.check(a, b, amsterdam))
    }

    @Test
    fun sessionGateRejectsOverThreeHoursOnSameDay() {
        val t0 = epochMs(2026, 7, 15, 14, 0)
        val tOver = t0 + AttireSessionGate.MAX_SESSION_GAP_MS + 1L
        val a = AttireFaceMoment("photo-a", null, t0)
        val b = AttireFaceMoment("photo-b", null, tOver)
        assertEquals(AttireSessionVerdict.ABSTAIN_EXCEEDS_WINDOW, AttireSessionGate.check(a, b, amsterdam))
    }

    @Test
    fun sessionGateRejectsMidnightCrossingEvenUnderThreeHours() {
        val late = epochMs(2026, 7, 15, 23, 30)
        val early = epochMs(2026, 7, 16, 0, 15)
        val a = AttireFaceMoment("photo-a", null, late)
        val b = AttireFaceMoment("photo-b", null, early)
        assertEquals(AttireSessionVerdict.ABSTAIN_DIFFERENT_DAY, AttireSessionGate.check(a, b, amsterdam))
    }

    @Test
    fun sessionGateRejectsUnknownOrNonPositiveCaptureTime() {
        val known = epochMs(2026, 7, 15, 14, 0)
        assertEquals(
            AttireSessionVerdict.ABSTAIN_UNKNOWN_TIME,
            AttireSessionGate.check(
                AttireFaceMoment("photo-a", null, null),
                AttireFaceMoment("photo-b", null, known),
                amsterdam
            )
        )
        assertEquals(
            AttireSessionVerdict.ABSTAIN_UNKNOWN_TIME,
            AttireSessionGate.check(
                AttireFaceMoment("photo-a", null, 0L),
                AttireFaceMoment("photo-b", null, known),
                amsterdam
            )
        )
    }

    @Test
    fun sessionGateVetoesSamePhotoEvenWhenTimeIsUnknown() {
        val a = AttireFaceMoment("photo-same", null, null)
        val b = AttireFaceMoment("photo-same", null, null)
        assertEquals(AttireSessionVerdict.SAME_PHOTO_VETO, AttireSessionGate.check(a, b, amsterdam))

        // Different video frames in the same video are distinct frames, not same-frame veto.
        val v1 = AttireFaceMoment("video-1", 1000L, epochMs(2026, 7, 15, 14, 0))
        val v2 = AttireFaceMoment("video-1", 5000L, epochMs(2026, 7, 15, 14, 0, 4))
        assertEquals(AttireSessionVerdict.ELIGIBLE, AttireSessionGate.check(v1, v2, amsterdam))
    }

    // --- Torso crop geometry & clamping ---

    @Test
    fun geometricCropAPlacesBoxBelowFaceAndRecordsMethod() {
        // 400x600 image, face box [150..250] x [100..200] (100x100 px)
        val face = NormalizedBox(150f / 400f, 100f / 600f, 250f / 400f, 200f / 600f)
        val crop = TorsoCropGeometry.geometricCropA(face, 400, 600)
        assertNotNull(crop)
        assertEquals(TorsoCropMethod.GEOMETRIC_A, crop!!.method)
        assertEquals(90, crop.box.left) // 200 - 110
        assertEquals(310, crop.box.right) // 200 + 110
        assertEquals(215, crop.box.top) // 200 + 15
        assertEquals(435, crop.box.bottom) // 215 + 220
    }

    @Test
    fun geometricCropAClampsToImageBoundsAndRejectsDegenerateBottomFace() {
        // Face near left and bottom edge: crop clamps horizontally and vertically.
        val nearEdge = NormalizedBox(0.02f, 0.70f, 0.22f, 0.85f)
        val clamped = TorsoCropGeometry.geometricCropA(nearEdge, 200, 200)
        assertNotNull(clamped)
        assertEquals(0, clamped!!.box.left)
        assertEquals(200, clamped.box.bottom)
        assertTrue(clamped.box.width >= TorsoCropGeometry.MIN_CROP_SIDE)
        assertTrue(clamped.box.height >= TorsoCropGeometry.MIN_CROP_SIDE)

        // Face flush against bottom edge: < MIN_CROP_SIDE pixels below -> null.
        val atBottom = NormalizedBox(0.40f, 0.85f, 0.60f, 0.99f)
        assertNull(TorsoCropGeometry.geometricCropA(atBottom, 200, 200))
    }

    @Test
    fun selectContainingPersonPicksOwnPersonInGroupPhoto() {
        val leftPerson = DetectedPersonBox(0.92f, 20f, 40f, 180f, 500f, 100f, 280f, 100f, 480f)
        val rightPerson = DetectedPersonBox(0.89f, 220f, 50f, 380f, 520f, 300f, 290f, 300f, 500f)
        val crowdPerson = DetectedPersonBox(0.95f, 10f, 20f, 390f, 540f, 200f, 280f, 200f, 520f)
        val persons = listOf(crowdPerson, leftPerson, rightPerson)

        val leftFace = NormalizedBox(70f / 400f, 60f / 600f, 130f / 400f, 120f / 600f)
        val rightFace = NormalizedBox(270f / 400f, 70f / 600f, 330f / 400f, 130f / 600f)
        val outsiderFace = NormalizedBox(385f / 400f, 0f, 1f, 30f / 600f)

        // Tighter individual box wins over giant crowd box when both contain face centre.
        assertEquals(leftPerson, TorsoCropGeometry.selectContainingPerson(leftFace, 400, 600, persons))
        assertEquals(rightPerson, TorsoCropGeometry.selectContainingPerson(rightFace, 400, 600, persons))
        assertNull(TorsoCropGeometry.selectContainingPerson(outsiderFace, 400, 600, listOf(leftPerson, rightPerson)))
    }

    @Test
    fun cropBFromLandmarksMapsShouldersAndHipsThroughInverseAffine() {
        val w = 480; val h = 640
        val person = DetectedPersonBox(0.95f, 160f, 160f, 320f, 480f, 240f, 340f, 240f, 480f)
        val roi = BlazePoseMath.roi(PersonDetection(person.score, person.hipX, person.hipY, person.fullX, person.fullY))!!
        val landmarks = FloatArray(TorsoCropGeometry.IMAGE_LANDMARK_FLOATS)

        fun setSourcePoint(idx: Int, sx: Float, sy: Float, visLogit: Float = 5f) {
            val cx = (roi.forward[0] * sx + roi.forward[1] * sy + roi.forward[2]).toFloat()
            val cy = (roi.forward[3] * sx + roi.forward[4] * sy + roi.forward[5]).toFloat()
            val o = idx * TorsoCropGeometry.IMAGE_LANDMARK_STRIDE
            landmarks[o] = cx
            landmarks[o + 1] = cy
            landmarks[o + 3] = visLogit
        }
        setSourcePoint(PoseDescriptor.L_SH, 210f, 250f)
        setSourcePoint(PoseDescriptor.R_SH, 270f, 250f)
        setSourcePoint(PoseDescriptor.L_HIP, 215f, 340f)
        setSourcePoint(PoseDescriptor.R_HIP, 265f, 340f)

        val crop = TorsoCropGeometry.cropBFromLandmarks(person, landmarks, roi.forward, w, h)
        assertNotNull(crop)
        assertEquals(TorsoCropMethod.BLAZEPOSE_LANDMARKS_B, crop!!.method)
        assertTrue("left ${crop.box.left} should be near 201", crop.box.left in 195..210)
        assertTrue("right ${crop.box.right} should be near 279", crop.box.right in 270..285)
        assertTrue("top ${crop.box.top} should be near 241", crop.box.top in 235..250)
        assertTrue("bottom ${crop.box.bottom} should be near 349", crop.box.bottom in 340..355)

        // Low-visibility shoulders abstain (caller falls back to person box upper slice).
        setSourcePoint(PoseDescriptor.L_SH, 210f, 250f, visLogit = -5f)
        assertNull(TorsoCropGeometry.cropBFromLandmarks(person, landmarks, roi.forward, w, h))

        val face = NormalizedBox(215f / w, 190f / h, 265f / w, 240f / h)
        val fallback = TorsoCropGeometry.cropBFromPersonBoxFallback(face, person, w, h)
        assertNotNull(fallback)
        assertEquals(TorsoCropMethod.PERSON_BOX_UPPER_B, fallback!!.method)
    }

    // --- S1 colour + texture histogram ---

    @Test
    fun histogramDistinguishesColorsPatternsAndAchromaticShades() {
        fun solid(rgb: Int, w: Int = 48, h: Int = 48) = IntArray(w * h) { (0xFF shl 24) or rgb }
        fun stripes(rgb1: Int, rgb2: Int, w: Int = 48, h: Int = 48) = IntArray(w * h) { i ->
            val x = i % w
            (0xFF shl 24) or if ((x / 4) % 2 == 0) rgb1 else rgb2
        }

        val blue1 = AttireHistogramExtractor.extract(solid(0x2850A0), 48, 48)
        val blue2 = AttireHistogramExtractor.extract(solid(0x2A54A6), 48, 48)
        val red = AttireHistogramExtractor.extract(solid(0xC82828), 48, 48)
        val blueStriped = AttireHistogramExtractor.extract(stripes(0x2850A0, 0xDCE8FF), 48, 48)
        val white = AttireHistogramExtractor.extract(solid(0xF0F0F0), 48, 48)
        val black = AttireHistogramExtractor.extract(solid(0x181818), 48, 48)

        assertEquals(1f, AttireHistogramExtractor.similarity(blue1, blue1), 1e-4f)
        assertEquals(0f, AttireHistogramExtractor.distance(blue1, blue1), 1e-4f)
        assertTrue("similar blues should score high", AttireHistogramExtractor.similarity(blue1, blue2) > 0.90f)
        assertTrue("blue vs red should score low", AttireHistogramExtractor.similarity(blue1, red) < 0.35f)
        assertTrue("solid blue vs striped blue should differ", AttireHistogramExtractor.similarity(blue1, blueStriped) < 0.85f)
        assertTrue("white vs black achromatic shirts should differ", AttireHistogramExtractor.similarity(white, black) < 0.35f)
    }

    // --- AttireEvidenceSource integration with SamePersonHypotheses ---

    @Test
    fun attireEvidenceSourceReordersFaceProposedPairsVetoesSamePhotoAndNeverCreatesPairs() {
        // Build 3 unnamed clusters under MEAN_PAIR:
        // Cluster A (3 faces), Cluster B (2 faces), Cluster C (2 faces) — both (A,B) and (A,C)
        // pass the face question floor with identical face cosine, while Cluster D (2 faces)
        // is orthogonal and fails the face floor.
        val policy = ClusterPolicy(
            joinThreshold = 0.85f,
            ambiguityMargin = 0f,
            mergeThreshold = 0.85f,
            suggestThreshold = 0.90f,
            suggestMargin = 0.05f,
            linkage = ClusterLinkage.MEAN_PAIR,
            sameFrameVeto = false
        )
        fun id(n: Int) = NativeFaceObservationId("%032x".format(n))
        fun vec(c0: Float, c1: Float, c2: Float, c3: Float = 0f) = floatArrayOf(c0, c1, c2, c3)

        // A = (1, 0, 0, 0); B = (0.5, 0.866, 0, 0) -> cos(A,B)=0.5; C = (0.5, 0, 0.866, 0) -> cos(A,C)=0.5
        // D = (0, 0, 0, 1) -> cos(A,D)=0.0 (below face floor, must never be proposed!)
        val faces = listOf(
            FaceEmbedding(id(1), "m1", vec(1f, 0f, 0f)),
            FaceEmbedding(id(2), "m1", vec(1f, 0.01f, 0f)),
            FaceEmbedding(id(3), "m1", vec(1f, -0.01f, 0f)),
            FaceEmbedding(id(10), "m1", vec(0.5f, 0.866f, 0f)),
            FaceEmbedding(id(11), "m1", vec(0.5f, 0.866f, 0.01f)),
            FaceEmbedding(id(20), "m1", vec(0.5f, 0f, 0.866f)),
            FaceEmbedding(id(21), "m1", vec(0.5f, 0.01f, 0.866f)),
            FaceEmbedding(id(30), "m1", vec(0f, 0f, 0f, 1f)),
            FaceEmbedding(id(31), "m1", vec(0f, 0.01f, 0f, 1f))
        )
        val state = nl.atlas.gallery.featurepeople.cluster.FaceClusterer.update(
            nl.atlas.gallery.featurepeople.cluster.FaceClusterState.empty("m1", 4, policy),
            add = faces,
            reviews = ClusterReviewFacts.NONE
        )

        val t0 = epochMs(2026, 7, 15, 10, 0)
        val blue = floatArrayOf(1f, 0f, 0f, 0f)
        val red = floatArrayOf(0f, 1f, 0f, 0f)

        // Cluster A wears blue; Cluster C wears blue (same session); Cluster B wears red;
        // Cluster D wears identical blue (same session) -> still must NOT enter hypotheses!
        val feats = mapOf(
            id(1) to AttireFaceFeature(AttireFaceMoment("p1", null, t0), s2Embedding = blue),
            id(2) to AttireFaceFeature(AttireFaceMoment("p2", null, t0 + 60_000), s2Embedding = blue),
            id(3) to AttireFaceFeature(AttireFaceMoment("p3", null, t0 + 120_000), s2Embedding = blue),
            id(10) to AttireFaceFeature(AttireFaceMoment("p4", null, t0 + 180_000), s2Embedding = red),
            id(11) to AttireFaceFeature(AttireFaceMoment("p5", null, t0 + 240_000), s2Embedding = red),
            id(20) to AttireFaceFeature(AttireFaceMoment("p6", null, t0 + 300_000), s2Embedding = blue),
            id(21) to AttireFaceFeature(AttireFaceMoment("p7", null, t0 + 360_000), s2Embedding = blue),
            id(30) to AttireFaceFeature(AttireFaceMoment("p8", null, t0 + 420_000), s2Embedding = blue),
            id(31) to AttireFaceFeature(AttireFaceMoment("p9", null, t0 + 480_000), s2Embedding = blue)
        )
        val source = AttireEvidenceSource(AttireSignalKind.S2_SIGLIP_CROP_A, feats::get, amsterdam)
        val ranked = SamePersonHypotheses.of(state, listOf(source))

        // Only (A, C) and (A, B) are proposed (never D!); (A, C) ranks first due to matching attire.
        assertEquals(2, ranked.size)
        assertEquals(id(20), ranked[0].second.anchor)
        assertEquals(id(10), ranked[1].second.anchor)
        assertTrue(ranked[0].evidence.any { it.layer == EvidenceLayer.ATTIRE && !it.veto })
        assertTrue(ranked[0].strength > ranked[1].strength)

        // Same-photo veto drops (A, C) completely even though attire matches.
        val vetoFeats = feats.toMutableMap()
        vetoFeats[id(20)] = AttireFaceFeature(AttireFaceMoment("p1", null, t0), s2Embedding = blue)
        val vetoSource = AttireEvidenceSource(AttireSignalKind.S2_SIGLIP_CROP_A, vetoFeats::get, amsterdam)
        val afterVeto = SamePersonHypotheses.of(state, listOf(vetoSource))
        assertEquals(1, afterVeto.size)
        assertEquals(id(10), afterVeto[0].second.anchor)
    }
}
