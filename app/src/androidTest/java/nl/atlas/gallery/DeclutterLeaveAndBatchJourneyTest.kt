package nl.atlas.gallery

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Corrected B1-r3 screen-level journeys. Synthetic records only; the
 * completion callback is simulated here. Real Android consent is a separate
 * acceptance journey, not established by these tests. */
@RunWith(AndroidJUnit4::class)
class DeclutterLeaveAndBatchJourneyTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain
        .outerRule(KeyboardRule()).around(S24DisplayRule()).around(rule)

    private val folder = "Pictures/ATLAS-Synthetic-1195/"
    private fun deck(count: Int) = (1..count).map { i ->
        MediaRecord(
            i.toLong(), "content://nl.atlas.gallery.test.invalid/1195/$i",
            "Synthetic-1195-$i.png", folder, i * 1024L, i.toLong(), false
        )
    }

    private fun stage(count: Int) {
        repeat(count) { i ->
            // S24DisplayRule changes display size/density before the activity starts.
            // The real window insets can still move while Compose reports idle.
            // Wait for the focused window and stable insets before each physical tap;
            // do not retry a delivered pointer or relax the tap's geometry checks.
            rule.awaitWindowSettled()
            rule.tap(hasTestTag("atlas-declutter-discard")) {
                rule.exists(hasText("Review staged (${i + 1})"))
            }
        }
    }

    @Test fun headerBackCancelThenDiscardPreservesTwentyChoices() {
        val records = deck(21)
        var exited by mutableStateOf(false)
        var requests = 0
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                if (exited) Text("Exited") else DeclutterScreen(
                    folder, records, onExit = { exited = true },
                    onTrashRequest = { requests++ }
                )
            }
        }
        stage(20)
        rule.awaitWindowSettled()
        rule.tap(hasContentDescription("Back to Gallery")) {
            rule.exists(hasTestTag("atlas-declutter-leave-dialog"))
        }
        rule.onNodeWithText("Your 20 set-aside choices will be lost.").assertExists()
        saveUiEvidence("declutter-1195-A-discard-light.png")
        rule.onNodeWithTag("atlas-declutter-leave-stay").performClick()
        rule.onNodeWithText("Review staged (20)").assertExists()
        rule.onNodeWithContentDescription("Back to Gallery").performClick()
        rule.onNodeWithTag("atlas-declutter-leave-search").performClick()
        rule.onNodeWithText("Exited").assertExists()
        rule.runOnIdle { assertEquals(0, requests) }
    }

    @Test fun review201UsesExactRoundsAndCancellationPreservesOrder() {
        val records = deck(201)
        val requests = mutableListOf<List<MediaRecord>>()
        var verifying by mutableStateOf(false)
        var completed by mutableStateOf<List<MediaRecord>?>(null)
        var exited by mutableStateOf(false)
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(density.density, fontScale)
            ) {
                AtlasGalleryTheme(dark = dark) {
                    if (exited) Text("Exited") else DeclutterScreen(folder, records,
                        onExit = { exited = true }, verifying = verifying,
                        completedBatch = completed,
                        onBatchConsumed = { final -> completed = null; verifying = false; exited = final },
                        onTrashRequest = { requests.add(it); verifying = true })
                }
            }
        }
        stage(201)
        rule.awaitWindowSettled()
        rule.tap(hasTestTag("atlas-declutter-review")) {
            rule.exists(hasTestTag("atlas-declutter-trash"))
        }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 200 of 201")
            .assertIsEnabled()
        saveUiEvidence("declutter-1195-B-201-light.png")
        rule.runOnIdle { dark = true; fontScale = 2f }
        rule.onNodeWithTag("atlas-declutter-trash").assertIsDisplayed()
        saveUiEvidence("declutter-1195-F-201-dark-large.png")
        rule.runOnIdle { dark = false; fontScale = 1f }
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.onNodeWithTag("atlas-declutter-confirm").assertDoesNotExist()
        rule.onNodeWithTag("atlas-declutter-trash").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(records.take(200), requests.single()) }
        saveUiEvidence("declutter-1195-C-checking-light.png")
        // Simulate cancellation, not a real Android activity result.
        rule.runOnIdle { verifying = false }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 200 of 201")
        saveUiEvidence("declutter-1195-E-cancelled-light.png")
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.runOnIdle {
            assertEquals(requests[0], requests[1])
            completed = requests[1]
        }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 1").assertIsEnabled()
        rule.onNodeWithText("1 set aside").assertExists()
        saveUiEvidence("declutter-1195-D-between-rounds-light.png")
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.runOnIdle { assertEquals(records.drop(200), requests[2]); verifying = false }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 1").assertIsEnabled()
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.runOnIdle { assertEquals(requests[2], requests[3]); completed = requests[3] }
        rule.onNodeWithText("Exited").assertExists()
    }

    @Test fun reviewRemoveDoesNotPersistKeepAndPhotoReturnsOnReopen() {
        val records = deck(1)
        val store = InMemoryDeclutterKeepStore()
        val scope = declutterScopeKey("album", folder, sort = "size")
        var generation by mutableIntStateOf(0)
        var requests = 0
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                key(generation) {
                    DeclutterScreen(folder, records, onExit = {},
                        onTrashRequest = { requests++ }, scopeKey = scope, keepStore = store)
                }
            }
        }
        stage(1)
        rule.awaitWindowSettled()
        rule.tap(hasTestTag("atlas-declutter-review")) {
            rule.exists(hasTestTag("atlas-declutter-trash"))
        }
        rule.awaitWindowSettled()
        rule.tap(hasText("Remove")) {
            rule.exists(hasText("No staged files yet"))
        }
        rule.runOnIdle {
            assertEquals(0, store.load(scope).size
            assertEquals(0, requests)
            generation++
        }
        rule.awaitWindowSettled()
        rule.onNodeWithTag("atlas-declutter-complete").assertDoesNotExist()
        rule.onNodeWithTag("atlas-declutter-card").assertExists()
    }
}
