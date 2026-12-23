package nl.atlas.gallery

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.allViews
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlin.math.abs
import nl.atlas.gallery.featuremedia.MotionPhotoLookupDeviceTest
import nl.atlas.gallery.testkit.advanceVirtualTime
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.onMainThread
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * J-M3 (#2284, goal #97): video and motion photos, as a person uses them. The steps are written
 * down in docs/acceptance/daily-journey.md; library, runner and report are those of the daily
 * journey ([AcceptanceJourney]). It measures and does not block: a step the app cannot do yet is a
 * line with `pass:false` and the raw error in `acceptance-m3-journey.jsonl`.
 *
 * Every step opens its own photo or video from Pictures, so it fails for its own reason only. The
 * photos are plain green and the clips plain red, then blue, so a pixel tells what is on screen.
 * Position and speed come from the viewer's own player, which the test only reads.
 */
@RunWith(AndroidJUnit4::class)
class AcceptanceM3JourneyTest : AcceptanceJourney(traces = true) {
    @get:Rule val chain: RuleChain = journeyRules(VideoAutoplayRule(on = true))

    @Test fun atlasM3Journey() {
        try {
            step(1, "Open a video and see it play") {
                val from = watchVideo().position
                awaitVideo("to play on from $from ms") { it.playing && it.position >= from + 1_000L }
            }
            step(2, "Hold the picture for twice the speed") {
                val before = watchVideo()
                check(before.speed != 2f) { "The video is at twice the speed before the hold: $before" }
                press()
                try {
                    awaitVideo("to play at twice the speed under the finger, after $before") {
                        it.playing && it.speed == 2f && it.position > before.position
                    }
                } finally {
                    release()
                }
                awaitVideo("to play at ${before.speed} again") { it.playing && it.speed == before.speed }
            }
            step(3, "Double-tap to skip ten seconds") {
                watchVideo()
                val start = pause()
                check(start.duration - start.position > 11_000L) { "No ten seconds left to skip: $start" }
                fun skip(x: Float, to: Long) {
                    doubleTap(x)
                    awaitVideo("to stand still at $to ms, after $start") { !it.playing && abs(it.position - to) <= 250L }
                }
                skip(.8f, start.position + 10_000L)
                // A quick next tap would still belong to the skip before it.
                compose.advanceVirtualTime(1_500L)
                skip(.2f, start.position)
            }
            step(4, "Choose another speed for this video") {
                watchVideo()
                val menu = hasTestTag("atlas-viewer-more-menu")
                val more = hasTestTag("atlas-viewer-more")
                compose.tap(more) { compose.exists(hasTestTag(JourneyTags.VIDEO_SPEED)) }
                compose.tap(hasTestTag(JourneyTags.VIDEO_SPEED)) { compose.exists(hasTestTag(JourneyTags.VIDEO_SPEED_2X)) }
                compose.tap(hasTestTag(JourneyTags.VIDEO_SPEED_2X)) { !compose.exists(menu) }
                awaitVideo("to play at twice the speed") { it.playing && it.speed == 2f }
                pause()
                compose.tap(hasContentDescription("Play video"))
                awaitVideo("to play at twice the speed after the pause") { it.playing && it.speed == 2f }
            }
            step(5, "Save the frame on screen as a photo") {
                watchVideo()
                pause()
                val video = video()
                val before = bytes(video)
                compose.tap(hasTestTag("atlas-video-save-frame"))
                compose.awaitThat("a new photo of the frame", WAIT_MS) { savedFrames().isNotEmpty() }
                check(before.contentEquals(bytes(video))) { "Saving a frame changed the video $video" }
                home()
                showPhoto(savedFrames().single())
            }
            step(6, "See the mark of a motion photo") {
                home()
                val photo = motionPhoto()
                val tile = showPhoto(photo)
                every(
                    "in the grid" to {
                        compose.awaitThat("a motion photo mark on the tile of $photo") {
                            compose.onAllNodes(tile, useUnmergedTree = true)
                                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                                .any { node -> node.words().any { it.contains("motion", ignoreCase = true) } }
                        }
                    },
                    "in the viewer" to {
                        compose.tap(tile) { compose.exists(viewer) }
                        compose.waitForNode(hasTestTag(JourneyTags.MOTION_BUTTON), WAIT_MS)
                    })
            }
            step(7, "Hold a motion photo to play its clip") {
                open(motionPhoto())
                photoAlone()
                // The clip can play once Atlas has found it in the file.
                compose.waitForNode(hasTestTag(JourneyTags.MOTION_BUTTON), WAIT_MS)
                awaitMiddle("the green photo", ::isGreen)
                press()
                try {
                    // Two colours, because one could be a single frame that stands still.
                    awaitMiddle("the red start of the clip under the finger", ::isRed)
                    awaitMiddle("the blue end of the clip under the finger", ::isBlue)
                } finally {
                    release()
                }
                awaitMiddle("the green photo again", ::isGreen)
            }
            step(8, "Pull the details up and close them with Back") {
                every(
                    "photo" to {
                        open(photo())
                        photoAlone()
                        pullDetailsUpAndGoBack(hasContentDescription("Photo viewer: $PHOTO.jpeg"), ::isGreen)
                    },
                    "video" to {
                        watchVideo()
                        pause()
                        pullDetailsUpAndGoBack(hasContentDescription("Video viewer: $VIDEO.mp4")) { isRed(it) || isBlue(it) }
                    })
            }
            reportMilestone("m3")
        } finally {
            removeCreated()
        }
    }

    /** Runs every part, also after one that failed, and reports each error in full. */
    private fun every(vararg parts: Pair<String, () -> Unit>) {
        val errors = parts.mapNotNull { (name, part) -> runCatching(part).exceptionOrNull()?.let { name to it } }
        if (errors.isNotEmpty()) throw AssertionError(errors.joinToString("\n") { (name, error) ->
            "$name: ${error.javaClass.name}: ${error.message}"
        }).apply { errors.forEach { (_, error) -> addSuppressed(error) } }
    }

    // ---- the invented photos and clips ----

    private var video: Uri? = null
    private var motionPhoto: Uri? = null
    private var photo: Uri? = null

    /** A minute long: a step that starts where the one before stopped still has video left. */
    private fun video(): Uri = video ?: insertVideo(FOLDER, "$VIDEO.mp4", clip(seconds = 60)).also { video = it }

    private fun motionPhoto(): Uri = motionPhoto ?: insertPhoto(FOLDER, name = "M3-moving-$RUN.jpeg",
        bytes = gpsJpeg(Color.GREEN) + MotionPhotoLookupDeviceTest().samsungTrailer(clip(seconds = 10)))
        .also { motionPhoto = it }

    private fun photo(): Uri = photo ?: insertPhoto(FOLDER, name = "$PHOTO.jpeg", bytes = gpsJpeg(Color.GREEN))
        .also { photo = it }

    /** Red for the first half, then blue. */
    private fun clip(seconds: Int): ByteArray {
        val file = File.createTempFile("acceptance-m3-", ".mp4", instrumentation.targetContext.cacheDir)
        try {
            ViewerVideoChromeJourneyTest().encodeSolidColourVideo(file, fps = 4, frameCount = seconds * 4)
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private fun bytes(uri: Uri): ByteArray = requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

    /** The photos that Save frame made of the video; they go when the journey ends. */
    private fun savedFrames(): List<Uri> {
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return requireNotNull(resolver.query(images, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("${VIDEO}_frame_%"), null)).use {
            buildList { while (it.moveToNext()) add(ContentUris.withAppendedId(images, it.getLong(0))) }
        }.onEach { if (it !in created) created += it }
    }

    // ---- the viewer ----

    private val viewer = hasTestTag("atlas-viewer")
    private val details = hasTestTag("atlas-viewer-details")

    /** Pictures, whatever the step before left open. */
    private fun home() = pictures(listOf("atlas-viewer-more-menu", "atlas-viewer"))

    private fun open(media: Uri) {
        home()
        awaitPublished(media)
        awaitLibraryStill()
        compose.tap(showPhoto(media)) { compose.exists(viewer) }
    }

    private fun watchVideo(): Playback {
        open(video())
        return awaitVideo("to play", WAIT_MS) { it.playing && it.position > 200L }
    }

    private fun pause(): Playback {
        compose.tap(hasContentDescription("Pause video")) { compose.exists(hasContentDescription("Play video")) }
        return awaitVideo("to pause") { !it.playing }
    }

    /** The photo without the details that may open with it. */
    private fun photoAlone() {
        compose.awaitScreenStill("the photo")
        if (compose.exists(details)) compose.tap(hasTestTag(JourneyTags.SHEET_HANDLE)) { !compose.exists(details) }
        compose.awaitScreenStill("the photo alone")
    }

    private data class Playback(val playing: Boolean, val position: Long, val duration: Long, val speed: Float)

    /** What the player on screen does now; null while there is none. */
    private fun playback(): Playback? {
        val activity = compose.activity
        return onMainThread {
            activity.window.decorView.allViews.filterIsInstance<PlayerView>().firstNotNullOfOrNull { it.player }
                ?.let { Playback(it.isPlaying, it.currentPosition, it.duration, it.playbackParameters.speed) }
        }
    }

    private fun awaitVideo(what: String, timeoutMs: Long = 15_000L, accept: (Playback) -> Boolean): Playback {
        var seen: Playback? = null
        try {
            compose.awaitThat("the video $what", timeoutMs) { seen = playback(); seen?.let(accept) == true }
        } catch (late: AssertionError) {
            throw AssertionError("last seen $seen; ${late.message}", late)
        }
        return checkNotNull(seen)
    }

    // ---- fingers ----

    private fun touch(gesture: TouchInjectionScope.() -> Unit) {
        compose.onNode(viewer).performTouchInput(gesture)
        compose.waitForIdle()
    }

    private fun press() {
        touch { down(Offset(width * .5f, height * .42f)) }
        compose.advanceVirtualTime(ViewConfiguration.getLongPressTimeout() + 50L)
    }

    /** On the window and not on the viewer: the finger must also come up when the viewer has gone. */
    private fun release() {
        compose.onAllNodes(isRoot()).onFirst().performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun doubleTap(x: Float) = touch {
        repeat(2) {
            down(Offset(width * x, height * .42f))
            advanceEventTime(40L)
            up()
            advanceEventTime(80L)
        }
    }

    private fun pullDetailsUpAndGoBack(page: SemanticsMatcher, isPicture: (Int) -> Boolean) {
        val whole = pictureHeight(isPicture)
        check(whole > 0) { "The picture is not on screen before the details are" }
        touch {
            down(Offset(centerX, height * .6f))
            repeat(20) { moveBy(Offset(0f, -height * .015f), delayMillis = 32L) }
            up()
        }
        compose.awaitThat("the details after a swipe up") { compose.exists(details) }
        compose.awaitScreenStill("the details")
        val top = compose.onNode(details).fetchSemanticsNode().boundsInWindow.top
        val above = pictureHeight(isPicture, until = top.toInt())
        check(above >= whole / 2) { "$above px of the picture's $whole px are visible above the details at $top px" }
        back()
        compose.awaitThat("Back to close the details") {
            !compose.exists(details) && !compose.exists(hasTestTag("atlas-details-drag-preview"))
        }
        compose.awaitScreenStill("what Back left open")
        check(compose.exists(page)) { "Back closed more than the details: ${page.description} is gone" }
    }

    // ---- what is on the glass ----

    private fun <T> screenshot(read: (Bitmap) -> T): T {
        val shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "Android gave no screenshot" }
        val pixels = shot.copy(Bitmap.Config.ARGB_8888, false)
        shot.recycle()
        return try { read(pixels) } finally { pixels.recycle() }
    }

    private fun awaitMiddle(what: String, accept: (Int) -> Boolean) {
        var seen = 0
        try {
            compose.awaitThat("$what in the middle of the screen") {
                seen = screenshot { it.getPixel(it.width / 2, it.height / 2) }
                accept(seen)
            }
        } catch (late: AssertionError) {
            throw AssertionError("the middle of the screen is #${Integer.toHexString(seen)}; ${late.message}", late)
        }
    }

    /** How many pixels of the picture one column shows, left of the buttons in the middle and above [until]. */
    private fun pictureHeight(isPicture: (Int) -> Boolean, until: Int = Int.MAX_VALUE): Int = screenshot { shot ->
        (0 until minOf(until, shot.height)).count { y -> isPicture(shot.getPixel(shot.width * 3 / 10, y)) }
    }

    private fun isGreen(pixel: Int) =
        Color.green(pixel) > Color.red(pixel) + 60 && Color.green(pixel) > Color.blue(pixel) + 60

    private fun isBlue(pixel: Int) =
        Color.blue(pixel) > Color.red(pixel) + 60 && Color.blue(pixel) > Color.green(pixel) + 60

    private fun isRed(pixel: Int) =
        Color.red(pixel) > Color.blue(pixel) + 60 && Color.red(pixel) > Color.green(pixel) + 60

    /** What a node and everything in it say, and their tags. */
    private fun SemanticsNode.words(): List<String> = listOfNotNull(
        config.getOrNull(SemanticsProperties.TestTag), config.getOrNull(SemanticsProperties.StateDescription)) +
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        children.flatMap { it.words() }

    private companion object {
        const val WAIT_MS = 30_000L
        const val FOLDER = "ATLAS-M3"
        val RUN = System.nanoTime().toString()
        val VIDEO = "M3-video-$RUN"
        val PHOTO = "M3-still-$RUN"
    }
}
