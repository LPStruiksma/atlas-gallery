package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.assertFullyVisible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * PERF-0 (#121, design brief revision 2): Settings → Advanced → Performance in
 * the brief's state matrix, at the S24+ size. The report reads the aggregates
 * passed in, so every capture is deterministic: synthetic numbers only, no
 * media, no People data. Light and dark × populated and no data, at both
 * normal and 200% font for the native heap and PSS rows (#605).
 */
@RunWith(AndroidJUnit4::class)
class PerformanceSettingsJourneyTest {
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val overviewTags = listOf("cold_start_ms", "viewer_ms", "grid_frame_ms",
        "face_photos_min", "visual_photos_min", "heap_fraction", "native_heap_mib",
        "process_pss_mib").map { "atlas-perf-$it" }

    @Test fun performanceReportStateMatrix() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var data by mutableStateOf(PerformanceAggregates())
        var generation by mutableIntStateOf(0)
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            // A new generation starts collapsed, like a fresh Settings visit.
                            key(generation) {
                                AtlasSettingsScreen(
                                    scanPhase = null, onPauseScan = null, onResumeScan = null,
                                    visualIndexOn = null, showPhotoDetails = false,
                                    versionName = "0.0.0-test", onVisualIndex = {},
                                    onPeopleNumbers = {}, onPhotoDetails = {}, onImportV4 = {},
                                    onLinkV4 = {}, onDiagnostics = {}, performance = data)
                            }
                        }
                    }
                }
            }
        }

        for (populated in listOf(true, false)) {
            for (isDark in listOf(false, true)) {
                compose.runOnIdle {
                    dark = isDark; fontScale = 1f
                    data = if (populated) syntheticAggregates() else PerformanceAggregates()
                    generation++
                }
                openReport()
                val theme = if (isDark) "dark" else "light"
                val state = if (populated) "populated" else "empty"

                // Preserve PERF-0's original six-row first viewport invariant.
                scrollToTop("atlas-settings-performance")
                val viewportBottom = compose.onNodeWithTag("atlas-settings-screen")
                    .fetchSemanticsNode().boundsInRoot.bottom
                overviewTags.take(6).forEach { tag ->
                    compose.onNodeWithTag(tag).assertIsDisplayed()
                    val bottom = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.bottom
                    assertTrue("$tag below the first viewport ($bottom > $viewportBottom)",
                        bottom <= viewportBottom + 1f)
                }
                // Separate full-viewport captures keep each new row readable.
                captureMemoryRows(theme, state, populated, 1f)
                if (!populated) {
                    assertEquals(8 + PerformanceReport.INSTRUMENTED_ACTIONS,
                        compose.onAllNodesWithText(PerformanceReport.NO_DATA)
                            .fetchSemanticsNodes().size)
                }
                scrollToTop("atlas-settings-performance")
                saveUiEvidence("perf-0-overview-$theme-$state.png")

                scrollToTop("atlas-perf-actions-heading")
                compose.onNodeWithTag("atlas-perf-action_a22_ms").performScrollTo()
                    .assertIsDisplayed()
                scrollToTop("atlas-perf-actions-heading")
                saveUiEvidence("perf-0-actions-$theme-$state.png")
            }
        }

        // 200% font: preserve the original overview capture and prove the two
        // new rows separately in all four theme/state combinations.
        for (populated in listOf(true, false)) {
            for (isDark in listOf(false, true)) {
                compose.runOnIdle {
                    dark = isDark; fontScale = 2f
                    data = if (populated) syntheticAggregates() else PerformanceAggregates()
                    generation++
                }
                openReport()
                if (populated && !isDark) {
                    scrollToTop("atlas-settings-performance")
                    val rootRight = compose.onRoot().fetchSemanticsNode().boundsInRoot.right
                    overviewTags.forEach { tag ->
                        compose.onNodeWithTag(tag).performScrollTo()
                        val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                        assertTrue("$tag clipped at 200%: $bounds", bounds.right <= rootRight + 1f)
                    }
                    scrollToTop("atlas-settings-performance")
                    saveUiEvidence("perf-0-overview-light-populated-font200.png")
                }
                val theme = if (isDark) "dark" else "light"
                val state = if (populated) "populated" else "empty"
                captureMemoryRows(theme, state, populated, 2f)
            }
        }
    }

    private fun captureMemoryRows(theme: String, state: String, populated: Boolean, scale: Float) {
        val suffix = if (scale == 2f) "-font200" else ""
        val rows = listOf(
            Triple("native_heap_mib", "Native heap",
                "p50 140.0 MiB · p95 160.0 MiB · max 160.0 MiB · 3 samples"),
            Triple("process_pss_mib", "Process PSS",
                "p50 620.0 MiB · p95 700.0 MiB · max 700.0 MiB · 3 samples")
        )
        for ((metric, label, populatedValue) in rows) {
            val tag = "atlas-perf-$metric"
            scrollToTop(tag)
            val row = compose.onNodeWithTag(tag).assertFullyVisible().fetchSemanticsNode()
            val viewport = compose.onNodeWithTag("atlas-settings-screen")
                .fetchSemanticsNode().boundsInRoot
            val bounds = row.boundsInRoot
            assertTrue("$tag outside safe Settings viewport: $bounds vs $viewport",
                bounds.left >= viewport.left - 1f && bounds.top >= viewport.top - 1f &&
                    bounds.right <= viewport.right + 1f && bounds.bottom <= viewport.bottom + 1f)
            // The tag alone cannot prove that the two text children are intact.
            // Scope the exact synthetic value to this row (empty values repeat).
            for (expected in listOf(label, if (populated) populatedValue else PerformanceReport.NO_DATA)) {
                val child = compose.onNode(
                    hasText(expected) and hasAnyAncestor(hasTestTag(tag)),
                    useUnmergedTree = true
                ).assertFullyVisible().fetchSemanticsNode()
                val childBounds = child.boundsInRoot
                assertTrue("$tag text outside row: $childBounds vs $bounds",
                    childBounds.left >= bounds.left - 1f && childBounds.top >= bounds.top - 1f &&
                        childBounds.right <= bounds.right + 1f && childBounds.bottom <= bounds.bottom + 1f)
                val layouts = mutableListOf<TextLayoutResult>()
                child.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                val layout = layouts.single()
                assertEquals("$tag font scale", scale, layout.layoutInput.density.fontScale, 0.01f)
                val overflowMessage = "$tag text overflow: $expected"
                // Compose's paragraph allocation can be wider than the measured
                // text node even when every actual line fits (observed #605:
                // 900px paragraph, 239px node, 237.30078px line). Check the
                // actual measured line extents, not the paragraph width flag.
                val complete = layout.layoutInput.text.text == expected &&
                    completeTextFits(
                        layout.size.width, layout.size.height, expected.length,
                        layout.didOverflowHeight,
                        (0 until layout.lineCount).map { line ->
                            LineGeometry(
                                layout.getLineLeft(line), layout.getLineRight(line),
                                layout.getLineTop(line), layout.getLineBottom(line),
                                layout.getLineStart(line),
                                layout.getLineEnd(line, visibleEnd = false),
                                layout.isLineEllipsized(line)
                            )
                        }
                    )
                // Collect geometry only on failure, in the assertion message so
                // connected-test JUnit XML retains it even if PNG pulling fails.
                val diagnostic = if (!complete) {
                    runCatching {
                        buildString {
                            append("theme=$theme state=$state requestedFontScale=$scale")
                            append(" viewport=$viewport row=$bounds child=$childBounds")
                            append(" size=${layout.size} constraints=${layout.layoutInput.constraints}")
                            append(" density=${layout.layoutInput.density.density}")
                            append(" fontScale=${layout.layoutInput.density.fontScale}")
                            append(" didOverflowWidth=${layout.didOverflowWidth}")
                            append(" didOverflowHeight=${layout.didOverflowHeight}")
                            append(" multiParagraphWidth=${layout.multiParagraph.width}")
                            append(" multiParagraphHeight=${layout.multiParagraph.height}")
                            append(" inputMatches=${layout.layoutInput.text.text == expected}")
                            append(" lineCount=${layout.lineCount}")
                            for (line in 0 until layout.lineCount) {
                                append(" line[$line]=(left=${layout.getLineLeft(line)}")
                                append(", right=${layout.getLineRight(line)}")
                                append(", top=${layout.getLineTop(line)}")
                                append(", bottom=${layout.getLineBottom(line)}")
                                append(", start=${layout.getLineStart(line)}")
                                append(", end=${layout.getLineEnd(line, visibleEnd = false)}")
                                append(", ellipsized=${layout.isLineEllipsized(line)})")
                            }
                        }
                    }.getOrElse { "layout diagnostics unavailable: ${it.javaClass.simpleName}" }
                } else ""
                assertTrue(
                    if (diagnostic.isEmpty()) overflowMessage else "$overflowMessage; $diagnostic",
                    complete
                )
            }
            val name = if (metric == "native_heap_mib") "native-heap" else "process-pss"
            saveUiEvidence("perf-0-$name-$theme-$state$suffix.png")
        }
    }

    private data class LineGeometry(
        val left: Float, val right: Float, val top: Float, val bottom: Float,
        val start: Int, val end: Int, val ellipsized: Boolean
    )

    // No blanket rounding allowance: line coordinates are in the same pixel
    // coordinate space as TextLayoutResult.size. Require contiguous full input
    // coverage as well as geometry, so omitted lines cannot silently pass.
    private fun completeTextFits(
        width: Int, height: Int, textLength: Int, overflowHeight: Boolean,
        lines: List<LineGeometry>
    ): Boolean {
        if (width <= 0 || height <= 0 || textLength <= 0 || overflowHeight ||
            lines.isEmpty()) return false
        var next = 0
        for (line in lines) {
            if (!line.left.isFinite() || !line.right.isFinite() ||
                !line.top.isFinite() || !line.bottom.isFinite() ||
                line.left < 0f || line.right < line.left || line.right > width ||
                line.top < 0f || line.bottom <= line.top || line.bottom > height ||
                line.ellipsized || line.start != next || line.end <= line.start ||
                line.end > textLength) return false
            next = line.end
        }
        return next == textLength
    }

    @Test fun measuredTextCoverageRejectsClippingAndOmission() {
        // Reproduce the diagnostic geometry: allocated paragraph width 900,
        // measured node width 239, line right 237.30078. The width flag alone
        // was true despite the actual line fitting.
        val fitting = LineGeometry(0f, 237.30078f, 0f, 62f, 0, 11, false)
        fun fits(vararg lines: LineGeometry, heightOverflow: Boolean = false) =
            completeTextFits(239, 124, 11, heightOverflow, lines.toList())
        assertTrue(completeTextFits(239, 62, 11, false, listOf(fitting)))
        assertTrue(fits(fitting.copy(end = 5),
            fitting.copy(top = 62f, bottom = 124f, start = 5)))
        assertTrue("right clipping", !fits(fitting.copy(right = 239.01f)))
        assertTrue("left clipping", !fits(fitting.copy(left = -0.01f)))
        assertTrue("bottom clipping", !fits(fitting.copy(bottom = 124.01f)))
        assertTrue("top clipping", !fits(fitting.copy(top = -0.01f)))
        assertTrue("height overflow", !fits(fitting, heightOverflow = true))
        assertTrue("ellipsis", !fits(fitting.copy(ellipsized = true)))
        assertTrue("omitted text", !fits(fitting.copy(end = 10)))
        assertTrue("gap in coverage", !fits(fitting.copy(end = 5),
            fitting.copy(top = 62f, bottom = 124f, start = 6)))
        assertTrue("missing geometry", !fits())
        assertTrue("invalid geometry", !fits(fitting.copy(right = Float.NaN)))
        assertTrue("reversed geometry", !fits(fitting.copy(left = 238f)))
        assertTrue("empty line coverage", !fits(fitting.copy(end = 0)))
    }

    private fun openReport() {
        compose.waitForNode(hasTestTag("atlas-settings-advanced"))
        compose.onNodeWithTag("atlas-settings-advanced").performScrollTo().performClick()
        compose.waitForNode(hasTestTag("atlas-settings-performance"))
        compose.onNodeWithTag("atlas-settings-performance").performScrollTo().performClick()
        compose.waitForNode(hasTestTag("atlas-perf-cold_start_ms"))
    }

    /** Scrolls the Settings list so [tag]'s top sits at the top of the viewport. */
    private fun scrollToTop(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo()
        compose.waitForIdle()
        val screenTop = compose.onNodeWithTag("atlas-settings-screen")
            .fetchSemanticsNode().boundsInRoot.top
        val nodeTop = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithTag("atlas-settings-screen")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, nodeTop - screenTop) }
        compose.waitForIdle()
    }

    /** Fixed synthetic numbers: not a measurement of any device. */
    private fun syntheticAggregates() = PerformanceAggregates().apply {
        listOf(380.0, 412.0, 455.0, 690.0).forEach { record("cold_start_ms", it) }
        listOf(64.0, 80.0, 120.0).forEach { record("viewer_ms", it) }
        listOf(8.3, 9.0, 12.0, 18.0, 33.0).forEach { record("grid_frame_ms", it) }
        listOf(0.0, 0.0, 0.0, 0.0, 1.0).forEach { record("grid_frame_over_budget", it) }
        listOf(41.0, 45.0, 52.0).forEach { record("face_photos_min", it) }
        listOf(58.0, 63.0, 70.0).forEach { record("visual_photos_min", it) }
        listOf(0.30, 0.38, 0.41).forEach { record("heap_fraction", it) }
        listOf(120.0, 140.0, 160.0).forEach { record("native_heap_mib", it) }
        listOf(540.0, 620.0, 700.0).forEach { record("process_pss_mib", it) }
        listOf(380.0, 412.0, 690.0).forEach { record("action_a1_ms", it) }
        listOf(64.0, 80.0).forEach { record("action_a3_ms", it) }
        listOf(140.0, 210.0).forEach { record("action_a9_ms", it) }
    }
}
