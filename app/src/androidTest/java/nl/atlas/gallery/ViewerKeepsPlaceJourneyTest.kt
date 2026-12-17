package nl.atlas.gallery

import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * VIEW-KEEP (#2032), Lukas 2026-12-13: swipe a few photos on in the viewer, open Swap person (or
 * AI Edit), go Back, and the viewer must show the photo you were on, not the one you opened.
 * Both tools replace the viewer while open, so the viewer mounts again on return.
 * Synthetic fixtures only; the real MainActivity, real taps and real Back.
 */
@RunWith(AndroidJUnit4::class)
class ViewerKeepsPlaceJourneyTest {
    private val run = UUID.randomUUID().toString().take(8)
    private val folder = "ATLAS-VIEW-KEEP-$run"
    // MediaStore may clear DATE_TAKEN on a PNG without EXIF. The camera
    // filename must sort identically or fixture 1 can end up last (4 of 4).
    private val today = LocalDate.now()
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)
    private fun taken(step: Int) = today.minusDays(step.toLong()).atTime(12, 0)
    private fun fileName(step: Int) = "IMG_${taken(step).format(stamp)}_VIEWKEEP_${run}_$step.png"

    private val media = SyntheticHeaderFixtures(
        sizes = List(4) { 120 to 90 },
        folderOf = { folder },
        takenOf = { step, _ -> taken(step).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() },
        nameOf = { step, millis ->
            val name = fileName(step)
            assertEquals("order without PNG capture metadata", millis, resolveMediaDate(0, name, 0, 0).millis)
            name
        }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(media).around(compose)

    @Test fun swapPersonThenBackKeepsTheSwipedPhoto(): Unit =
        keepsPlaceAcross(menuRow = "atlas-viewer-swap-person", screen = "swap-person-flow")

    @Test fun aiEditThenBackKeepsTheSwipedPhoto(): Unit =
        keepsPlaceAcross(menuRow = "atlas-viewer-ai-edit", screen = "atlas-ai-edit-screen")

    private fun keepsPlaceAcross(menuRow: String, screen: String) {
        // Step 1 is the newest fixture, so swiping left moves on to older fixtures.
        val tile = hasTestTag("atlas-timeline-media-${idOf(1)}")
        compose.awaitThat("Photos grid published", timeoutMs = 60_000L) { compose.exists(tile) }
        compose.tap(tile)
        awaitViewerPhoto()
        val opened = settledPhotoName()
        assertEquals("opened on the newest fixture", fileName(1), opened)

        repeat(2) { step ->
            val before = settledPhotoName()
            compose.onNodeWithTag("atlas-main-pager").performTouchInput { swipeLeft() }
            compose.awaitThat("swipe ${step + 1} settles on another photo") {
                currentNames().let { it.size == 1 && it.single() != before }
            }
            compose.waitForIdle()
        }
        val swiped = settledPhotoName()
        assertNotEquals("precondition: the viewer moved off the opened photo", opened, swiped)

        compose.awaitThat("viewer overflow") { compose.exists(hasTestTag("atlas-viewer-more")) }
        compose.tap(hasTestTag("atlas-viewer-more"))
        compose.awaitThat("$menuRow menu row") { compose.exists(hasTestTag(menuRow)) }
        compose.tap(hasTestTag(menuRow))
        compose.awaitThat("$screen open") { compose.exists(hasTestTag(screen)) }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("$screen closed by Back", timeoutMs = 30_000L) { !compose.exists(hasTestTag(screen)) }
        awaitViewerPhoto()
        assertEquals("Back returns to the photo you were on, not the one you opened", swiped, settledPhotoName())
    }

    private fun idOf(step: Int): Long {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        return resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(fileName(step)), null)!!
            .use { check(it.moveToFirst()) { "no fixture row for step $step" }; it.getLong(0) }
    }

    private fun awaitViewerPhoto() {
        compose.awaitThat("the photo viewer shows one photo", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-viewer")) && currentNames().size == 1
        }
        compose.waitForIdle()
    }

    private fun currentNames(): List<String> =
        compose.onAllNodes(hasContentDescription("Photo viewer: ", substring = true))
            .fetchSemanticsNodes().mapNotNull {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            }.map { it.removePrefix("Photo viewer: ") }.distinct()

    private fun settledPhotoName(): String =
        currentNames().also { check(it.size == 1) { "expected one focused photo, saw $it" } }.single()
}
