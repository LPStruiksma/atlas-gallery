package nl.atlas.gallery

import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    private fun dateOf(step: Int) = LocalDate.of(2023, 12, 16 - step)
    private fun fixtureName(step: Int) =
        "IMG_${dateOf(step).format(DateTimeFormatter.BASIC_ISO_DATE)}_120000_VIEWKEEP_${run}_$step.png"
    private val media = SyntheticHeaderFixtures(
        sizes = List(4) { 120 to 90 },
        folderOf = { folder },
        nameOf = { step, _ -> fixtureName(step) },
        takenOf = { step, _ -> dateOf(step).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(media).around(compose)

    @Test fun swapPersonThenBackKeepsTheSwipedPhoto(): Unit =
        keepsPlaceAcross(menuRow = "atlas-viewer-swap-person", screen = "swap-person-flow")

    @Test fun aiEditThenBackKeepsTheSwipedPhoto(): Unit =
        keepsPlaceAcross(menuRow = "atlas-viewer-ai-edit", screen = "atlas-ai-edit-screen")

    @Test fun datedNamesPreserveOrderWithMissingTakenAndReversedModifiedTimes() {
        val steps = 1..4
        val undated = steps.map { "IMG_VIEWKEEP_${run}_$it.png" }
        val dated = steps.map(::fixtureName)
        fun replay(names: List<String>, source: MediaDateSource): List<String> =
            names.mapIndexed { index, name ->
                val date = resolveMediaDate(0L, name, 1_730_000_000L + index, 1_720_000_000L)
                assertEquals("fallback source for $name", source, date.source)
                name to date.millis
            }.sortedByDescending { it.second }.map { it.first }

        val negative = replay(undated, MediaDateSource.MODIFIED)
        val positive = replay(dated, MediaDateSource.FILENAME_TIMESTAMP)
        assertEquals(undated.reversed(), negative)
        assertFalse("wrong-order fixture 1 is rejected on page 4", isExpectedPage(
            undated.first(), negative.indexOf(undated.first()) + 1 == 1, undated.first()))
        assertEquals(dated, positive)
        assertTrue(isExpectedPage(dated.first(), positive.indexOf(dated.first()) + 1 == 1, dated.first()))
        Log.i("ATLAS_VIEW_KEEP2058", "fallback control: undated fixture1=4/4; dated fixture1=1/4")
    }

    private fun keepsPlaceAcross(menuRow: String, screen: String) {
        val rows = (1..4).map(::readRow)
        Log.i("ATLAS_VIEW_KEEP2058", "menu=$menuRow effective newest first=" +
            rows.sortedByDescending { it.date.millis }.joinToString { "${it.name}#${it.id}:${it.date}" })
        val tile = hasTestTag("atlas-timeline-media-${rows.first().id}")
        compose.awaitThat("Photos grid published", timeoutMs = 60_000L) { compose.exists(tile) }
        compose.tap(tile)
        awaitPage(1, "opened newest fixture")

        for (step in 2..3) {
            compose.onNodeWithTag("atlas-viewer").performTouchInput { swipeLeft() }
            awaitPage(step, "real left swipe ${step - 1}", timeoutMs = 15_000L)
        }

        compose.awaitThat("viewer overflow") { compose.exists(hasTestTag("atlas-viewer-more")) }
        compose.tap(hasTestTag("atlas-viewer-more"))
        compose.awaitThat("$menuRow menu row") { compose.exists(hasTestTag(menuRow)) }
        compose.tap(hasTestTag(menuRow))
        compose.awaitThat("$screen open") { compose.exists(hasTestTag(screen)) }

        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.awaitThat("$screen closed by Back", timeoutMs = 30_000L) { !compose.exists(hasTestTag(screen)) }
        awaitPage(3, "Android Back retains the previously swiped fixture")
    }

    private data class Row(val id: Long, val name: String, val date: ResolvedMediaDate)

    private fun readRow(step: Int): Row {
        val name = fixtureName(step)
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        return resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)!!.use {
            check(it.moveToFirst()) { "no fixture row for $name" }
            val row = Row(it.getLong(0), name, resolveMediaDate(it.getLong(1), name, it.getLong(2), it.getLong(3)))
            check(!it.moveToNext()) { "ambiguous fixture row for $name" }
            row
        }
    }

    private fun isExpectedPage(name: String?, exactCounter: Boolean, expectedName: String): Boolean =
        exactCounter && name == expectedName

    private fun awaitPage(step: Int, action: String, timeoutMs: Long = 60_000L) {
        val name = fixtureName(step)
        val counter = hasTestTag("atlas-photo-counter") and hasText("$step of 4")
        compose.awaitThat("$action: exact $name at $step of 4", timeoutMs = timeoutMs) {
            compose.exists(hasTestTag("atlas-viewer")) &&
                isExpectedPage(currentNames().singleOrNull(), compose.exists(counter), name)
        }
        Log.i("ATLAS_VIEW_KEEP2058", "$action: $name at $step of 4")
    }

    private fun currentNames(): List<String> =
        compose.onAllNodes(hasContentDescription("Photo viewer: ", substring = true))
            .fetchSemanticsNodes().mapNotNull {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            }.map { it.removePrefix("Photo viewer: ") }.distinct()
}
