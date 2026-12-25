package nl.atlas.gallery.featureperf

import androidx.compose.ui.Modifier
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** #1439: the CI witness on every photo tile costs a normal build nothing. */
class PicturesPhotoWitnessTest {
    @Test fun aTileIsOnlyWatchedWhereSomeoneIsLooking() {
        assertSame(Modifier, Modifier.photoDrawModifier(null, imageScope = 1L))
        assertNotSame(Modifier, Modifier.photoDrawModifier({ }, imageScope = 1L))
    }
}
