package nl.atlas.gallery.featuremedia.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** VIDEO-V2/V3 (#961): frame strip and Save frame maths. */
class VideoScrubMathTest {
    @Test fun frameCountFollowsV16AndClamps() {
        assertEquals(0, VideoScrubMath.frameCount(0L))
        assertEquals(0, VideoScrubMath.frameCount(-5L))
        assertEquals(3, VideoScrubMath.frameCount(300L))
        assertEquals(3, VideoScrubMath.frameCount(1_000L))
        assertEquals(3, VideoScrubMath.frameCount(2_000L))   // 7·log10(2) = 2.1
        assertEquals(4, VideoScrubMath.frameCount(4_000L))   // 4.2
        assertEquals(9, VideoScrubMath.frameCount(22_000L))  // 9.4
        assertEquals(10, VideoScrubMath.frameCount(30_000L)) // 10.3
        assertEquals(14, VideoScrubMath.frameCount(120_000L))
        assertEquals(25, VideoScrubMath.frameCount(5_025_000L)) // 1:23:45
        assertEquals(30, VideoScrubMath.frameCount(Long.MAX_VALUE / 2))
    }

    @Test fun frameTimesSitInTheMiddleOfEachSliceAndStayInRange() {
        val times = VideoScrubMath.frameTimesMs(30_000L)
        assertEquals(10, times.size)
        assertEquals(1_500L, times.first())
        assertEquals(28_500L, times.last())
        assertEquals(times.sorted(), times)
        assertEquals(0L, VideoScrubMath.frameTimeMs(0L, 3, 1))
        assertEquals(28_500L, VideoScrubMath.frameTimeMs(30_000L, 10, 99))
    }

    @Test fun offsetAndTimeRoundTripAndClamp() {
        val run = 400f
        val d = 22_000L
        assertEquals(0L, VideoScrubMath.timeForOffset(0f, run, d))
        assertEquals(d, VideoScrubMath.timeForOffset(run, run, d))
        assertEquals(11_000L, VideoScrubMath.timeForOffset(200f, run, d))
        assertEquals(0L, VideoScrubMath.timeForOffset(-50f, run, d))
        assertEquals(d, VideoScrubMath.timeForOffset(9_999f, run, d))
        assertEquals(0L, VideoScrubMath.timeForOffset(Float.NaN, run, d))
        assertEquals(0L, VideoScrubMath.timeForOffset(100f, 0f, d))
        for (ms in longArrayOf(0L, 1L, 8_000L, 21_999L, d)) {
            val px = VideoScrubMath.offsetForTime(ms, run, d)
            val back = VideoScrubMath.timeForOffset(px, run, d)
            assertEquals("round trip $ms", ms.toDouble(), back.toDouble(), d / run.toDouble())
        }
        assertEquals(run, VideoScrubMath.offsetForTime(d * 2, run, d), 0f)
        assertEquals(0f, VideoScrubMath.clampOffset(-1f, run), 0f)
        assertEquals(run, VideoScrubMath.clampOffset(run + 1f, run), 0f)
        assertEquals(0f, VideoScrubMath.clampOffset(Float.POSITIVE_INFINITY, run), 0f)
    }

    @Test fun tileUnderPlayheadTicksOncePerTile() {
        assertEquals(0, VideoScrubMath.tileUnderPlayhead(0f, 400f, 10))
        assertEquals(0, VideoScrubMath.tileUnderPlayhead(39.9f, 400f, 10))
        assertEquals(1, VideoScrubMath.tileUnderPlayhead(40f, 400f, 10))
        assertEquals(9, VideoScrubMath.tileUnderPlayhead(400f, 400f, 10))
        assertEquals(0, VideoScrubMath.tileUnderPlayhead(10f, 400f, 0))
    }

    @Test fun savedFrameNameIsSafeAndCarriesThePosition() {
        assertEquals("20261207_221500_frame_0-08-250.jpg",
            VideoScrubMath.savedFrameName("20261207_221500.mp4", 8_250L))
        assertEquals("clip_frame_83-45-000.jpg",
            VideoScrubMath.savedFrameName("clip.mov", 5_025_000L))
        assertEquals("a_b_c_frame_0-00-000.jpg",
            VideoScrubMath.savedFrameName("a/b:c.mp4", -3L))
        assertEquals("video_frame_0-01-000.jpg",
            VideoScrubMath.savedFrameName(".mp4", 1_000L))
        assertEquals("noext_frame_0-00-001.jpg",
            VideoScrubMath.savedFrameName("noext", 1L))
    }

    @Test fun saveFolderKeepsCameraFoldersAndFallsBackElsewhere() {
        assertEquals("DCIM/Camera/", VideoScrubMath.saveFolder("DCIM/Camera/"))
        assertEquals("DCIM/Camera/", VideoScrubMath.saveFolder("/DCIM/Camera"))
        assertEquals("Pictures/Screen recordings/", VideoScrubMath.saveFolder("Pictures/Screen recordings/"))
        assertEquals(VideoScrubMath.FALLBACK_FOLDER, VideoScrubMath.saveFolder("Movies/"))
        assertEquals(VideoScrubMath.FALLBACK_FOLDER,
            VideoScrubMath.saveFolder("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/"))
        assertEquals(VideoScrubMath.FALLBACK_FOLDER, VideoScrubMath.saveFolder("DCIM/../Download/"))
        assertEquals(VideoScrubMath.FALLBACK_FOLDER, VideoScrubMath.saveFolder(null))
    }

    @Test fun savedFrameDateIsTheVideoMomentPlusPosition() {
        assertEquals(1_000_008_250L, VideoScrubMath.savedFrameDateTaken(1_000_000_000L, 8_250L))
        assertNull(VideoScrubMath.savedFrameDateTaken(0L, 8_250L))
    }
}
