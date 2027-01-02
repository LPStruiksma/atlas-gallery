package nl.atlas.gallery

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #2696: a video that plays asks nothing of the screen that slows the rest of Atlas to the video's own rate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerVideoPlayerRateTest {
    @OptIn(UnstableApi::class)
    @Test fun theViewersPlayerLeavesTheRateOfTheScreenAlone() {
        val player = viewerVideoPlayer(RuntimeEnvironment.getApplication())
        try {
            assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF, player.videoChangeFrameRateStrategy)
        } finally {
            player.release()
        }
    }
}
