package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.BottomSearchEntryActions
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * BRAND-L7 (#660): with recent searches and a keyboard, no row of the bar is
 * cut. The bar gets the height that is left on a 360 x 780 dp phone between
 * the status bar and the slab on a 290 dp keyboard.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AtlasBottomSearchLayoutJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun show(fontScale: Float, roomDp: Int, query: String = "", noMatch: String? = null) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme {
                    val state = androidx.compose.runtime.remember { AtlasBottomSearchState(reopen = true) }
                    BottomSearchEntryActions(state, {}, {}, {})
                    CompositionLocalProvider(LocalAtlasBottomSearch provides state,
                        LocalSearchHistory provides recentPictureSearches(
                            listOf("beach", "birthday", "red bicycle", "long walk to the lighthouse in autumn"))) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.height(120.dp)) {
                                AtlasGalleryHeader(title = "Pictures", actions = {
                                    AtlasSearch(query = query, onQueryChange = {},
                                        historyScope = SearchHistoryScope.PHOTOS, barNoMatchText = noMatch)
                                })
                            }
                            Box(Modifier.heightIn(max = roomDp.dp)) { AtlasBottomSearchPanel(state) }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Drawn whole: the visible part is as tall as the node. */
    private fun assertWhole(tag: String): Rect {
        val node = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().first()
        val seen = node.boundsInRoot
        println("L7 bar layout $tag $seen of ${node.size}")
        assertEquals("$tag is not cut", node.size.height.toFloat(), seen.height, 1f)
        return seen
    }

    @Test fun recentsAndEntriesEachKeepOneWholeLineAt100Percent() {
        show(fontScale = 1f, roomDp = 380)
        val pills = compose.onAllNodesWithTag("atlas-search-recent").fetchSemanticsNodes()
        assertEquals("recents share one line", 1, pills.map { it.positionInRoot.y }.toSet().size)
        assertWhole("atlas-search-recent")
        val entries = listOf("faces", "picture", "details").map { assertWhole("atlas-bottom-search-$it") }
        assertEquals("the entries share one line: $entries", 1, entries.map { it.top }.toSet().size)
        val bar = bounds("atlas-bottom-search")
        for (entry in entries) assertTrue("inside the bar: $entry in $bar", entry.right <= bar.right && entry.left >= bar.left)
        assertTrue("entries above the scope chips", entries.maxOf { it.bottom } <= bounds("atlas-search-scope-screen").top)
        assertWhole("atlas-scoped-search-field")
    }

    @Test fun noRowIsCutAt200Percent() {
        show(fontScale = 2f, roomDp = 326)
        for (tag in listOf("atlas-search-recent", "atlas-bottom-search-faces", "atlas-search-scope-screen",
            "atlas-search-scope-library", "atlas-scoped-search-field")) assertWhole(tag)
    }

    @Test fun theNextStepAfterNoMatchIsWholeAt200Percent() {
        show(fontScale = 2f, roomDp = 326, query = "qqqzzz", noMatch = "No pictures match “qqqzzz”")
        for (tag in listOf("atlas-bottom-search-whole-library", "atlas-search-scope-library",
            "atlas-scoped-search-field")) assertWhole(tag)
    }
}
