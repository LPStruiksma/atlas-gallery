package nl.atlas.gallery.featurealbums

import android.accessibilityservice.AccessibilityService
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.saveUiEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** #20, SORT-UI #1797: render the actual Albums composable and its order line with invented albums in each app theme. */
@RunWith(AndroidJUnit4::class)
class AlbumsSortLightJourneyTest : AlbumsSortSheetJourneyTest(dark = false)

@RunWith(AndroidJUnit4::class)
class AlbumsSortDarkJourneyTest : AlbumsSortSheetJourneyTest(dark = true)

/**
 * Exactly six choices in the order line's dropdown, each captured at S24+ 1080x2340.
 * All album records are invented; no MediaStore permissions, photos or writes.
 */
abstract class AlbumsSortSheetJourneyTest(private val dark: Boolean) {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(rule)

    private val albums = listOf(
        "Camera", "Screenshots", "Holidays", "Weekend", "Garden",
        "Mountains", "Pets", "Family", "Trips"
    ).mapIndexed { i, name ->
        AlbumSummary("Pictures/Fiction-$i/", name, i + 1, i + 1, 0,
            null, false, (100L - i))
    }
    private val mode = if (dark) "dark" else "light"

    @Test fun everySortClosesReopensRemainsSelectedAndBackDismisses() {
        val callbacks = mutableListOf<AlbumSort>()
        // Another key first, so that every choice below is a change.
        show(callbacks, initial = AlbumSort.CUSTOM)

        for (choice in AlbumSortKey.entries) {
            open()
            AlbumSortKey.entries.forEach { entry ->
                rule.onNodeWithTag(entry.tag()).assertExists()
            }
            rule.onNodeWithTag(choice.tag()).performClick()
            closed()
            rule.runOnIdle { assertEquals(AlbumSort.startingWith(choice), callbacks.last()) }

            open()
            rule.onNodeWithTag(choice.tag()).assertIsSelected()
            AlbumSortKey.entries.filter { it != choice }.forEach { entry ->
                rule.onNodeWithTag(entry.tag()).assertIsNotSelected()
            }
            rule.waitForIdle()
            saveUiEvidence("albums-12-" + choice.name.lowercase() + "-$mode.png")
            back()
            closed()
        }

        // A dismissed dropdown never resets the persistent Custom choice or invokes onSort.
        val before = callbacks.size
        open()
        rule.onNodeWithTag(AlbumSortKey.CUSTOM.tag()).assertIsSelected()
        back()
        closed()
        rule.runOnIdle { assertEquals(before, callbacks.size) }
        assertEquals(AlbumSortKey.entries.map(AlbumSort::startingWith), callbacks)
    }

