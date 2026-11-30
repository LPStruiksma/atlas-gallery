package nl.atlas.gallery

import android.util.Log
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

/**
 * #1195 B1-r3 baseline probes on unchanged production code.
 * These assert the old observations, not the desired final behavior.
 * Replace the baseline assertions with the corrected journeys before shipping.
 * No actual MediaStore mutation or OS Trash request; synthetic records only.
 */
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

    @Test fun baselineHeaderBackExitsWithTwentyStagedWithoutDiscardQuestion() {
        val records = deck(21)
        var exited by mutableStateOf(false)
        var requests = 0
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                if (exited) Text("Baseline exited") else DeclutterScreen(
                    folder, records, onExit = { exited = true },
                    onTrashRequest = { requests++ }
                )
            }
        }
        stage(20)
        rule.awaitWindowSettled()
        rule.tap(hasContentDescription("Back to Gallery")) {
            rule.exists(hasText("Baseline exited"))
        }
        rule.onNodeWithTag("atlas-declutter-surface").assertDoesNotExist()
        rule.onNodeWithTag("atlas-declutter-leave-dialog").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, requests) }
        Log.i("ATLAS_TIDY_B1", "baseline: header Back exited with 20 staged; no leave dialog or request")
    }

    @Test fun baselineReviewOf201HasDisabledTrashAction() {
        val records = deck(201)
        var requests = 0
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                DeclutterScreen(folder, records, onExit = {},
                    onTrashRequest = { requests++ })
            }
        }
        stage(201)
        rule.awaitWindowSettled()
        rule.tap(hasTestTag("atlas-declutter-review")) {
            rule.exists(hasTestTag("atlas-declutter-trash"))
        }
        rule.onNodeWithTag("atlas-declutter-trash")
            .assertTextContains("Move 201 to Android Trash", substring = true)
            .assertIsNotEnabled()
        rule.runOnIdle { assertEquals(0, requests) }
        saveUiEvidence("declutter-1195-baseline-over-cap.png")
        Log.i("ATLAS_TIDY_B1", "baseline: 201 staged, counted Trash action disabled")
    }

    @Test fun baselineReviewKeepPersistsAndSuppressesPhotoOnReopen() {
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
        rule.tap(hasText("Keep")) {
            rule.exists(hasText("No staged files yet"))
        }
        rule.runOnIdle {
            assertEquals(1, store.load(scope).size)
            assertEquals(0, requests)
            generation++
        }
        rule.awaitWindowSettled()
        rule.onNodeWithTag("atlas-declutter-complete").assertExists()
        rule.onNodeWithText("All 1 items reviewed.").assertExists()
        Log.i("ATLAS_TIDY_B1", "baseline: review-row Keep saved identity; reopened source has no undecided photo")
    }
}
