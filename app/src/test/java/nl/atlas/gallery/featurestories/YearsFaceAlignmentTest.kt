package nl.atlas.gallery.featurestories

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import nl.atlas.gallery.featurestories.YearsFaceAlignment.Photo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YearsFaceAlignmentTest {
    private val width = 990f
    private val height = 1300f

    /** A face of [size] (part of the photo's height, square in pixels) around a point. */
    private fun photo(aspect: Float, x: Float, y: Float, size: Float) =
        Photo(aspect, YearsFace(x - size / aspect / 2, y - size / 2, x + size / aspect / 2, y + size / 2))

    private fun faceOnFrame(photo: Photo, at: YearsPlacement): Triple<Float, Float, Float> {
        val f = photo.face
        return Triple(at.left + (f.left + f.right) / 2 * at.width, at.top + (f.top + f.bottom) / 2 * at.height,
            sqrt((f.right - f.left) * at.width * (f.bottom - f.top) * at.height))
    }

    private fun assertCovers(at: YearsPlacement) {
        assertTrue("gap: $at", at.left <= 0.5f && at.top <= 0.5f &&
            at.left + at.width >= width - 0.5f && at.top + at.height >= height - 0.5f)
    }

    private val album = listOf(
        photo(0.75f, 0.5f, 0.35f, 0.3f), photo(1.5f, 0.3f, 0.4f, 0.25f),
        photo(1.33f, 0.65f, 0.45f, 0.2f), photo(0.56f, 0.45f, 0.3f, 0.18f))

    @Test fun theFaceKeepsItsPlaceAndSizeInEveryPhoto() {
        val size = YearsFaceAlignment.faceSize(album, width, height)
        for (photo in album) {
            val at = YearsFaceAlignment.place(photo, size, width, height)
            assertTrue(at.toString(), at.aligned)
            assertCovers(at)
            assertEquals(photo.aspect, at.width / at.height, 0.001f)
            val (x, y, on) = faceOnFrame(photo, at)
            assertEquals(width * YearsFaceAlignment.CENTRE_X, x, 1f)
            assertEquals(height * YearsFaceAlignment.CENTRE_Y, y, 1f)
            assertEquals(size, on, 1f)
        }
    }

    @Test fun aFaceAtTheEdgeComesAsCloseAsThePhotoAllowsAndSaysSo() {
        val edge = photo(1.5f, 0.09f, 0.2f, 0.2f)
        val size = YearsFaceAlignment.faceSize(album + edge, width, height)
        // One photo that cannot follow does not enlarge the others.
        assertEquals(YearsFaceAlignment.faceSize(album, width, height), size, 0.01f)
        val at = YearsFaceAlignment.place(edge, size, width, height)
        assertFalse(at.aligned)
        assertCovers(at)
        assertEquals(size, faceOnFrame(edge, at).third, 1f)
    }

    @Test fun aTinyFaceIsNotEnlargedIntoABlur() {
        val far = photo(1.5f, 0.5f, 0.5f, 0.02f)
        val at = YearsFaceAlignment.place(far, width * YearsFaceAlignment.SMALLEST_FACE, width, height)
        assertFalse(at.aligned)
        assertCovers(at)
        assertEquals(height * YearsFaceAlignment.MAX_ZOOM, at.height, 1f)
    }

    @Test fun aVeryClosePortraitStillCoversTheFrame() {
        val close = photo(0.8f, 0.5f, 0.5f, 0.75f)
        val at = YearsFaceAlignment.place(close, width * YearsFaceAlignment.SMALLEST_FACE, width, height)
        assertFalse(at.aligned)
        assertCovers(at)
    }

    /** A photo exactly as wide as its frame comes out a rounding error narrower: no reason to stop. */
    @Test fun everyWindowSizeAndShapeOfPhotoGetsAPlace() {
        for (w in 48..240) for (aspect in listOf(0.5625f, 0.75f, 0.92f, 1.3333f, 1.7778f)) for (h in listOf(w * 1f, w * 1.3f)) {
            val close = photo(aspect, 0.5f, 0.45f, 0.5f)
            val at = YearsFaceAlignment.place(close, YearsFaceAlignment.faceSize(listOf(close), w * 1f, h), w * 1f, h)
            assertTrue("$w x $h, $aspect: $at", at.left <= 0f && at.top <= 0f &&
                at.left + at.width >= w - 0.01f && at.top + at.height >= h - 0.01f)
        }
    }

    @Test fun theFaceSizeStaysBetweenItsLimits() {
        val corner = List(4) { photo(1.5f, 0.08f, 0.1f, 0.1f) }
        val small = List(4) { photo(0.76f, 0.5f, 0.42f, 0.05f) }
        assertEquals(width * YearsFaceAlignment.LARGEST_FACE, YearsFaceAlignment.faceSize(List(4) {
            photo(1.5f, 0.2f, 0.1f, 0.19f) }, width, height), 0.5f)
        assertTrue(YearsFaceAlignment.faceSize(corner, width, height) <= width * YearsFaceAlignment.LARGEST_FACE)
        assertEquals(width * YearsFaceAlignment.SMALLEST_FACE, YearsFaceAlignment.faceSize(small, width, height), 0.5f)
        assertEquals(width * YearsFaceAlignment.SMALLEST_FACE, YearsFaceAlignment.faceSize(emptyList(), width, height), 0.5f)
    }

    @Test fun aPhotoWithoutAKnownFaceIsCentredAndClaimsNothing() {
        val at = YearsFaceAlignment.cover(1.5f, width, height)
        assertCovers(at)
        assertFalse(at.aligned)
        assertEquals(width / 2, at.left + at.width / 2, 0.5f)
    }

    // ---- #2344: level eyes -------------------------------------------------

    /** A head of [size] around ([x], [y]) that leans [tilt] degrees clockwise, with its eyes where a head has them. */
    private fun head(aspect: Float, x: Float, y: Float, size: Float, tilt: Float, apart: Float = 0.41f): Photo {
        val (sin, cos) = Math.toRadians(tilt.toDouble()).let { sin(it).toFloat() to cos(it).toFloat() }
        fun eye(side: Float): Pair<Float, Float> {
            val along = side * apart / 2 * size
            val up = YearsFaceAlignment.EYES_ABOVE_CENTRE * size
            return x + (along * cos + up * sin) / aspect to y + along * sin - up * cos
        }
        val (rightX, rightY) = eye(-1f)
        val (leftX, leftY) = eye(1f)
        val box = photo(aspect, x, y, size)
        return Photo(aspect, box.face.copy(eyes = YearsEyes(rightX, rightY, leftX, leftY)))
    }

    /** Where a point of the photo is on the frame, as Compose draws it: placed, then turned around its own middle. */
    private fun onFrame(at: YearsPlacement, x: Float, y: Float): Pair<Float, Float> {
        val (sin, cos) = Math.toRadians(at.turn.toDouble()).let { sin(it).toFloat() to cos(it).toFloat() }
        val dx = (x - 0.5f) * at.width
        val dy = (y - 0.5f) * at.height
        return at.left + at.width / 2 + dx * cos - dy * sin to at.top + at.height / 2 + dx * sin + dy * cos
    }

    private fun eyesOnFrame(photo: Photo, at: YearsPlacement) = photo.face.eyes!!.let {
        onFrame(at, it.rightX, it.rightY) to onFrame(at, it.leftX, it.leftY)
    }

    /** Every corner of the frame is on the photo, however it is turned. */
    private fun assertNoEmptyCorner(at: YearsPlacement, w: Float = width, h: Float = height) {
        val (sin, cos) = Math.toRadians(-at.turn.toDouble()).let { sin(it).toFloat() to cos(it).toFloat() }
        for (x in listOf(0f, w)) for (y in listOf(0f, h)) {
            val dx = x - (at.left + at.width / 2)
            val dy = y - (at.top + at.height / 2)
            val px = dx * cos - dy * sin + at.width / 2
            val py = dx * sin + dy * cos + at.height / 2
            assertTrue("corner $x,$y is at $px,$py of $at", px >= -0.02f && py >= -0.02f &&
                px <= at.width + 0.02f && py <= at.height + 0.02f)
        }
    }

    @Test fun theEyesAreLevelAndAtOneHeightWhicheverWayAHeadLeans() {
        val leaning = listOf(head(0.75f, 0.5f, 0.45f, 0.2f, -24f), head(0.75f, 0.45f, 0.45f, 0.2f, 17f),
            head(1.5f, 0.45f, 0.5f, 0.2f, 24f), head(1.5f, 0.55f, 0.5f, 0.18f, -12f),
            head(1f, 0.5f, 0.5f, 0.2f, 6f), head(0.75f, 0.5f, 0.45f, 0.2f, 0f))
        for ((w, h) in listOf(width to height, 300f to 300f, 1300f to 900f)) {
            val smallest = if (w == h) YearsFaceAlignment.SMALLEST_FACE_THUMBNAIL else YearsFaceAlignment.SMALLEST_FACE
            val size = YearsFaceAlignment.faceSize(leaning, w, h, smallest)
            for (photo in leaning) {
                val at = YearsFaceAlignment.place(photo, size, w, h)
                assertTrue("$w x $h: $at", at.aligned)
                assertNoEmptyCorner(at, w, h)
                val (right, left) = eyesOnFrame(photo, at)
                assertEquals("level in $at", right.second, left.second, 0.5f)
                assertTrue("not upside down", right.first < left.first)
                assertEquals(w * YearsFaceAlignment.CENTRE_X, (right.first + left.first) / 2, 1f)
                assertEquals(h * YearsFaceAlignment.CENTRE_Y - size * YearsFaceAlignment.EYES_ABOVE_CENTRE,
                    (right.second + left.second) / 2, 1f)
                assertEquals(size, faceOnFrame(photo, at).third, 1f)
            }
        }
    }

    /** A photo whose eyes are not known stands exactly where it stood before, next to ones that are turned. */
    @Test fun withoutEyesNothingIsPlacedOtherwiseThanBefore() {
        fun before(photo: Photo, size: Float, w: Float, h: Float): List<Float> {
            val f = photo.face
            val covers = maxOf(h, w / photo.aspect)
            val tall = (size / sqrt((f.right - f.left) * photo.aspect * (f.bottom - f.top))).coerceIn(covers, covers * 6f)
            val wide = tall * photo.aspect
            return listOf(wide, tall, (w * 0.5f - (f.left + f.right) / 2 * wide).coerceIn(minOf(w - wide, 0f), 0f),
                (h * 0.42f - (f.top + f.bottom) / 2 * tall).coerceIn(minOf(h - tall, 0f), 0f))
        }
        for (aspect in listOf(0.5625f, 0.75f, 1f, 1.5f)) for (x in listOf(0.2f, 0.5f, 0.8f)) for (y in listOf(0.2f, 0.45f, 0.8f))
            for (size in listOf(0.03f, 0.15f, 0.3f)) for (face in listOf(300f, 480f)) {
                val photo = photo(aspect, x, y, minOf(size, 0.3f * aspect))
                val at = YearsFaceAlignment.place(photo, face, width, height)
                before(photo, face, width, height).zip(listOf(at.width, at.height, at.left, at.top)).forEach { (was, now) ->
                    assertEquals("$photo", was, now, 0.01f)
                }
                assertEquals(0f, at.turn, 0f)
            }
        // The size that everybody gets does not change for them either.
        assertEquals(YearsFaceAlignment.faceSize(album, width, height),
            YearsFaceAlignment.faceSize(album.map { it.copy(face = it.face.copy(eyes = null)) }, width, height), 0f)
    }

    @Test fun noPhotoShowsAnEmptyCornerOrABlur() {
        for ((w, h) in listOf(1080f to 2340f, 990f to 1300f, 300f to 300f, 96f to 128f, 2340f to 1080f))
            for (aspect in listOf(0.5625f, 0.75f, 1f, 1.3333f, 1.7778f))
                for (tilt in listOf(-30f, -21f, -8f, -1.5f, 1.5f, 8f, 21f, 30f))
                    for (size in listOf(0.02f, 0.12f, 0.3f, 0.5f)) for (x in listOf(0.12f, 0.5f, 0.88f)) for (y in listOf(0.15f, 0.5f, 0.85f)) {
                        if (x - size / aspect / 2 < 0 || x + size / aspect / 2 > 1 || y - size / 2 < 0 || y + size / 2 > 1) continue
                        val photo = head(aspect, x, y, size, tilt)
                        val face = YearsFaceAlignment.faceSize(listOf(photo), w, h)
                        val at = YearsFaceAlignment.place(photo, face, w, h)
                        assertNoEmptyCorner(at, w, h)
                        val covers = maxOf(h, w / aspect)
                        assertTrue("$at is a blur", at.height <= covers * YearsFaceAlignment.MAX_ZOOM + 0.5f)
                        assertTrue("$at is turned $tilt", at.turn == 0f || kotlin.math.abs(at.turn + tilt) < 0.1f)
                        if (at.turn != 0f) {
                            val shown = faceOnFrame(photo, at).third
                            val (faceX, faceY) = onFrame(at, x, y)
                            assertTrue("the face no longer fits in $at", shown <= minOf(w, h) * 0.81f || shown <= face + 1f)
                            assertTrue("the face is cut in $at", minOf(faceX, w - faceX, faceY, h - faceY) >= shown / 2 - 0.5f)
                        }
                    }
    }

    @Test fun eyesThatCannotBeRightLeaveThePhotoAsItWas() {
        val asItIs = photo(0.75f, 0.5f, 0.45f, 0.2f)
        val before = YearsFaceAlignment.place(asItIs, 420f, width, height)
        val wrong = mapOf(
            "tilted further than anything is turned" to head(0.75f, 0.5f, 0.45f, 0.2f, 34f),
            "upside down" to head(0.75f, 0.5f, 0.45f, 0.2f, 180f),
            "lying down" to head(0.75f, 0.5f, 0.45f, 0.2f, -90f),
            "a profile" to head(0.75f, 0.5f, 0.45f, 0.2f, 12f, apart = 0.2f),
            "further apart than the face is wide" to head(0.75f, 0.5f, 0.45f, 0.2f, 12f, apart = 0.9f),
            "one point" to Photo(0.75f, asItIs.face.copy(eyes = YearsEyes(0.5f, 0.42f, 0.5f, 0.42f))),
            "eyes of somebody else" to Photo(0.75f, asItIs.face.copy(eyes = head(0.75f, 0.8f, 0.45f, 0.2f, 12f).face.eyes)),
            "where the mouth is" to Photo(0.75f, asItIs.face.copy(eyes = head(0.75f, 0.5f, 0.52f, 0.2f, 12f).face.eyes)))
        for ((what, photo) in wrong) assertEquals(what, before, YearsFaceAlignment.place(photo, 420f, width, height))
    }

    /** A portrait that fills its photo has no room to be turned; its eyes still keep their height as far as they can. */
    @Test fun aVeryClosePortraitIsNotEnlargedUntilTheFaceNoLongerFits() {
        val close = head(0.75f, 0.5f, 0.5f, 0.5f, 25f)
        val at = YearsFaceAlignment.place(close, 300f * YearsFaceAlignment.LARGEST_FACE, 300f, 300f)
        assertEquals(0f, at.turn, 0f)
        assertNoEmptyCorner(at, 300f, 300f)
        assertEquals(400f, at.height, 0.5f)
        val roomier = head(0.75f, 0.5f, 0.5f, 0.35f, 25f)
        val turned = YearsFaceAlignment.place(roomier, 300f * YearsFaceAlignment.LARGEST_FACE, 300f, 300f)
        assertEquals(-25f, turned.turn, 0.1f)
        assertNoEmptyCorner(turned, 300f, 300f)
    }

    /** Turning a photo takes room around the face, which a face at the edge of its photo does not have. */
    @Test fun aFaceAtTheEdgeOfItsPhotoStaysWhole() {
        val size = width * YearsFaceAlignment.SMALLEST_FACE
        val atTheEdge = head(0.75f, 0.16f, 0.32f, 0.2f, 14f)
        val at = YearsFaceAlignment.place(atTheEdge, size, width, height)
        assertEquals("it is shown as it was taken", 0f, at.turn, 0f)
        assertNoEmptyCorner(at)
        assertTrue("whole", faceOnFrame(atTheEdge, at).first >= size / 2)
        // Its eyes are at the height of everybody else's all the same.
        val (right, left) = eyesOnFrame(atTheEdge, at)
        assertEquals(height * YearsFaceAlignment.CENTRE_Y - size * YearsFaceAlignment.EYES_ABOVE_CENTRE, (right.second + left.second) / 2, 1f)
        // With a little more room beside it, it is turned.
        assertEquals(-14f, YearsFaceAlignment.place(head(0.75f, 0.3f, 0.4f, 0.2f, 14f), size, width, height).turn, 0.1f)
    }

    @Test fun aHeadThatIsAsGoodAsLevelIsNotTurned() {
        val at = YearsFaceAlignment.place(head(0.75f, 0.5f, 0.45f, 0.2f, 0.7f), 420f, width, height)
        assertEquals(0f, at.turn, 0f)
    }
}