    /** #2527: a tap on the direction turns the same key around, as on a photo grid; Custom has none. */
    @Test fun theDirectionTurnsAnAlbumOrderAround() {
        val callbacks = mutableListOf<AlbumSort>()
        show(callbacks, initial = AlbumSort.NAME)
        rule.onNodeWithTag("atlas-album-sort-direction").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(AlbumSort.NAME_REVERSED, callbacks.single()) }
        // The words themselves say nothing to TalkBack; the button around them does.
        rule.onNodeWithTag("atlas-album-sort-direction").assertIsDisplayed()
            .assertContentDescriptionEquals("Z to A. Change to A to Z")
        saveUiEvidence("albums-2527-name-reversed-$mode.png")
        rule.onNodeWithTag("atlas-album-sort-direction").performClick()
        rule.runOnIdle { assertEquals(AlbumSort.NAME, callbacks.last()) }
        open()
        rule.onNodeWithTag(AlbumSortKey.CUSTOM.tag()).performClick()
        closed()
        rule.onNodeWithTag("atlas-album-sort-direction").assertDoesNotExist()
    }

    /**
     * #20 brief item 6: at 200% font the labels stay whole on one or two
     * lines, all rows stay inside the sheet and on screen; the render
     * shows the sheet anchored to the bottom above the navigation inset.
     */
    @Test fun twoHundredPercentFontKeepsLabelsWholeAndSheetAnchored() {
        val callbacks = mutableListOf<AlbumSort>()
        show(callbacks, initial = AlbumSort.COUNT, fontScale = 2f)
        open()
        AlbumSortKey.entries.forEach { entry ->
            rule.onNodeWithTag(entry.tag()).assertIsDisplayed()
            val label = rule.onNodeWithTag("atlas-album-sort-label-" + entry.name.lowercase(),
                useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            label.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertTrue("${entry.name} sheet label is laid out at 200% font " +
                "(fontScale=${layout.layoutInput.density.fontScale})",
                layout.layoutInput.density.fontScale >= 1.99f)
            assertTrue("${entry.name} label is one or two lines at 200%",
                layout.lineCount in 1..2)
            assertTrue("${entry.name} label is not clipped at 200%",
                !layout.hasVisualOverflow)
        }
        rule.onNodeWithTag(AlbumSortKey.COUNT.tag()).assertIsSelected()
        // SORT-UI #1797: the dropdown hangs under the order line and keeps
        // all choices inside itself and on screen at 200%.
        // The dropdown is its own window: compare on-screen rectangles.
        fun androidx.compose.ui.semantics.SemanticsNode.onScreen() =
            androidx.compose.ui.geometry.Rect(positionOnScreen,
                androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()))
        val content = rule.onNodeWithTag("atlas-album-sort-menu").fetchSemanticsNode().onScreen()
        val screen = rule.onAllNodes(isRoot()).fetchSemanticsNodes()
            .maxOf { it.onScreen().bottom }
        val lastRow = rule.onNodeWithTag(AlbumSortKey.CUSTOM.tag()).fetchSemanticsNode().onScreen()
        val firstRow = rule.onNodeWithTag(AlbumSortKey.RECENT.tag()).fetchSemanticsNode().onScreen()
        val line = rule.onNodeWithTag("atlas-album-sort").fetchSemanticsNode().onScreen()
        val where = "menu=$content first=$firstRow last=$lastRow line=$line screen=$screen"
        assertTrue("all choices sit inside the dropdown ($where)",
            firstRow.top >= content.top - 1f && lastRow.bottom <= content.bottom + 1f)
        assertTrue("dropdown ends on screen ($where)", content.bottom <= screen + 1f)
        assertTrue("dropdown opens below its line ($where)", content.top >= line.top)
        rule.waitForIdle()
        saveUiEvidence("albums-12-font200-$mode.png")
        back()
        closed()
        rule.runOnIdle { assertTrue("dismiss changes nothing", callbacks.isEmpty()) }
    }

    private fun show(
        callbacks: MutableList<AlbumSort>,
        initial: AlbumSort = AlbumSort.RECENT,
        fontScale: Float = 1f
    ) {
        rule.setContent {
            var sort by remember { mutableStateOf(initial) }
            // ModalBottomSheet opens its own window whose Compose owner reads
            // density from its Context, so a LocalDensity override never reaches
            // the sheet (review 7027780329). Host the screen in a ComposeView whose
            // Context carries the font scale, as a device-level setting would.
            FontScaledHost(fontScale) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            AtlasAlbumsScreen(
                                albums = albums,
                                sort = sort,
                                onSort = { chosen -> callbacks += chosen; sort = chosen },
                                onOpenAlbum = {},
                                mediaFilter = AlbumMediaFilter.ALL,
                                onMediaFilterChange = {},
                                onReorderAlbums = { error("A sort choice cannot reorder albums") },
                                coverIllustration = { album ->
                                    val tones = listOf(
                                        Color(0xFF618D96), Color(0xFFB2A18C),
                                        Color(0xFF5E8374), Color(0xFF7A738F)
                                    )
                                    Box(Modifier.fillMaxSize().background(
                                        tones[album.mediaCount % tones.size]))
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun open() {
        rule.onNodeWithTag("atlas-album-sort").performClick()
        rule.waitUntil(10_000L) {
            rule.onAllNodesWithTag("atlas-album-sort-menu").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun closed() {
        rule.waitUntil(10_000L) {
            rule.onAllNodesWithTag("atlas-album-sort-menu").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun back() {
        assertTrue("Android Back dismisses the Albums sort dropdown",
            InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
                AccessibilityService.GLOBAL_ACTION_BACK))
    }

    private fun AlbumSortKey.tag() = "atlas-album-sort-" + name.lowercase()
}

/**
 * Renders [content] in a nested ComposeView whose Context has [fontScale] in its
 * Configuration. Dialog windows (ModalBottomSheet) created below inherit that
 * Context, so their text scales too. A scale of 1 renders [content] directly.
 */
@Composable
private fun FontScaledHost(fontScale: Float, content: @Composable () -> Unit) {
    if (fontScale == 1f) { content(); return }
    val parent = LocalContext.current
    val latest by rememberUpdatedState(content)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            val scaled = ContextThemeWrapper(parent, parent.theme).apply {
                applyOverrideConfiguration(
                    Configuration(parent.resources.configuration).apply {
                        this.fontScale = fontScale
                    })
            }
            ComposeView(scaled).apply { setContent { latest() } }
        }
    )
}
