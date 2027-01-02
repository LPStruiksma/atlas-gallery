package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurecreate.CreateTestHooks
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.TestKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1596 CREATE-1 in the real Activity at the S24+ size, on invented scenes this
 * test draws, inserts and deletes ([CreateFixtures]):
 * - Collage: select 4 → More → Create → Collage, hold-and-drag swap, pick a
 *   layout, a low-space refusal with Free up space (Storage and back),
 *   Save then Cancel (nothing left behind), then Save: a new JPEG beside the
 *   sources opens in the viewer and no source changed.
 * - GIF: select 12 → Create offers GIF only, change speed, Save: a GIF89a with
 *   longest side 720 opens in the viewer.
 * Screenshots go to the emulator-only UI-evidence folder (scripts/ui-evidence.d/1596-create.txt).
 */
@RunWith(AndroidJUnit4::class)
class CreateCollageGifJourneyTest {
    private val fixtures = CreateFixtures(12)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
            .around(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun collageSwapLayoutNoSpaceCancelThenSaveOpensTheNewJpeg() {
        val ids = fixtures.ids
        val before = fixtures.sourceStamps()
        select(ids.take(4))
        openCreate()
        compose.awaitThat("atlas-create-collage", LONG) { compose.exists(hasTestTag("atlas-create-collage")) }
        compose.awaitThat("atlas-create-gif", LONG) { compose.exists(hasTestTag("atlas-create-gif")) }
        compose.waitForIdle()
        saveUiEvidence("create-1596-sheet.png")

        compose.onNodeWithTag("atlas-create-collage").performClick()
        compose.awaitThat("atlas-create-collage-page", LONG) { compose.exists(hasTestTag("atlas-create-collage-page")) }
        compose.awaitThat("atlas-create-cell-3", LONG) { compose.exists(hasTestTag("atlas-create-cell-3")) }
        compose.awaitThat("atlas-create-swap-hint", LONG) { compose.exists(hasTestTag("atlas-create-swap-hint")) }
        compose.awaitThat("decoded photos drawn", LONG) {
            compose.onAllNodes(hasTestTag("atlas-create-photo"), useUnmergedTree = true).fetchSemanticsNodes().size >= 4 + 4 * 4
        } // preview cells + the four layout tiles
        compose.waitForIdle()
        saveUiEvidence("create-1596-collage.png")

        // Hold photo 1, drag it over photo 2: lapis destination + lifted photo, then release swaps.
        val preview = compose.onNodeWithTag("atlas-create-collage-preview").fetchSemanticsNode().boundsInRoot
        val from = compose.onNodeWithTag("atlas-create-cell-0").fetchSemanticsNode().boundsInRoot.center - preview.topLeft
        val to = compose.onNodeWithTag("atlas-create-cell-1").fetchSemanticsNode().boundsInRoot.center - preview.topLeft
        compose.onNodeWithTag("atlas-create-collage-preview").performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200L)
            moveTo(from + Offset(12f, 12f))
            // Stop three quarters of the way: the finger is over photo 2, so its lapis
            // destination shows beside the lifted photo.
            repeat(6) { step -> moveTo(from + (to - from) * (0.75f * (step + 1) / 6f)) }
        }
        compose.waitForIdle()
        saveUiEvidence("create-1596-collage-drag.png")
        compose.onNodeWithTag("atlas-create-collage-preview").performTouchInput { up() }
        // The first swap retires the first-open hint (persisted).
        compose.awaitThat("swap hint retires after the first swap", LONG) {
            compose.onAllNodes(hasTestTag("atlas-create-swap-hint")).fetchSemanticsNodes().isEmpty()
        }

        compose.onNodeWithTag("atlas-create-layout-4-one-over-three").performScrollTo().performClick()
        compose.waitForIdle()
        saveUiEvidence("create-1596-collage-layout.png")

        // Not enough space: nothing is written, the reason names the numbers, Free up space opens Storage.
        CreateTestHooks.freeBytesOverride = 1L * 1024 * 1024
        compose.onNodeWithTag("atlas-create-save").performClick()
        compose.awaitThat("atlas-create-free-space", LONG) { compose.exists(hasTestTag("atlas-create-free-space")) }
        compose.awaitThat("atlas-create-message", LONG) { compose.exists(hasTestTag("atlas-create-message")) }
        compose.waitForIdle()
        saveUiEvidence("create-1596-no-space.png")
        assertTrue(fixtures.created("Collage_").isEmpty())
        compose.onNodeWithTag("atlas-create-free-space").performClick()
        compose.awaitThat("atlas-insights-screen", LONG) { compose.exists(hasTestTag("atlas-insights-screen")) }
        compose.waitForIdle()
        saveUiEvidence("create-1596-free-space.png")
        CreateTestHooks.freeBytesOverride = null
        // ONE-7 (#1222): Storage alone lies over the collage.
        back()
        compose.awaitThat("atlas-create-collage-page", LONG) { compose.exists(hasTestTag("atlas-create-collage-page")) }
        // Back from Free up space keeps the chosen layout (and the swapped order) and offers Save again.
        compose.awaitThat("chosen layout kept after the detour", LONG) {
            compose.exists(hasTestTag("atlas-create-layout-4-one-over-three") and isSelected())
        }
        compose.awaitThat("Save offered again", LONG) { compose.exists(hasTestTag("atlas-create-save")) }

