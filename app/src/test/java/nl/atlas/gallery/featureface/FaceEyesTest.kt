package nl.atlas.gallery.featureface

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #2344: two points, one number. */
class FaceEyesTest {
    @Test fun oneNumberHoldsBothEyesToLessThanAPixel() {
        val random = java.util.Random(2344)
        val corners = listOf(FaceEyes(0f, 0f, 0f, 0f), FaceEyes(1f, 1f, 1f, 1f), FaceEyes(1f, 0f, 0f, 1f))
        for (eyes in corners + List(2_000) { FaceEyes(random.nextFloat(), random.nextFloat(), random.nextFloat(), random.nextFloat()) }) {
            val back = FaceEyes.unpacked(eyes.packed())
            listOf(eyes.rightX to back.rightX, eyes.rightY to back.rightY, eyes.leftX to back.leftX, eyes.leftY to back.leftY)
                .forEach { (was, now) -> assertEquals(was, now, 0.00001f) }
            assertEquals("written again it is the same", eyes.packed(), back.packed())
        }
        assertNotEquals(FaceEyes(.1f, .2f, .3f, .4f).packed(), FaceEyes(.3f, .4f, .1f, .2f).packed())
    }

    @Test fun anEyeOutsideThePhotoIsNotKept() {
        assertEquals(FaceEyes(.25f, .5f, .5f, .5f), FaceEyes.of(100f, 150f, 200f, 150f, 400, 300))
        assertNull(FaceEyes.of(-1f, 150f, 200f, 150f, 400, 300))
        assertNull(FaceEyes.of(100f, 150f, 401f, 150f, 400, 300))
        assertNull(FaceEyes.of(Float.NaN, 150f, 200f, 150f, 400, 300))
    }
}
