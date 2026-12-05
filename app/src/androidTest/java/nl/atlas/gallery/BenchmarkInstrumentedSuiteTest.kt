package nl.atlas.gallery

import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.featuregrid.SMALLER_TILES_ACTION
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.RuleChain

/**
 * Discovered API-35 instrumentation entry for BENCH-RUN-1's non-A1 rows.
 *
 * The fixture owner is outermost; the private People host is installed after
 * fixture setup but before MainActivity launches. This test is assigned to
 * shard zero only, so the fixed report pair has one future owner. It purposely
 * does NOT emit atlas-benchmark.json/txt: those files are canonical only once
 * the independent process-cold A1 host samples have been joined and validated.
 */
@RunWith(AndroidJUnit4::class)
class BenchmarkInstrumentedSuiteTest {
    private val fixtures = PerformanceSuiteTest.fixtureRule()
    private val people = BenchmarkNamedPeople()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures)
        .around(people)
        .around(compose)

    private fun exists(tag: String): Boolean =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun displayed(tag: String): Boolean =
        runCatching { compose.onNodeWithTag(tag).assertIsDisplayed(); true }.getOrDefault(false)

    fun awaitTag(tag: String) {
        compose.awaitThat("benchmark UI node $tag is available", timeoutMs = 30_000L) { exists(tag) }
        compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun pressBack() {
        compose.runOnUiThread {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    /** Return to Photos without recreating the Activity or timing navigation. */
    private fun photosHome() {
        repeat(6) {
            if (displayed("atlas-nav-photos")) {
                compose.tap(hasTestTag("atlas-nav-photos"))
                awaitTag("atlas-timeline-grid")
                setColumns(4)
                return
            }
            pressBack()
        }
        error("Cannot return to the Pictures grid from the benchmark action")
    }

    private fun setColumns(target: Int) {
        require(target in setOf(3, 4, 7))
        repeat(8) {
            val grid = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode()
            val description = grid.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
            val current = Regex("(\\d+) columns").find(description)?.groupValues?.get(1)?.toInt()
                ?: error("Pictures grid has no recognized column state: $description")
            if (current == target) return
            val label = if (current < target) SMALLER_TILES_ACTION else LARGER_TILES_ACTION
            val action = grid.config.getOrNull(SemanticsActions.CustomActions)
                ?.firstOrNull { it.label == label }
                ?: error("Pictures grid does not expose $label at $current columns")
            compose.runOnIdle { check(action.action()) { "Grid action failed: $label" } }
            compose.waitForIdle()
        }
        error("Pictures grid did not reach $target columns")
    }

    private fun showTile(id: Long) {
        val tag = "atlas-timeline-media-$id"
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag(tag))
        awaitTag(tag)
    }

    private fun openPhoto(id: Long, name: String) {
        showTile(id)
        compose.tap(hasTestTag("atlas-timeline-media-$id"))
        compose.awaitThat("benchmark photo viewer opens", timeoutMs = 30_000L) {
            compose.onAllNodes(hasContentDescription("Photo viewer: $name"))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openVideo(id: Long) {
        showTile(id)
        compose.tap(hasTestTag("atlas-timeline-media-$id"))
        compose.awaitThat("benchmark video viewer opens", timeoutMs = 30_000L) {
            compose.onAllNodes(hasContentDescription("Video viewer: ${PerformanceSuiteTest.VIDEO_NAME}"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        // Re-opening a viewer is not accepted as a reset: explicitly pause,
        // seek to zero and leave it paused outside the timed interval.
        val pause = hasTestTag("atlas-video-play-pause") and hasContentDescription("Pause video")
        if (compose.onAllNodes(pause).fetchSemanticsNodes().isNotEmpty()) compose.tap(pause)
        compose.onNodeWithTag("atlas-video-seek")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        val play = hasTestTag("atlas-video-play-pause") and hasContentDescription("Play video")
        compose.awaitThat("synthetic video is paused at its first frame", timeoutMs = 15_000L) {
            compose.onAllNodes(play).fetchSemanticsNodes().isNotEmpty() &&
                compose.onNodeWithTag("atlas-video-seek").fetchSemanticsNode()
                    .config[SemanticsProperties.ProgressBarRangeInfo].current < .1f
        }
    }

    private fun reset(action: UsageAction, selection: PerformanceSuiteTest.Selection,
                      person: PerformanceSuiteTest.NamedPerson) {
        photosHome()
        when (action) {
            UsageAction.A2, UsageAction.A3 ->
                showTile(selection.firstId)
            UsageAction.A4, UsageAction.A7 ->
                openPhoto(selection.firstId, selection.firstName)
            UsageAction.A10 -> {
                compose.tap(hasTestTag("atlas-nav-albums"))
                awaitTag("atlas-collections-people")
                compose.tap(hasTestTag("atlas-collections-people"))
                awaitTag("atlas-native-person-album")
                compose.onNode(hasTestTag("atlas-native-person-album") and
                    hasText(person.name, substring = true)).assertIsDisplayed()
            }
            UsageAction.A14 -> openVideo(selection.videoId)
            UsageAction.A16 -> {
                showTile(selection.firstId)
                showTile(selection.secondId)
            }
            UsageAction.A20 -> {
                openPhoto(selection.firstId, selection.firstName)
                val favourite = hasTestTag("atlas-viewer-favourite")
                if (compose.onAllNodes(favourite and isSelected()).fetchSemanticsNodes().isNotEmpty()) {
                    compose.tap(favourite)
                }
                compose.onNode(favourite).assertIsNotSelected()
            }
            else -> Unit
        }
    }

    private fun resetSevenColumns() {
        photosHome()
        setColumns(7)
        showTile(activeSelectionFirstId)
    }

    private var activeSelectionFirstId: Long = -1L

    @Test
    fun discoveredNonA1ContractReadySuite() {
        val args = InstrumentationRegistry.getArguments()
        val shardIndex = args.getString("shardIndex") ?: "0"
        org.junit.Assume.assumeTrue(
            "BENCH-RUN-1 canonical report ownership is shard zero only",
            shardIndex == "0"
        )

        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        val inventory = fixtures.awaitPublication(compose, vm)
        val ownedIds = fixtures.ownedIds()
        BenchmarkSelection.fromNewestPublication(
            inventory, ownedIds, PerformanceSuiteTest.PHOTO_COUNT
        )

        // The publication epoch is the same scope key MainActivity passes to
        // rememberPeopleDiscovery; no grant token is inferred from media URIs.
        val named = people.seed(vm.publishedInventory.value.epoch.toString(), inventory, ownedIds)
        val suite = PerformanceSuiteTest(
            compose = compose,
            syntheticIds = ownedIds,
            back = ::pressBack,
            activity = compose.activity
        )
        val selection = suite.selectFromPublication(inventory)
        activeSelectionFirstId = selection.firstId
        val rows = suite.measureNonCold(
            selection = selection,
            person = named,
            repetitions = 5,
            reset = { action -> reset(action, selection, named) },
            resetSevenColumns = ::resetSevenColumns
        )

        check(rows.isNotEmpty()) { "No non-A1 benchmark rows were produced" }
        Log.i(TAG, "NON_A1_PARTIAL rows=${rows.size} fixture=${PerformanceSuiteTest.fixture}")
        rows.forEach { Log.i(TAG, it.pasteLine()) }
        // Deliberately no canonical JSON/text pair: A1 host evidence is still
        // outstanding and must be joined before BenchmarkReport construction.
    }

    private companion object {
        const val TAG = "ATLAS_BENCHMARK"
    }
}
