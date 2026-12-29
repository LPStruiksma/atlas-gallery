package nl.atlas.gallery

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.accessibilityservice.AccessibilityService
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.PeopleSortChoice
import nl.atlas.gallery.featurepeopleui.PeopleSortKey
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SORT-UI #1797 design evidence: the shared order line on Pictures (the real
 * header and [PhotosOrderLine] over a synthetic grid) and on the real People
 * screen, closed and with its dropdown open, light and dark, 100% and 200%
 * font, portrait and landscape. Albums is captured by AlbumsSortSheetJourneyTest,
 * the live Pictures route by PhotosSortSheetJourneyTest. Invented data only.
 */
@RunWith(AndroidJUnit4::class)
class SortOrderLineEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun picturesAndPeopleClosedOpenThemesAndFontScale() = journey("portrait") { state ->
        for (scale in listOf(1f, 2f)) for (dark in listOf(false, true)) {
            state.scale = scale; state.dark = dark
            val look = (if (dark) "dark" else "light") + if (scale == 2f) "-font200" else ""

            state.screen = "pictures"
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionEquals(
                "Sort: Date taken, newest first")
            compose.onNodeWithTag("atlas-photos-sort").assertHeightIsAtLeast(48.dp)
            compose.onNodeWithTag("atlas-photos-sort-direction").assertHeightIsAtLeast(48.dp)
            saveUiEvidence("sort-1797-pictures-closed-$look.png")
            openAndCapture("atlas-photos-sort", "atlas-media-sort-date_created",
                "sort-1797-pictures-open-$look.png")
            compose.onNodeWithTag("atlas-media-sort-date_created").assertIsSelected()
            assertLabelsWhole(listOf("date_created", "date_modified", "file_name", "size", "random")
                .map { "atlas-media-sort-$it-label" }, scale)
            back("atlas-photos-sort-menu")

            state.screen = "people"
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-people-sort-open").assertContentDescriptionEquals(
                "Sort: First appearance, oldest first")
            saveUiEvidence("sort-1797-people-closed-$look.png")
            openAndCapture("atlas-people-sort-open", "atlas-people-sort-MEDIA_COUNT",
                "sort-1797-people-open-$look.png")
            assertLabelsWhole(PeopleSortKey.entries.map { "atlas-people-sort-${it.name}-label" }, scale)
            back("atlas-people-sort-menu")
        }
    }

    private fun openAndCapture(opener: String, firstItem: String, name: String) {
        compose.onNodeWithTag(opener).performClick()
        compose.awaitThat("$firstItem in the order dropdown") {
            compose.exists(hasTestTag(firstItem))
        }
        // The dropdown is its own window: compare on-screen positions.
        val line = compose.onNodeWithTag(opener).fetchSemanticsNode().positionOnScreen
        val item = compose.onNodeWithTag(firstItem).fetchSemanticsNode().positionOnScreen
        assertTrue("dropdown hangs under its line (line=$line item=$item)", item.y >= line.y)
        compose.waitForIdle()
        saveUiEvidence(name)
    }

    /** Long key names stay whole: one or two lines, never clipped, at every font scale. */
    private fun assertLabelsWhole(tags: List<String>, scale: Float) {
        for (tag in tags) {
            val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertTrue("$tag laid out at ${scale}x", layout.layoutInput.density.fontScale >= scale - 0.01f)
            assertTrue("$tag is one or two lines", layout.lineCount in 1..2)
            assertTrue("$tag is not clipped", !layout.hasVisualOverflow)
        }
    }

    private fun back(menuTag: String) {
        assertTrue("Android Back accepted", InstrumentationRegistry.getInstrumentation().uiAutomation
            .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        compose.awaitThat("$menuTag closed by Back") { !compose.exists(hasTestTag(menuTag)) }
    }

    private fun journey(mode: String, body: (EvidenceState) -> Unit) {
        val state = EvidenceState()
        compose.setContent { SortEvidenceScreen(state) }
        body(state)
    }
}

