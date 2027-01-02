package nl.atlas.gallery

import android.media.AudioManager
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import java.io.EOFException
import java.io.IOException
import nl.atlas.gallery.featuremedia.MotionPhotoDetectionResult
import nl.atlas.gallery.featuremedia.MotionVideoRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * MOTION-1 (#583) in the real viewer: photo [MOTION] has a clip in its file, its
 * neighbours have none. The player is a fake, so what a clip looks like is for the
 * emulator (ViewerMotionPhoto583JourneyTest).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
internal class ViewerMotionPhotoJvmTest : ViewerVideoStage() {
    private val range = MotionVideoRange(20_000L, 4_000L)
    private fun open(photo: Int = MOTION, sheet: Boolean = false, tip: (@Composable (Modifier) -> Unit)? = null) {
        clips = { if (it.endsWith("/media/$MOTION")) MotionPhotoDetectionResult.Found(range) else MotionPhotoDetectionResult.NotFound }
        show(photo, sheetFirst = sheet, tip = tip)
        if (photo == MOTION) rule.waitUntil(5_000) { there(BUTTON) }
        after(300)
    }
    private val playing get() = fake.playWhenReady
    private val plays get() = fake.log.count { it.startsWith("clip") }
    private fun label() = rule.onNodeWithTag(BUTTON).fetchSemanticsNode()
        .config[SemanticsProperties.ContentDescription].joinToString()
    private fun press() { rule.onNodeWithTag(BUTTON).performClick(); after(50) }
    /** The first frame, of the still's own shape unless said otherwise. */
    private fun picture(width: Int = library()[MOTION].widthPixels, height: Int = library()[MOTION].heightPixels) { rule.runOnIdle { fake.picture(width, height) }; after(400) }
    private fun controlsShown() = there("atlas-viewer-top-chrome") && there("atlas-viewer-bottom-chrome")
    private fun photoActions() = rule.onAllNodesWithTag("atlas-photo-surface").fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsActions.CustomActions) }.maxByOrNull { it.size }.orEmpty()
    private fun zoomed() = !there(BUTTON) && controlsShown()
    private fun lift() { touch { up() }; after(doubleTapMs + 300) }
    private fun stillAlone(why: String) {
        assertFalse("$why: playing", playing)
        assertFalse("$why: clip on screen", there(CLIP))
        assertEquals("$why: the player is free", androidx.media3.common.Player.STATE_IDLE, fake.state)
    }

    // ---- hold ----------------------------------------------------------------------

    @Test fun holdingPlaysTheClipOnlyWhileTheFingerIsDown() {
        open()
        assertTrue("nothing is loaded before it is asked for: ${fake.log}", fake.log.isEmpty())
        touch { down(at(.3f)) }
        after(longPressMs - 60)
        assertEquals("not before the phone's touch-and-hold time", 0, plays)
        after(110)
        assertTrue(playing)
        assertEquals("clip $range of ${library()[MOTION].uri} at 1.0x", fake.log.first { it.startsWith("clip") })
        assertTrue(there(CLIP))
        picture()
        // Moving neither ends the hold, nor swipes, closes or opens Details.
        touch { moveBy(Offset(width * .4f, 0f)); moveBy(Offset(0f, height * .3f)) }; after(300)
        assertTrue(playing)
        assertEquals("a motion clip is never sped up", 1f, fake.speed.speed, 0f)
        assertFalse(there("atlas-video-mark-2x"))
        assertEquals("Stop motion photo", label())
        touch { up() }
        assertFalse("at once", playing)
        after(doubleTapMs + 300)
        stillAlone("lifted")
        assertEquals("Play motion photo", label())
        assertTrue("a hold is no tap", controlsShown())
        assertEquals("5 of 8", counter())
        assertEquals(0, closed)
        assertFalse(there("atlas-viewer-details"))
    }

    @Test fun twoHoldsRightAfterEachOtherPlayTwiceFromTheStart() {
        open()
        hold(); picture(); touch { up(); advanceEventTime(80); down(at(.5f)) }
        after(longPressMs + 50)
        assertTrue(playing)
        assertEquals(2, plays)
        touch { up() }; after(400)
        stillAlone("lifted")
        assertTrue(controlsShown())
        // Nor does a hold make the next tap a double-tap.
        tap(.5f); after(doubleTapMs + 300)
        assertEquals("Gallery controls hidden", state("atlas-photo-surface"))
    }

    @Test fun theClipEndsOnTheStillAlsoWhileTheFingerStays() {
        open()
        hold(); picture()
        rule.runOnIdle { fake.end() }; after(300)
        stillAlone("ended")
        after(longPressMs * 3)
        assertEquals("no loop", 1, plays)
        lift()
        assertTrue(controlsShown())
        hold()
        assertEquals("a fresh hold plays again", 2, plays)
        assertTrue(playing)
    }

    @Test fun aHoldWorksWithTheControlsHiddenAndLeavesThemHidden() {
        open()
        tap(.5f); after(doubleTapMs + 400)
        assertFalse(there(BUTTON) || controlsShown())
        hold(); picture()
        assertTrue(playing)
        lift()
        stillAlone("lifted")
        assertFalse(there(BUTTON) || controlsShown())
    }

    @Test fun theFirstFrameCoversTheStillAndNotEarlier() {
        open()
        hold()
        assertTrue(there(CLIP))
        assertFalse("the still stands until there is a picture", clipCovers())
        picture()
        assertTrue(clipCovers())
    }
    /** 1 when the clip hides the still, near 0 while the still shows. */
    private fun clipCovers() = rule.onNodeWithTag(CLIP, useUnmergedTree = true).fetchSemanticsNode()
        .config[ViewerMotionShownKey] == 1f

    // ---- everything that is not a hold ------------------------------------------------

    @Test fun anOrdinaryPhotoIsAsItAlwaysWas() {
        open(5)
        rule.waitUntil(5_000) { reads.any { it.endsWith("/5") } }; after(300)
        assertFalse(there(BUTTON))
        assertTrue(photoActions().none { "motion" in it.label })
        hold(); after(600)
        assertTrue("${fake.log}", fake.log.isEmpty())
        lift()
        assertEquals("a long press is a slow tap", "Gallery controls hidden", state("atlas-photo-surface"))
        tap(.2f); after(doubleTapMs + 300)
        assertEquals("Gallery controls visible", state("atlas-photo-surface"))
        touch { swipe(at(.9f), at(.1f), 150) }; after(700)
        assertEquals("7 of 8", counter())
    }

    @Test fun aZoomedMotionPhotoDoesNotPlay() {
        open()
        doubleTap(.2f); after(500)
        assertTrue("a double-tap zooms, at the side too", zoomed())
        assertEquals(0, plays)
        hold(); assertEquals(0, plays); lift()
        assertFalse("a long press that plays nothing is a tap", controlsShown())
        tap(.5f); after(doubleTapMs + 300)
        doubleTap(.5f); after(500)
        assertTrue(there(BUTTON))
        // Zooming while it plays ends it.
        press(); picture()
        assertTrue(playing)
        doubleTap(.5f); after(500)
        stillAlone("zoomed")
        assertTrue(zoomed())
    }

    @Test fun aSecondFingerEndsTheClip() {
        open()
        hold(); picture()
        touch { down(1, at(.7f, .6f)) }; after(200)
        stillAlone("pinch")
        touch { up(1); up(0) }; after(500)
        press(); picture()
        assertTrue(playing)
        touch { down(0, at(.4f)); down(1, at(.6f)) }; after(200)
        stillAlone("pinch over the button's clip")
        touch { up(1); up(0) }; after(500)
        assertEquals("5 of 8", counter())
    }

    // ---- the button ------------------------------------------------------------------

    @Test fun theButtonPlaysOnceAndStops() {
        open()
        assertEquals("Play motion photo", label())
        press(); picture()
        assertTrue(playing)
        assertEquals("Stop motion photo", label())
        assertTrue("the controls stay", controlsShown())
        press(); after(300)
        stillAlone("stopped")
        press(); picture()
        assertEquals("from the start", 2, plays)
        rule.runOnIdle { fake.end() }; after(300)
        stillAlone("ended")
        assertEquals("Play motion photo", label())
        assertTrue(controlsShown())
    }

    /** On the emulator a decoder that got its surface after its first frames showed none of the clip. */
    @Test fun theDecoderStartsOnTheSurfaceOnScreenAndLeavesItAtTheEnd() {
        open()
        fun steps() = fake.log.filter { "surface" in it || it.startsWith("clip") }.map { it.substringBefore(" $range") }
        press(); picture()
        assertEquals(listOf("surface", "clip"), steps())
        press(); after(300)
        assertEquals(listOf("surface", "clip", "no surface"), steps())
        press(); picture()
        assertEquals(listOf("surface", "clip", "no surface", "surface", "clip"), steps())
        touch { swipe(at(.8f), at(.2f), 150) }; after(700)
        assertEquals("the next photo lets go of it as well", "no surface", steps().last())
    }

    @Test fun theFirstBackEndsTheClipAndTheNextLeaves() {
        open()
        press(); picture()
        back()
        stillAlone("back")
        assertEquals(0, closed)
        back()
        assertEquals(1, closed)
    }

    @Test fun theArrowAtTheTopEndsTheClipFirstAsWell() {
        open()
        press(); picture()
        rule.onNodeWithTag("atlas-back").performClick(); after(300)
        stillAlone("the arrow")
        assertEquals("the viewer stays", 0, closed)
        rule.onNodeWithTag("atlas-back").performClick(); after(300)
        assertEquals(1, closed)
    }

    @Test fun theFirstSwipeDownEndsTheClipAndTheNextLeaves() {
        open()
        press(); picture()
        touch { swipe(at(.5f, .3f), at(.5f, .8f), 150) }; after(700)
        stillAlone("swiped down")
        assertEquals(0, closed)
        assertEquals("5 of 8", counter())
        press(); picture()
        touch { swipe(at(.5f, .7f), at(.5f, .3f), 150) }; after(700)
        stillAlone("swiped up")
        assertFalse(there("atlas-viewer-details"))
        touch { swipe(at(.5f, .3f), at(.5f, .8f), 150) }; after(700)
        assertEquals(1, closed)
    }

    @Test fun aSwipeSidewaysEndsTheClipAndGoesOn() {
        open()
        press(); picture()
        touch { down(at(.8f)); moveBy(Offset(-40 * dp, 0f)) }
        assertFalse("as soon as it is a swipe", playing)
        touch { repeat(4) { moveBy(Offset(-50 * dp, 0f)) }; up() }; after(700)
        assertEquals("6 of 8", counter())
        stillAlone("next photo")
        assertFalse(there(BUTTON))
    }

    @Test fun theAppLeavingOrLosingTheSoundEndsTheClip() {
        open()
        hold(); picture()
        rule.runOnIdle { fake.loseSound(true) }; after(300)
        assertFalse(playing); assertFalse(there(CLIP))
        rule.runOnIdle { fake.loseSound(false) }; lift()
        // A clip has asked for the sound itself, so another app's word for it comes here.
        for (lost in listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS)) {
            hold(); picture()
            assertTrue(playing)
            rule.runOnIdle { audio.lastAudioFocusRequest.listener.onAudioFocusChange(lost) }; after(300)
            stillAlone("lost the sound: $lost")
            lift()
        }
        hold(); picture()
        rule.runOnIdle { audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) }
        assertTrue("a navigation voice over it is no reason to stop", playing)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(playing)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        touch { cancel() }; after(900)
        assertFalse(playing); assertFalse(there(CLIP))
        assertTrue(there(BUTTON))
        press(); picture()
        assertTrue("and it plays again", playing)
    }

    // ---- sound ------------------------------------------------------------------------

    private val audio get() = shadowOf(app.getSystemService(AudioManager::class.java))
    private fun soundIsFree() = audio.lastAudioFocusRequest.audioFocusRequest === audio.lastAbandonedAudioFocusRequest

    /** Holding a photo while music plays: the music goes on, the clip is silent. */
    @Test fun aClipIsSilentWhileTheUserListensToSomething() {
        audio.setIsMusicActive(true)
        open()
        hold(); picture()
        assertTrue(playing)
        assertEquals(0f, fake.volume, 0f)
        assertFalse("nor does the player ask", fake.takesFocus)
        lift()
        press(); picture()
        assertTrue(playing); assertEquals(0f, fake.volume, 0f)
        press(); after(300)
        assertNull("nobody was asked to be quiet", audio.lastAudioFocusRequest)
        // The music has stopped: the next clip is heard.
        audio.setIsMusicActive(false)
        press()
        assertEquals(1f, fake.volume, 0f)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, audio.lastAudioFocusRequest.durationHint)
    }

    @Test fun aClipHasTheSoundOnlyWhileItPlays() {
        open()
        fun assertHeard(how: String) {
            assertTrue(how, playing)
            assertEquals(how, 1f, fake.volume, 0f)
            assertEquals(how, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, audio.lastAudioFocusRequest.durationHint)
            assertFalse("$how: the player would keep it", fake.takesFocus)
            assertFalse(how, soundIsFree())
        }
        assertNull(audio.lastAudioFocusRequest)
        hold(); picture(); assertHeard("held")
        touch { up() }
        assertTrue("given back with the finger", soundIsFree())
        after(doubleTapMs + 300)
        press(); picture(); assertHeard("button")
        rule.runOnIdle { fake.end() }; after(300)
        assertTrue("given back at the end", soundIsFree())
        press(); assertHeard("again")
        rule.runOnIdle { fake.fail(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, EOFException("short")) }; after(300)
        assertTrue("given back by a clip that fails", soundIsFree())
        press(); picture(); assertHeard("before the next photo")
        rule.onNodeWithTag("atlas-thumbnail-3").performClick(); after(900)
        assertTrue("given back to the video", soundIsFree())
        assertTrue("a video has the sound as before", fake.takesFocus)
        assertEquals(1f, fake.volume, 0f)
        // During a call the phone says no.
        jump(MOTION); rule.waitUntil(5_000) { there(BUTTON) }; after(300)
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        press()
        assertTrue(playing); assertEquals(0f, fake.volume, 0f)
        // And the video after it is heard again.
        rule.onNodeWithTag("atlas-thumbnail-3").performClick(); after(900)
        assertEquals(1f, fake.volume, 0f); assertTrue(fake.takesFocus)
    }

    @Test fun aClipAndAVideoShareThePlayerWithoutMixingUp() {
        open()
        press(); picture()
        assertTrue(playing)
        rule.onNodeWithTag("atlas-thumbnail-3").performClick(); after(900)
        assertEquals("4 of 8", counter())
        assertTrue("the video itself, not a range: ${fake.log}", fake.log.last { it.startsWith("clip") || it.startsWith("load") }
            .startsWith("load ${library()[3].uri}"))
        rule.runOnIdle { fake.play(true) }; after(300)
        hold()
        assertEquals("a held video is still 2x", 2f, fake.speed.speed, 0f)
        touch { up() }; after(500)
        jump(MOTION); rule.waitUntil(5_000) { there(BUTTON) }; after(300)
        press()
        assertEquals("clip $range of ${library()[MOTION].uri} at 1.0x", fake.log.last { it.startsWith("clip") })
    }

    // ---- finding it -------------------------------------------------------------------

    @Test fun onlyThePhotoOnScreenIsReadAndOnlyOnce() {
        open()
        assertEquals("not its neighbours", listOf(library()[MOTION].uri), reads.toList())
        touch { swipe(at(.9f), at(.1f), 150) }; after(900)
        rule.waitUntil(5_000) { reads.size == 2 }
        assertFalse(there(BUTTON))
        touch { swipe(at(.1f), at(.9f), 150) }; after(900)
        rule.waitUntil(5_000) { there(BUTTON) }
        assertEquals("the answer is kept", 2, reads.size)
        touch { swipe(at(.1f), at(.9f), 150) }; after(900)
        assertEquals("4 of 8", counter())
        assertEquals("a video is not a motion photo", 2, reads.size)
    }

    @Test fun aLibraryReadAgainChangesNothingAndAChangedFileIsReadAgain() {
        open()
        rule.runOnIdle { edition++ }
        after(600)
        rule.waitUntil(5_000) { there(BUTTON) }
        assertEquals("the same file", 1, reads.size)
        hold(); picture()
        assertTrue("a hold still reaches the player", playing)
        lift()
        stillAlone("lifted")
        // Another app cut the clip out of the file.
        clips = { MotionPhotoDetectionResult.NotFound }
        changedAt = 1_800_000_000L
        rule.runOnIdle { edition++ }
        after(600)
        rule.waitUntil(5_000) { reads.size == 2 }; after(300)
        assertFalse(there(BUTTON))
        hold(); assertEquals(1, plays); lift()
    }

    /** Another app opened it here, so nothing tells whether its file is still the same. */
    @Test fun aPhotoWithoutADateOfChangeIsReadAgainEveryTime() {
        changedAt = 0L
        show(MOTION, sheetFirst = false)
        rule.waitUntil(5_000) { reads.size == 1 }; after(500)
        assertFalse(there(BUTTON))
        // The same address, now a motion photo.
        clips = { if (it.endsWith("/media/$MOTION")) MotionPhotoDetectionResult.Found(range) else MotionPhotoDetectionResult.NotFound }
        touch { swipe(at(.9f), at(.1f), 150) }; after(900)
        touch { swipe(at(.1f), at(.9f), 150) }; after(900)
        rule.waitUntil(5_000) { there(BUTTON) }
    }

    @Test fun aFileThatCannotBeReadHasNoButtonAndLogsWhy() {
        clips = { throw IOException("pread failed: EIO in $it") }
        show(MOTION, sheetFirst = false)
        rule.waitUntil(5_000) { reads.isNotEmpty() }; after(500)
        rule.waitUntil(5_000) { logged().isNotEmpty() }
        assertFalse(there(BUTTON) || there(FAILURE))
        val line = logged().single()
        assertTrue(line, "java.io.IOException: pread failed: EIO" in line && "\tat " in line)
        assertFalse("no private address: $line", library()[MOTION].uri in line)
        hold(); after(300); assertTrue(fake.log.isEmpty()); lift()
    }

    /** Another app took the clip out and left its description: no button that could only fail. */
    @Test fun aPhotoThatLostItsClipIsAnOrdinaryPhotoAndTheLogSaysWhy() {
        clips = { SyntheticMotionPhotos.detect(SyntheticMotionPhotos.stripped) }
        show(MOTION, sheetFirst = false)
        rule.waitUntil(5_000) { logged().isNotEmpty() }; after(500)
        assertFalse(there(BUTTON) || there(FAILURE))
        assertTrue(photoActions().none { "motion" in it.label })
        assertTrue(logged().single(), "No clip where the XMP names one: 0000000000000000 at 16000, 4000 bytes, " +
            "in a file of 20000 bytes" in logged().single())
        hold(); after(300); assertTrue(fake.log.isEmpty()); lift()
    }

    @Test fun everyLayoutPlaysFromItsOwnPlaceInTheFile() {
        var file = SyntheticMotionPhotos.all.first()
        clips = { file.detect() }
        show(4, sheetFirst = false)
        // Each photo is another kind of file, and none is passed before its turn: its answer is kept.
        SyntheticMotionPhotos.all.zip(listOf(4, 5, 6, 7, 1, 0)).forEach { (kind, at) ->
            file = kind
            jump(at)
            rule.waitUntil("${kind.name} has no button", 5_000) { there(BUTTON) }; after(300)
            press(); picture()
            assertTrue(kind.name, playing)
            assertEquals(kind.name, "clip ${kind.clip} of ${library()[at].uri} at 1.0x", fake.log.last { it.startsWith("clip") })
            press(); after(300)
        }
    }
    private fun jump(to: Int) {
        val page = { counter().substringBefore(" ").toInt() - 1 }
        repeat(8) { if (page() < to) { touch { swipe(at(.9f), at(.1f), 150) }; after(700) } }
        repeat(8) { if (page() > to) { touch { swipe(at(.1f), at(.9f), 150) }; after(700) } }
        assertEquals(to, page())
    }

    // ---- when it cannot be played --------------------------------------------------------

    private fun logged() = ShadowLog.getLogsForTag("AtlasMotionPhoto").filter { it.type == Log.WARN }.map { it.msg }
    private fun failure() = rule.onNodeWithTag(FAILURE).fetchSemanticsNode().config

    @Test fun aDamagedClipSaysSoOverTheStillAndLogsEverything() {
        open()
        hold()
        rule.runOnIdle { fake.fail(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            ParserException.createForMalformedContainer("Invalid NAL length in ${library()[MOTION].uri}", null)) }
        after(300)
        stillAlone("damaged")
        assertEquals(listOf("Motion photo can't be played", "The clip in this photo is damaged.",
            "ERROR_CODE_PARSING_CONTAINER_MALFORMED"), failure()[SemanticsProperties.Text].map { it.text.replace("\u200B", "") })
        assertEquals("read out", LiveRegionMode.Polite, failure()[SemanticsProperties.LiveRegion])
        val line = logged().single()
        assertTrue(line, "clip at 20000+4000 not played" in line && "ERROR_CODE_PARSING_CONTAINER_MALFORMED" in line &&
            "Caused by: androidx.media3.common.ParserException: Invalid NAL length" in line && "\tat " in line)
        assertFalse("no private address: $line", library()[MOTION].uri in line)
        lift()
        assertTrue("it stays to be read", there(FAILURE))
        assertTrue(controlsShown())
        after(6_500)
        assertFalse("and leaves by itself", there(FAILURE))
        // Trying again takes the words away.
        press(); rule.runOnIdle { fake.fail(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, EOFException("short")) }; after(300)
        assertTrue(there(FAILURE))
        press(); assertFalse(there(FAILURE)); assertTrue(playing)
    }

    @Test fun aClipWithoutAPictureThisPhoneCanShowSaysSo() {
        open()
        press()
        rule.runOnIdle { fake.tracks(MimeTypes.VIDEO_H265 to false, MimeTypes.AUDIO_AAC to true) }; after(300)
        stillAlone("no decoder")
        assertTrue(failure()[SemanticsProperties.Text].any { it.text == "This phone can't show this kind of clip: video/hevc, audio/mp4a-latm." })
        after(6_500)
        press()
        rule.runOnIdle { fake.tracks(MimeTypes.AUDIO_AAC to true) }; after(300)
        assertTrue(failure()[SemanticsProperties.Text].any { it.text == "The clip has no picture: audio/mp4a-latm." })
        after(6_500)
        press()
        rule.runOnIdle { fake.tracks(MimeTypes.VIDEO_H264 to true) }; after(100)
        assertTrue("one it can show goes on", playing)
        rule.runOnIdle { fake.end() }; after(300)
        assertTrue(failure()[SemanticsProperties.Text].any { it.text == "The clip ended before a picture came." })
        stillAlone("ended without a picture")
    }

    @Test fun everyReasonHasPlainWordsAndTheRealCode() {
        fun reason(code: Int, cause: Throwable = IOException("raw")) =
            viewerMotionFailure(PlaybackException("Source error", cause, code), PRIVATE)
        assertEquals("The photo is no longer there.", reason(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND).reason)
        assertEquals("Atlas is not allowed to read this photo.", reason(PlaybackException.ERROR_CODE_IO_NO_PERMISSION).reason)
        assertEquals("The clip in this photo is cut short.",
            reason(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IOException(EOFException("ended"))).reason)
        assertEquals("This phone can't show this kind of clip.", reason(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED).reason)
        assertEquals("one nobody foresaw speaks for itself", ViewerMotionFailure("disk on fire", "ERROR_CODE_IO_UNSPECIFIED"),
            reason(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IOException("x", IOException("disk on fire"))))
        assertEquals(ViewerMotionFailure("IOException", "IOException"), viewerMotionFailure(IOException(), PRIVATE))
        // The words go on screen and into the log, so the photo's address and file name stay out of them.
        assertEquals("open failed: <media-uri-omitted> (EIO), <media-uri-omitted> is busy",
            reason(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IOException("open failed: $PRIVATE (EIO), Summer 2024.jpg is busy")).reason)
    }

    // ---- TalkBack and reduced motion ------------------------------------------------------

    @Test fun talkBackPlaysAndStopsItAlsoWithoutTheControls() {
        open()
        fun act(label: String) {
            val action = photoActions().single { it.label == label }
            rule.runOnIdle { action.action() }; after(50)
        }
        assertEquals(listOf("Play motion photo", "Show details", "Zoom in", "Zoom out"), photoActions().map { it.label })
        act("Play motion photo"); picture()
        assertTrue(playing)
        act("Stop motion photo"); after(300)
        stillAlone("stopped")
        tap(.5f); after(doubleTapMs + 400)
        assertFalse(there(BUTTON))
        act("Play motion photo")
        assertTrue(playing)
        // A zoomed photo plays for nobody: zooming in ends the clip, and the action is back with the whole photo.
        act("Zoom in"); after(300)
        stillAlone("zoomed in")
        assertEquals(listOf("Show details", "Zoom in", "Zoom out"), photoActions().map { it.label })
        act("Zoom out"); after(300)
        act("Play motion photo")
        assertTrue(playing)
    }

    @Test fun removeAnimationsTakesTheFadesAwayAndNothingElse() {
        open()
        /** Frames from the finger off the glass until the still stands alone. */
        fun frames(): Int {
            hold(); picture()
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag("atlas-viewer").performTouchInput { up() }
            assertFalse(playing)
            var n = 0
            while (there(CLIP) && n < 60) { rule.mainClock.advanceTimeByFrame(); n++ }
            rule.mainClock.autoAdvance = true
            after(doubleTapMs + 300)
            return n
        }
        val faded = frames()
        animationsOff = true; after(100)
        val cut = frames()
        println("ATLAS_583 frames until the still stands alone: $faded, without animations $cut")
        assertTrue("$cut", cut <= 3)
        assertTrue("$faded", faded in cut + 3..20)
        assertEquals(2, plays)
    }

    @Test fun withTheDetailsOpenTheClipPlaysInThePhotosSmallerPlace() {
        open(sheet = true)
        assertTrue(there("atlas-viewer-details"))
        val button = bounds(BUTTON)
        touch { down(Offset(width / 2f, button.center.y - 80 * dp)) }; after(longPressMs + 50)
        picture()
        assertTrue(playing)
        val clip = bounds(CLIP); val sheet = bounds("atlas-viewer-details")
        assertTrue("$clip above $sheet", clip.bottom <= sheet.top + 1)
        assertTrue("the button on the photo: $button in $clip", button.right <= clip.right && button.bottom <= clip.bottom)
        touch { up() }; after(doubleTapMs + 300)
        stillAlone("lifted")
        assertTrue(there("atlas-viewer-details"))
        press(); picture(); assertTrue(playing)
        back(); stillAlone("back ends the clip first")
        assertTrue(there("atlas-viewer-details")); assertEquals(0, closed)
    }

    // ---- places ------------------------------------------------------------------------

    @Test fun theClipStandsExactlyOnTheStill() {
        open()
        val record = library()[MOTION]
        val screen = bounds("atlas-viewer")
        val still = viewerClipFrame(screen.width, screen.height, IntSize(record.widthPixels, record.heightPixels), IntSize.Zero)
        hold()
        fun placed() = bounds(CLIP)
        for ((w, h) in listOf(record.widthPixels to record.heightPixels, record.widthPixels / 3 to record.heightPixels / 3 + 4)) {
            picture(w, h)
            assertEquals("$w x $h", still.left, placed().left, 1f); assertEquals(still.top, placed().top, 1f)
            assertEquals(still.right, placed().right, 1f); assertEquals(still.bottom, placed().bottom, 1f)
        }
        picture(1_920, 1_080)
        assertTrue("another shape stays inside the still: ${placed()} in $still",
            placed().left >= still.left - 1 && placed().top >= still.top - 1 && placed().right <= still.right + 1 &&
                placed().bottom <= still.bottom + 1)
        assertEquals(16f / 9f, placed().width / placed().height, .02f)
        assertEquals(still.center.y, placed().center.y, 1f)
    }

    @Test fun aGestureTipMakesRoomForTheButtonAndForTheWords() {
        open(tip = { Box(it.fillMaxWidth().height(48.dp).testTag("tip")) })
        assertTrue("${bounds("tip")} above ${bounds(BUTTON)}", bounds("tip").bottom <= bounds(BUTTON).top - 7 * dp)
        press(); rule.runOnIdle { fake.fail(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, EOFException("short")) }; after(300)
        assertTrue(there(FAILURE)); assertFalse(there("tip"))
        touch { swipe(at(.9f), at(.1f), 150) }; after(900)
        assertFalse("the words leave with their photo", there(FAILURE))
        val low = bounds("tip").bottom
        assertTrue("lower on a photo without a button: $low", low > bounds("atlas-viewer-bottom-chrome").top - 48 * dp)
    }

    @Test fun framesOfAllShapes() {
        val still = IntSize(4_000, 3_000)
        assertEquals(Rect(0f, 350f, 400f, 650f), viewerClipFrame(400f, 1_000f, still, IntSize.Zero))
        assertEquals("1440 x 1080 of the same shape", Rect(0f, 350f, 400f, 650f),
            viewerClipFrame(400f, 1_000f, still, IntSize(1_440, 1_080)))
        assertEquals("rounded to blocks", Rect(0f, 350f, 400f, 650f),
            viewerClipFrame(400f, 1_000f, still, IntSize(1_440, 1_088)))
        assertEquals("16:9 inside 4:3", Rect(0f, 387.5f, 400f, 612.5f),
            viewerClipFrame(400f, 1_000f, still, IntSize(1_920, 1_080)))
        assertEquals("a still of unknown size", Rect(0f, 387.5f, 400f, 612.5f),
            viewerClipFrame(400f, 1_000f, IntSize.Zero, IntSize(1_920, 1_080)))
        assertEquals(Rect.Zero, viewerClipFrame(0f, 1_000f, still, still))
        assertNull(ViewerMotionSource().take(app, "content://nothing/asked"))
    }

    private companion object {
        /** A photo whose address and file name are nobody's business. */
        const val PRIVATE = "content://nl.atlas.test.files/holiday/Summer%202024.jpg"
        const val MOTION = 4
        const val BUTTON = "atlas-motion-button"
        const val CLIP = "atlas-motion-clip"
        const val FAILURE = "atlas-motion-failure"
    }
}
