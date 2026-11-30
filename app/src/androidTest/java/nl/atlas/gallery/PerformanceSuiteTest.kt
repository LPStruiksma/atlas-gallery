package nl.atlas.gallery

import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

/**
 * Disjoint BENCH-RUN-1 action bindings. Not a discovered JUnit test yet:
 * People, Search, video, frame counters and the host A1 join are outstanding.
 * The final suite must validate [bindings] with BenchmarkRunner.requireCoverage
 * before measuring and never publish a partial canonical report.
 */
internal class PerformanceSuiteTest(
    private val compose: ComposeTestRule,
    private val syntheticIds: Set<Long>,
    private val back: () -> Unit
) {
    companion object {
        const val FIXTURE_FOLDER = "ATLAS-Bench-1241-v1"
        const val FIXTURE_COUNT = 2000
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
                sizes = List(FIXTURE_COUNT) { 96 to 72 },
                folderOf = { FIXTURE_FOLDER },
                nameOf = { step, _ -> "IMG_BENCH_1241_${step}.png" },
                takenOf = { step, _ -> 1_800_000_000_000L - step * 60_000L }
            ))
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
        node(value).performClick()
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

    /** Caller restores the starting surface before each repetition. */
    data class Selection(val firstId: Long, val firstName: String,
                         val secondId: Long, val secondName: String)

    fun bindings(selection: Selection): Map<UsageAction, () -> BenchmarkStepPort> {
        val firstTile = tile(selection.firstId)
        val secondTile = tile(selection.secondId)
        require(selection.firstId != selection.secondId)
        val firstPhoto = photo(selection.firstName)
        val secondPhoto = photo(selection.secondName)
        return mapOf(
            UsageAction.A2 to {
                var oldScroll = 0f
                var oldIds = emptySet<Long>()
                port({
                    show(gridTag)
                    oldScroll = scroll()
                    oldIds = visibleIds()
                    check(oldIds.isNotEmpty())
                }, {
                    node(gridTag).performTouchInput { swipeUp(durationMillis = 200L) }
                    compose.waitUntil(30_000L) {
                        scroll() > oldScroll && (visibleIds() - oldIds).isNotEmpty()
                    }
                }, {
                    check(scroll() > oldScroll)
                    check((visibleIds() - oldIds).isNotEmpty())
                })
            },
            UsageAction.A3 to {
                port({ show(firstTile) }, {
                    node(firstTile).performClick()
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
                    node("atlas-back").performClick()
                    show(firstTile)
                }, { show(firstTile) })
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
            UsageAction.A15 to {
                val album = tag("atlas-album-card") and hasText(FIXTURE_FOLDER, substring = true)
                val title = tag("atlas-header-title") and hasText(FIXTURE_FOLDER)
                port({ show("atlas-nav-albums") }, {
                    click("atlas-nav-albums")
                    show(album)
                    compose.onNode(album).performClick()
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
                    node(secondTile).performClick()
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
                    compose.waitUntil(30_000L) { !exists(tag("atlas-photos-sort-sheet")) }
                    click("atlas-header-more")
                    click("atlas-library-status")
                    show(settings)
                }, { show(settings) })
            }
        )
    }
}