        // Cancel while saving leaves no file, pending or published.
        CreateTestHooks.holdAfterInsertMillis = 20_000L
        compose.onNodeWithTag("atlas-create-save").performClick()
        compose.awaitThat("atlas-create-progress", LONG) { compose.exists(hasTestTag("atlas-create-progress")) }
        compose.awaitThat("pending collage row exists", LONG) { fixtures.created("Collage_").isNotEmpty() }
        compose.waitForIdle()
        saveUiEvidence("create-1596-saving.png")
        compose.onNodeWithTag("atlas-create-cancel").performClick()
        compose.awaitThat("atlas-create-message", LONG) { compose.exists(hasTestTag("atlas-create-message")) }
        compose.awaitThat("cancelled collage leaves nothing", LONG) { fixtures.created("Collage_").isEmpty() }
        CreateTestHooks.holdAfterInsertMillis = 0L

        compose.onNodeWithTag("atlas-create-save").performClick()
        compose.awaitThat("atlas-viewer", LONG) { compose.exists(hasTestTag("atlas-viewer")) }
        val made = fixtures.created("Collage_")
        assertEquals("one collage: $made", 1, made.size)
        val (name, row) = made.entries.single()
        assertTrue(name, name.endsWith(".jpg"))
        assertFalse("published", row.second)
        val bytes = fixtures.bytesOf(row.first)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        assertEquals(2160, bounds.outWidth)
        assertEquals(2880, bounds.outHeight)
        assertEquals("sources unchanged", before, fixtures.sourceStamps())
        compose.waitForIdle()
        saveUiEvidence("create-1596-collage-saved.png")
    }

    @Test fun gifOfTwelvePhotosChangesSpeedAndSavesALoopingGif() {
        val ids = fixtures.ids
        val before = fixtures.sourceStamps()
        select(ids)
        openCreate()
        compose.awaitThat("atlas-create-gif", LONG) { compose.exists(hasTestTag("atlas-create-gif")) }
        compose.waitForIdle()
        // 7 to 50 photos: GIF only.
        assertTrue(compose.onAllNodes(hasTestTag("atlas-create-collage")).fetchSemanticsNodes().isEmpty())
        saveUiEvidence("create-1596-sheet-gif.png")

        compose.onNodeWithTag("atlas-create-gif").performClick()
        compose.awaitThat("atlas-create-gif-page", LONG) { compose.exists(hasTestTag("atlas-create-gif-page")) }
        compose.awaitThat("text 0.5 s per photo", LONG) { compose.exists(hasText("0.5 s per photo")) }
        compose.awaitThat("decoded photos drawn", LONG) {
            compose.onAllNodes(hasTestTag("atlas-create-photo"), useUnmergedTree = true).fetchSemanticsNodes().size >= 1 + 6
        }
        compose.waitForIdle()
        saveUiEvidence("create-1596-gif.png")

        compose.onNodeWithTag("atlas-create-speed").performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
        compose.awaitThat("text 0.3 s per photo", LONG) { compose.exists(hasText("0.3 s per photo")) }
        compose.waitForIdle()
        saveUiEvidence("create-1596-gif-speed.png")

        compose.onNodeWithTag("atlas-create-save").performClick()
        compose.awaitThat("atlas-viewer", LONG) { compose.exists(hasTestTag("atlas-viewer")) }
        val made = fixtures.created("GIF_")
        assertEquals("one GIF: $made", 1, made.size)
        val (name, row) = made.entries.single()
        assertTrue(name, name.endsWith(".gif"))
        assertFalse("published", row.second)
        val bytes = fixtures.bytesOf(row.first)
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        val w = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
        val h = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
        assertEquals("longest side 720 ($w×$h)", 720, maxOf(w, h))
        assertTrue("NETSCAPE loop block", String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))
        assertEquals("sources unchanged", before, fixtures.sourceStamps())
        compose.waitForIdle()
        saveUiEvidence("create-1596-gif-saved.png")
    }

    private fun select(ids: List<Long>) {
        compose.awaitThat("atlas-nav-photos", LONG) { compose.exists(hasTestTag("atlas-nav-photos")) }
        ids.forEach { id -> compose.awaitThat("timeline item $id", LONG) { compose.exists(hasTestTag("atlas-timeline-media-$id")) } }
        compose.waitForIdle()
        ids.forEachIndexed { k, id ->
            compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-$id"))
            // #2022: the first selected photo brings in the selection bars and a tip; a raw
            // click that lands while the rows still move is not counted. tap() waits for them.
            val tile = hasTestTag("atlas-timeline-media-$id")
            if (k == 0) compose.onNode(tile).performTouchInput { longClick() } else compose.tap(tile)
            compose.awaitThat("atlas-selection-count and text ${k + 1} selected", LONG) { compose.exists(hasTestTag("atlas-selection-count") and hasText("${k + 1} selected")) }
        }
    }

    private fun openCreate() {
        compose.tap(hasTestTag("atlas-selection-more"), timeoutMs = LONG) { compose.exists(hasTestTag("atlas-selection-create")) }
        compose.tap(hasTestTag("atlas-selection-create"))
        compose.awaitThat("atlas-create-sheet", LONG) { compose.exists(hasTestTag("atlas-create-sheet")) }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object { const val LONG = 60_000L }
}
