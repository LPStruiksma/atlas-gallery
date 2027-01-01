package nl.atlas.gallery

import android.accessibilityservice.AccessibilityService
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * SORT-UI #1797 (was #19): Pictures sorts on the shared order line under the
 * headline. The key opens an anchored dropdown; the direction flips in place;
 * Random reshuffles. These emulator journeys use invented media, both phone
 * themes and S24+ screenshots. No production/personal MediaStore content.
 */
@RunWith(AndroidJUnit4::class)
class PhotosSortLightJourneyTest : PhotosSortSheetJourneyTest(dark = false)

@RunWith(AndroidJUnit4::class)
class PhotosSortDarkJourneyTest : PhotosSortSheetJourneyTest(dark = true)

abstract class PhotosSortSheetJourneyTest(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixtures = SyntheticHeaderFixtures()
    private val mode = if (dark) "dark" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(PhotosSortNightModeRule(dark)).around(fixtures).around(compose)

    @Test fun everySortChoiceIsAccessibleSelectedAndClosesToPhotos() {
        compose.waitForNode(hasTestTag("atlas-photos-sort"))
        compose.waitForNode(hasText("photos & videos", substring = true))
        // A previous journey can leave Pictures persisted in any sort mode.
        // Set the desired mode explicitly and verify what the dropdown renders.
        for (choice in MediaSort.standardOptions) {
            open()
            compose.tap(hasTestTag(choice.tag()))
            closed()
            compose.waitForNode(hasText("photos & videos", substring = true))
            compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
            // The line itself reads the chosen key: no window needed to see it.
            compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionContains(
                "Sort: " + mediaSortOptionLabel(choice), substring = true)

            open()
            compose.onNodeWithTag(choice.tag()).assertIsSelected()
            MediaSort.standardOptions.forEach { entry ->
                compose.onNodeWithTag(entry.tag()).assertExists()
            }
            compose.waitForIdle()
            saveUiEvidence("sort-12-${choice.name.lowercase()}-$mode.png")
            back()
            closed()
        }

        // Random: the direction part reads "Shuffled" and reshuffles in place.
        compose.onNodeWithTag("atlas-photos-sort-direction")
            .assertContentDescriptionContains("Shuffled", substring = true)
        compose.tap(hasTestTag("atlas-photos-sort-direction"))
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()
        compose.waitForIdle()
        saveUiEvidence("sort-1797-line-random-$mode.png")

        // Android Back dismisses without applying another order.
        open()
        compose.onNodeWithTag(MediaSortKey.RANDOM.tag()).assertIsSelected()
        back()
        closed()
        open()
        compose.onNodeWithTag(MediaSortKey.RANDOM.tag()).assertIsSelected()
        compose.tap(hasTestTag(MediaSortKey.DATE_CREATED.tag()))
        closed()

        // The direction flips in one tap and keeps the key.
        val line = compose.onNodeWithTag("atlas-photos-sort-direction")
        val before = if (compose.exists(hasContentDescription("Newest first", substring = true)))
            "Newest first" else "Oldest first"
        val after = if (before == "Newest first") "Oldest first" else "Newest first"
        compose.tap(hasTestTag("atlas-photos-sort-direction"))
        compose.waitUntil(10_000L) {
            compose.exists(hasTestTag("atlas-photos-sort-direction") and
                hasContentDescription(after, substring = true))
        }
        line.assertContentDescriptionContains(after, substring = true)
        compose.onNodeWithTag("atlas-photos-sort")
            .assertContentDescriptionContains(
                "Sort: Date taken, " + after.replaceFirstChar { it.lowercase() }, substring = true)
        compose.waitForIdle()
        saveUiEvidence("sort-1797-line-date-$mode.png")
        // Leave Newest first, the default, for later journeys.
        if (after != "Newest first") compose.tap(hasTestTag("atlas-photos-sort-direction"))
    }

    /**
     * Opens the dropdown and returns once its first and last choice exist (rule 5):
     * the dropdown is a separate popup window that attaches a moment after the tap.
     */
    private fun open() {
        compose.tap(hasTestTag("atlas-photos-sort"))
        compose.awaitThat("the sort dropdown open with all choices") {
            compose.exists(hasTestTag(MediaSort.standardOptions.first().tag())) &&
                compose.exists(hasTestTag(MediaSort.standardOptions.last().tag()))
        }
    }

    private fun closed() {
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasTestTag("atlas-photos-sort-menu"))
                .fetchSemanticsNodes().isEmpty()
        }
    }

    private fun back() {
        // #82: on CI a launcher ANR dialog ("Application Not Responding:
        // com.android.launcher3") took window focus just before the final Back,
        // consumed it, and the sheet correctly stayed open (PR #115 shard 0,
        // ATLAS_SORT_BACK log). Only press Back once ATLAS holds focus; the
        // gesture and the sheet assertion are unchanged.
        awaitAppFocus()
        val before = describeFocus()
        android.util.Log.i("ATLAS_SORT_BACK", "before Android Back: $before")
        val accepted = try {
            InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
                AccessibilityService.GLOBAL_ACTION_BACK)
        } finally {
            android.util.Log.i("ATLAS_SORT_BACK", "after Android Back: ${describeFocus()}")
        }
        assertTrue("Android Back action accepted (before: $before)", accepted)
        // The API35 emulator's Launcher3 sometimes raises an ANR between
        // awaitAppFocus() and the global Back action. That system dialog can
        // consume Back, leaving this app's sheet open. Only retry when the
        // launcher ANR was actually focused AND the sheet remains present;
        // an app-owned sheet that fails to close must still fail this test.
        compose.waitForIdle()
        val after = describeFocus()
        if (after.contains("Application Not Responding: com.android.launcher3") &&
            compose.onAllNodes(hasTestTag("atlas-photos-sort-menu"))
                .fetchSemanticsNodes().isNotEmpty()) {
            clearSystemAnrDialogs(attempts = 1)
            awaitAppFocus()
            val retriedFrom = describeFocus()
            assertTrue("ATLAS must regain focus after Launcher3 ANR: $retriedFrom",
                APP_FOCUS.containsMatchIn(retriedFrom))
            assertTrue("Android Back retry after Launcher3 ANR accepted",
                InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
                    AccessibilityService.GLOBAL_ACTION_BACK))
        }
    }

    /**
     * Waits up to 10 s for an ATLAS window to hold focus, pressing Wait on a
     * launcher ANR dialog meanwhile. Without that focus the Back would go to
     * another window, so a timeout fails here and names the window that has it.
     */
    private fun awaitAppFocus() = compose.awaitThat("an ATLAS window to hold focus", timeoutMs = 10_000L) {
        APP_FOCUS.containsMatchIn(describeFocus()) ||
            clearSystemAnrDialogs(attempts = 1).let { false }
    }

    private fun MediaSortKey.tag() = "atlas-media-sort-${name.lowercase()}"
}

/** Changes the emulator theme before launching MainActivity and restores it. */
private class PhotosSortNightModeRule(private val dark: Boolean) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val before = shell("cmd uimode night").substringAfter(":").trim()
                shell("cmd uimode night " + if (dark) "yes" else "no")
                try {
                    base.evaluate()
                } finally {
                    if (before in setOf("yes", "no", "auto")) shell("cmd uimode night $before")
                }
            }
        }

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd)
            .use { it.readBytes().decodeToString() }
    }
}

/**
 * An ATLAS window holds focus (see [describeFocus]): the main window, by its name in
 * `dumpsys window`, or the open dropdown. Android calls that one "Pop-Up Window" without
 * naming the app, so it is known by its package in the accessibility window list.
 */
private val APP_FOCUS =
    Regex("""mCurrentFocus=Window\{\S+ u\d+ nl\.atlas\.gallery/|app '[^']*' nl\.atlas\.gallery focused""")
