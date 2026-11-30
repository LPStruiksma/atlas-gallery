package nl.atlas.gallery

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

/**
 * Disjoint BENCH-RUN-1 action bindings. Not a discovered JUnit test yet:
 * Fixture ownership/reset, runner orchestration and the host A1 join are outstanding.
 * The final suite must validate [bindings] with BenchmarkRunner.requireCoverage
 * before measuring and never publish a partial canonical report.
 */
internal class PerformanceSuiteTest(
    private val compose: ComposeTestRule,
    private val syntheticIds: Set<Long>,
    private val back: () -> Unit,
    private val activity: Activity
) {
    companion object {
        const val FIXTURE_FOLDER = BenchmarkSelection.FOLDER
        const val FIXTURE_COUNT = 2000
        const val PHOTO_COUNT = FIXTURE_COUNT - 1
        const val VIDEO_NAME = BenchmarkSelection.VIDEO
        val fixture = BenchmarkFixture(1, FIXTURE_COUNT)

        /** The outer guard runs before any MediaStore insert or cache mutation. */
        fun fixtureRule(): TestRule {
            val emulator = TestRule { base, _ ->
                object : Statement() {
                    override fun evaluate() {
                        check(Build.VERSION.SDK_INT == 35 &&
                            (Build.HARDWARE.contains("ranchu", true) ||
                                Build.HARDWARE.contains("goldfish", true)) &&
                            (Build.FINGERPRINT.contains("generic", true) ||
                                Build.PRODUCT.contains("sdk", true))) {
                            "BENCH-RUN-1 requires a disposable API 35 emulator"
                        }
                        base.evaluate()
                    }
                }
            }
            return RuleChain.outerRule(emulator).around(SyntheticHeaderFixtures(
                sizes = List(PHOTO_COUNT) { 96 to 72 },
                folderOf = { FIXTURE_FOLDER },
                nameOf = { step, _ -> "IMG_BENCH_1241_${step}.png" },
                takenOf = { step, _ -> 1_800_000_000_000L - step * 60_000L }
            )).around(BenchmarkVideoFixture())
        }
    }

    private val gridTag = "atlas-timeline-grid"
    private val tilePrefix = "atlas-timeline-media-"
    private val tileMatcher = SemanticsMatcher("synthetic timeline tile") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)
            ?.takeIf { it.startsWith(tilePrefix) }
            ?.removePrefix(tilePrefix)?.toLongOrNull() in syntheticIds
    }

    init {
        require(syntheticIds.size == FIXTURE_COUNT) { "Expected exactly 2000 synthetic fixture IDs" }
    }

    private fun tag(value: String) = hasTestTag(value)
    private fun node(value: String) = compose.onNodeWithTag(value)
    private fun show(matcher: SemanticsMatcher) {
        compose.waitForNode(matcher)
        compose.onNode(matcher).assertIsDisplayed()
    }
    private fun show(value: String) = show(tag(value))
    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun tile(id: Long): String {
        require(id in syntheticIds) { "Not a benchmark fixture ID" }
        return "$tilePrefix$id"
    }
    private fun visibleIds(): Set<Long> =
        compose.onAllNodes(tileMatcher).fetchSemanticsNodes().mapNotNull {
            it.config.getOrNull(SemanticsProperties.TestTag)
                ?.removePrefix(tilePrefix)?.toLongOrNull()
        }.toSet()
    private fun scroll(): Float = node(gridTag).fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun photo(name: String) = hasContentDescription("Photo viewer: $name")
    private fun click(value: String) {
        show(value)
        compose.tap(tag(value))
    }
    private fun click(matcher: SemanticsMatcher) {
        show(matcher)
        compose.tap(matcher)
    }

    /** Collect only from successful real scroll actions; setup/reset is untimed. */
    private val captures = mutableMapOf<BenchmarkMetric, MutableList<BenchmarkFrameRun>>()

    fun frameRows(): List<BenchmarkRow> = captures.flatMap { (metric, runs) ->
        val over = when (metric) {
            BenchmarkMetric.GRID_4_FRAME -> BenchmarkMetric.GRID_4_OVER_BUDGET
            BenchmarkMetric.GRID_7_FRAME -> BenchmarkMetric.GRID_7_OVER_BUDGET
            BenchmarkMetric.PERSON_SCROLL_FRAME -> BenchmarkMetric.PERSON_SCROLL_OVER_BUDGET
            else -> error("Not a scroll metric: $metric")
        }
        val (frames, percentage) = BenchmarkRunner.frameRows(metric, over, fixture, runs)
        listOf(frames, percentage)
    }

    private fun recordScroll(): BenchmarkFrameRun {
        val bounds = node(gridTag).fetchSemanticsNode().boundsInWindow
        return BenchmarkRealScroll.capture(activity, bounds)
    }

    private fun keep(metric: BenchmarkMetric, run: BenchmarkFrameRun) {
        captures.getOrPut(metric) { mutableListOf() }.add(run)
    }

    data class NamedPerson(val name: String, val mediaIds: Set<Long>) {
        init { require(name.startsWith("Synthetic Bench ") && mediaIds.size > 30) }
    }

    private fun personTiles(person: NamedPerson): Set<Long> =
        compose.onAllNodes(SemanticsMatcher("synthetic person media tile") { n ->
            val t = n.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            t.startsWith(tilePrefix) || t.startsWith("atlas-grid-media-")
        }).fetchSemanticsNodes().mapNotNull { n ->
            n.config.getOrNull(SemanticsProperties.TestTag)?.substringAfterLast('-')?.toLongOrNull()
        }.toSet().also { ids ->
            check(ids.all { it in person.mediaIds }) { "Unexpected person/search tile IDs: ${ids - person.mediaIds}" }
        }

    private fun port(before: () -> Unit, action: () -> Unit, after: () -> Unit): BenchmarkStepPort =
        object : BenchmarkStepPort {
            override fun assertPrecondition(step: BenchmarkStep): Boolean {
                before()
                return true
            }
            override fun executeSynthetic(step: BenchmarkStep): Long {
                val start = SystemClock.elapsedRealtimeNanos()
                action()
                compose.waitForIdle()
                return SystemClock.elapsedRealtimeNanos() - start
            }
            override fun assertResult(step: BenchmarkStep): Boolean {
                after()
                return true
            }
        }

    /** Extra seven-column series: reset density and scroll position outside capture. */
    fun captureSevenColumnFling() {
        show(tag(gridTag) and SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "7 columns"))
        val before = scroll()
        val oldIds = visibleIds()
        check(oldIds.isNotEmpty())
        val frames = recordScroll()
        compose.awaitThat("seven-column fling advances synthetic tiles", timeoutMs = 30_000L) {
            scroll() > before && (visibleIds() - oldIds).isNotEmpty()
        }
        keep(BenchmarkMetric.GRID_7_FRAME, frames)
    }

    /** Caller restores the starting surface before each repetition. */
    data class Selection(val firstId: Long, val firstName: String,
                         val secondId: Long, val secondName: String, val videoId: Long)

    /** Await an authoritative publication before calling this. The fixture
     * owner supplies the exact IDs inserted in this run, not names guessed
     * from the visible grid. Starting surfaces still require explicit reset.
     */
    fun selectFromPublication(items: List<MediaRecord>): Selection {
        val selected = BenchmarkSelection.fromNewestPublication(items, syntheticIds, PHOTO_COUNT)
        return Selection(selected.first.id, selected.first.name, selected.second.id,
            selected.second.name, selected.video.id)
    }

    /** Execute all non-A1 catalog-ready actions in catalog order. The caller
     * resets the actual UI outside measurement, including selection and video.
     * Never write a report from these rows alone.
     */
    fun measureNonCold(selection: Selection, person: NamedPerson, repetitions: Int = 5,
                       reset: (UsageAction) -> Unit, resetSevenColumns: () -> Unit): List<BenchmarkRow> {
        require(repetitions > 0)
        check(captures.isEmpty()) { "Use a fresh runner for every benchmark suite" }
        val registry = bindings(selection, person)
        BenchmarkRunner.requireCoverage(registry.keys)
        val rows = BenchmarkActionCatalog.steps.filter {
            it.availability == BenchmarkAvailability.CONTRACT_READY && it.action != UsageAction.A1
        }.map { step ->
            BenchmarkRunner.measure(step.action, fixture, repetitions) {
                reset(step.action)
                registry.getValue(step.action).invoke()
            }
        }
        repeat(repetitions) {
            resetSevenColumns()
            captureSevenColumnFling()
        }
        return rows + BenchmarkRunner.extraRows(fixture, repetitions, frameRows())
    }

    fun bindings(selection: Selection, person: NamedPerson): Map<UsageAction, () -> BenchmarkStepPort> {
        val firstTile = tile(selection.firstId)
        val secondTile = tile(selection.secondId)
        require(setOf(selection.firstId, selection.secondId, selection.videoId).size == 3)
        require(selection.videoId in syntheticIds)
        require(person.mediaIds.all { it in syntheticIds })
        val personCard = tag("atlas-native-person-album") and hasText(person.name, substring = true)
        val peopleSection = tag("atlas-collections-people")
        val firstPhoto = photo(selection.firstName)
        val secondPhoto = photo(selection.secondName)
        return mapOf(
            UsageAction.A2 to {
                var oldScroll = 0f
                var oldIds = emptySet<Long>()
                lateinit var frames: BenchmarkFrameRun
                port({
                    show(tag(gridTag) and SemanticsMatcher.expectValue(
                        SemanticsProperties.StateDescription, "4 columns"))
                    oldScroll = scroll()
                    oldIds = visibleIds()
                    check(oldIds.isNotEmpty())
                }, {
                    frames = recordScroll()
                    compose.awaitThat("Pictures fling advances synthetic tiles", timeoutMs = 30_000L) {
                        scroll() > oldScroll && (visibleIds() - oldIds).isNotEmpty()
                    }
                }, {
                    check(scroll() > oldScroll)
                    check((visibleIds() - oldIds).isNotEmpty())
                    keep(BenchmarkMetric.GRID_4_FRAME, frames)
                })
            },
            UsageAction.A3 to {
                port({ show(firstTile) }, {
                    click(firstTile)
                    show(firstPhoto)
                }, { show(firstPhoto) })
            },
            UsageAction.A4 to {
                port({ show(firstPhoto) }, {
                    node("atlas-main-pager").performTouchInput { swipeLeft() }
                    show(secondPhoto)
                }, { show(secondPhoto) })
            },
            UsageAction.A7 to {
                port({ show(firstPhoto) }, {
                    click("atlas-back")
                    show(firstTile)
                }, { show(firstTile) })
            },
            UsageAction.A9 to {
                port({ show("atlas-nav-albums") }, {
                    click("atlas-nav-albums")
                    click(peopleSection)
                    show("atlas-people-home")
                    show(personCard)
                }, { show("atlas-people-home"); show(personCard) })
            },
            UsageAction.A10 to {
                var oldIds = emptySet<Long>()
                var oldScroll = 0f
                lateinit var frames: BenchmarkFrameRun
                port({ show(personCard) }, {
                    click(personCard)
                    show("atlas-person-page")
                    show(gridTag)
                    show(hasText(person.name, substring = true))
                    compose.awaitThat("named synthetic person's first tiles") { personTiles(person).isNotEmpty() }
                    oldIds = personTiles(person)
                    oldScroll = scroll()
                    frames = recordScroll()
                    compose.awaitThat("person scroll advances synthetic tiles", timeoutMs = 30_000L) {
                        scroll() > oldScroll && (personTiles(person) - oldIds).isNotEmpty()
                    }
                }, {
                    show("atlas-person-page")
                    check(scroll() > oldScroll && (personTiles(person) - oldIds).isNotEmpty())
                    keep(BenchmarkMetric.PERSON_SCROLL_FRAME, frames)
                })
            },
            UsageAction.A11 to {
                val suggestion = tag("atlas-search-person-suggestion") and hasText(person.name, substring = true)
                port({ show("atlas-nav-search") }, {
                    click("atlas-nav-search")
                    show("atlas-search-field")
                    compose.typeText(tag("atlas-search-field"), person.name)
                    click(suggestion)
                    show("atlas-search-person-chip")
                    compose.awaitThat("named search returns synthetic person media") {
                        personTiles(person).isNotEmpty()
                    }
                }, {
                    show("atlas-search-person-chip")
                    check(personTiles(person).isNotEmpty())
                })
            },
            UsageAction.A12 to {
                val four = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 columns")
                val three = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "3 columns")
                port({ show(tag(gridTag) and four) }, {
                    node(gridTag).performTouchInput {
                        pinch(start0 = center - Offset(75f, 0f),
                            end0 = center - Offset(112.5f, 0f),
                            start1 = center + Offset(75f, 0f),
                            end1 = center + Offset(112.5f, 0f),
                            durationMillis = 400L)
                    }
                    show(tag(gridTag) and three)
                }, { show(tag(gridTag) and three) })
            },
            UsageAction.A14 to {
                val video = hasContentDescription("Video viewer: $VIDEO_NAME")
                val play = tag("atlas-video-play-pause") and hasContentDescription("Play video")
                val seek = "atlas-video-seek"
                fun progress(): Float = node(seek).fetchSemanticsNode()
                    .config[SemanticsProperties.ProgressBarRangeInfo].current
                var start = 0f
                port({
                    show(video)
                    show("atlas-viewer-video-player")
                    show(play)
                    show(seek)
                    node(seek).assertIsEnabled()
                    start = progress()
                    check(start < .1f) { "A14 must start with the synthetic clip reset: $start" }
                }, {
                    click(play)
                    show(tag("atlas-video-play-pause") and hasContentDescription("Pause video"))
                    compose.awaitThat("synthetic playback advances to rendered blue frame", timeoutMs = 15_000L) {
                        progress() > .5f && BenchmarkVideoFixture.blueFrameVisible(activity,
                            compose.onNode(video).fetchSemanticsNode().boundsInWindow)
                    }
                }, {
                    show(video)
                    check(progress() > start)
                })
            },
            UsageAction.A15 to {
                val album = tag("atlas-album-card") and hasText(FIXTURE_FOLDER, substring = true)
                val title = tag("atlas-header-title") and hasText(FIXTURE_FOLDER)
                port({ show("atlas-nav-albums") }, {
                    click("atlas-nav-albums")
                    show(album)
                    click(album)
                    show(title)
                    compose.waitForNode(tileMatcher)
                }, {
                    show(title)
                    check(visibleIds().isNotEmpty())
                })
            },
            UsageAction.A16 to {
                val count = tag("atlas-selection-count") and hasText("2 selected")
                port({ show(firstTile); show(secondTile) }, {
                    node(firstTile).performTouchInput { longClick() }
                    show(tag("atlas-selection-count") and hasText("1 selected"))
                    click(secondTile)
                    show(count)
                }, {
                    show(count)
                    node(firstTile).assertIsSelected()
                    node(secondTile).assertIsSelected()
                })
            },
            UsageAction.A20 to {
                val favourite = "atlas-viewer-favourite"
                port({
                    show(firstPhoto)
                    node(favourite).assertIsNotSelected()
                }, {
                    click(favourite)
                    show(tag(favourite) and isSelected())
                    click("atlas-viewer-details-open")
                    show("atlas-viewer-details")
                }, {
                    show("atlas-viewer-details")
                    // Fixture favourite reset is outside the measurement.
                    back()
                    show(tag(favourite) and isSelected())
                    click(favourite)
                    node(favourite).assertIsNotSelected()
                })
            },
            UsageAction.A22 to {
                val settings = tag("atlas-header-title") and hasText("Settings")
                port({ show("atlas-photos-sort") }, {
                    click("atlas-photos-sort")
                    show("atlas-photos-sort-sheet")
                    back()
                    compose.awaitThat("sort sheet closes", timeoutMs = 30_000L) { !exists(tag("atlas-photos-sort-sheet")) }
                    click("atlas-header-more")
                    click("atlas-library-status")
                    show(settings)
                }, { show(settings) })
            }
        )
    }
}