/** The same Pictures states in landscape (S24+ 2340x1080). */
@RunWith(AndroidJUnit4::class)
class SortOrderLineLandscapeEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule(landscape = true)).around(compose)

    @Test fun picturesClosedAndOpenInLandscape() {
        val state = EvidenceState()
        compose.setContent { SortEvidenceScreen(state) }
        for (dark in listOf(false, true)) {
            state.dark = dark
            val look = if (dark) "dark" else "light"
            compose.waitForIdle()
            val root = compose.onNode(isRoot()).fetchSemanticsNode().boundsInRoot
            assertTrue("laid out in landscape ($root)", root.width > root.height)
            saveUiEvidence("sort-1797-pictures-landscape-closed-$look.png")
            compose.onNodeWithTag("atlas-photos-sort").performClick()
            compose.awaitThat("the order dropdown open in landscape") {
                compose.exists(hasTestTag("atlas-media-sort-random"))
            }
            compose.waitForIdle()
            saveUiEvidence("sort-1797-pictures-landscape-open-$look.png")
            compose.onNodeWithTag("atlas-media-sort-size").performClick()
            compose.awaitThat("dropdown closed after a choice") {
                !compose.exists(hasTestTag("atlas-photos-sort-menu"))
            }
            compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionEquals(
                "Sort: Size, largest first")
            // Put it back for the next theme.
            state.sort = MediaSort.default
        }
    }
}

internal class EvidenceState {
    var dark by mutableStateOf(false)
    var scale by mutableFloatStateOf(1f)
    var screen by mutableStateOf("pictures")
    var sort by mutableStateOf(MediaSort.default)
    var people by mutableStateOf(PeopleSortChoice(PeopleSortKey.FIRST_APPEARANCE, false))
}

private val EVIDENCE_TONES = listOf(
    Color(0xFF6F8F9A), Color(0xFFB7A48E), Color(0xFF5F7F6E), Color(0xFF8B7F9C),
    Color(0xFFC9B79C), Color(0xFF4F6B7D), Color(0xFF9DAA8C), Color(0xFFA88C7A)
)

@Composable
internal fun SortEvidenceScreen(state: EvidenceState) {
    key(state.scale) {
        EvidenceFontScaledHost(state.scale) {
            AtlasEvidenceHarness(dark = state.dark) {
                if (state.screen == "pictures") Column(Modifier.fillMaxSize()) {
                    AtlasGalleryHeader(
                        title = "Pictures",
                        subtitle = photosHeaderStatus(false, false, 2_431),
                        modifier = Modifier.background(MaterialTheme.colorScheme.background),
                        orderLine = {
                            PhotosOrderLine(state.sort, onSort = { state.sort = it }, onShuffle = {})
                        }
                    )
                    LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(60) { i ->
                            Box(Modifier.fillMaxWidth().aspectRatio(1f)
                                .background(EVIDENCE_TONES[(i * 5 + i / 4) % EVIDENCE_TONES.size]))
                        }
                    }
                } else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PeopleHomeScreen(
                        state = PeopleHomeUiState(profiles = listOf(
                            PeopleProfileUi(1L, "Synthetic Ada", 312, 312,
                                firstAppearanceMs = 100L, mostRecentAppearanceMs = 900L),
                            PeopleProfileUi(2L, "Synthetic Ben", 85, 85,
                                firstAppearanceMs = 200L, mostRecentAppearanceMs = 500L),
                            PeopleProfileUi(3L, "Synthetic Cleo", 41, 41,
                                firstAppearanceMs = 300L, mostRecentAppearanceMs = 700L))),
                        onOpenProfile = {},
                        sortChoice = state.people,
                        onSortChoice = { state.people = it }
                    )
                }
            }
        }
    }
}

/**
 * The dropdown is its own popup window, so the font scale has to come from the
 * Context, as a device setting would (same approach as AlbumsSortSheetJourneyTest).
 */
@Composable
private fun EvidenceFontScaledHost(fontScale: Float, content: @Composable () -> Unit) {
    if (fontScale == 1f) { content(); return }
    val parent = LocalContext.current
    val latest by rememberUpdatedState(content)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            val scaled = ContextThemeWrapper(parent, parent.theme).apply {
                applyOverrideConfiguration(Configuration(parent.resources.configuration).apply {
                    this.fontScale = fontScale
                })
            }
            ComposeView(scaled).apply { setContent { latest() } }
        }
    )
}
