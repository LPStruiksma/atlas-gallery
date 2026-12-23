package nl.atlas.gallery

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.VideoSize
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** VIDEO-1 (#580): the nine speeds, their words, whose they are, and what reaches Media3. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerVideoSpeedTest {
    private val dutch = Locale.forLanguageTag("nl-NL")

    @Test fun nineSpeedsInReadingOrderAndInThePhonesNumbers() {
        assertEquals(listOf("0.25×", "0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×", "3×", "4×"),
            VIEWER_VIDEO_SPEEDS.map { viewerSpeedLabel(it, Locale.UK) })
        assertEquals("0,25×", viewerSpeedLabel(.25f, dutch))
        assertEquals("1,5×", viewerSpeedLabel(1.5f, dutch))
        assertEquals("2 times", viewerSpeedSpoken(2f, Locale.UK))
        assertEquals("1 times, normal speed", viewerSpeedState(1f, Locale.UK))
        assertEquals("0,75 times", viewerSpeedState(.75f, dutch))
    }

    @Test fun aSpeedBelongsToOneVideo() {
        val stored = mutableStateOf(ViewerSpeedMemory.NONE)
        val memory = ViewerSpeedMemory(stored)
        assertEquals(1f, memory.of("content://a"), 0f)
        for (speed in VIEWER_VIDEO_SPEEDS) {
            memory.choose("content://a", speed)
            assertEquals(speed, memory.of("content://a"), 0f)
            assertEquals("after a rotation", speed, ViewerSpeedMemory(stored).of("content://a"), 0f)
            assertEquals(1f, memory.of("content://b"), 0f)
        }
        memory.keepOnly("content://a")
        assertEquals(4f, memory.of("content://a"), 0f)
        memory.keepOnly("content://b")
        assertEquals("gone after another item", 1f, memory.of("content://a"), 0f)
    }

    @Test fun aZoomThatChangesNothingSaysNothing() {
        val controls = ViewerVideoControls(ViewerSpeedMemory(mutableStateOf(ViewerSpeedMemory.NONE)))
        fun zoom() = controls.actions("content://a", playing = false, ready = false,
            CoroutineScope(Dispatchers.Unconfined), cut = true).single().action()
        zoom()
        assertEquals("a video without a size yet", "", controls.said)
        controls.zoom.measured(IntSize(1_080, 2_340), IntSize(1_080, 1_920))
        zoom()
        assertEquals("Zoomed in", controls.said)
    }

    @Test fun thePortKeepsThePitchAndThePlayState() {
        val fake = FakeViewerPlayer(60_000L, VideoSize(1_440, 1_080, 4f / 3f))
        var owner = true
        var stops = 0
        val port = ViewerExoVideoPort(fake.player, { owner }) { stops++ }
        fake.player.prepare()
        assertFalse(port.playing)
        fake.player.play()
        assertTrue(port.playing)
        assertEquals("square pixels", IntSize(1_920, 1_080), port.pictureSize)
        port.setSpeed(2f)
        assertEquals(2f, fake.speed.speed, 0f)
        assertEquals("voices keep their height", 1f, fake.speed.pitch, 0f)

        port.seekTo(60_000L)
        assertEquals("the last frame, not past it", 59_999L, fake.position)
        assertTrue("still playing", fake.playWhenReady)
        var before = stops
        fake.end()
        assertEquals("the end stops a hold", before + 1, stops)
        port.seekTo(50_000L)
        assertFalse("going back in a finished video does not start it", fake.playWhenReady)
        fake.player.play()
        before = stops
        fake.loseSound(true)
        assertEquals("another app takes the sound", before + 1, stops)
        assertFalse(port.playing)
        fake.loseSound(false)
        fake.player.pause()
        assertEquals("headphones out, the app leaving", before + 2, stops)

        // The shared player moved on to the next video: nothing old reaches it.
        owner = false
        val speed = fake.speed
        fake.log.clear()
        port.setSpeed(4f); port.seekTo(0L)
        fake.player.play(); fake.player.pause()
        assertEquals(speed, fake.speed)
        assertEquals(listOf("play", "pause"), fake.log)
        assertEquals(before + 2, stops)
        port.release()
    }
}
