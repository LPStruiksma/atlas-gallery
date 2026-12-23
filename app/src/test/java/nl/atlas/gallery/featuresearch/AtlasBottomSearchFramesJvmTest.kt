package nl.atlas.gallery.featuresearch

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import nl.atlas.gallery.BottomSearchEntryActions
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasPageColor
import nl.atlas.gallery.featuredesign.atlasSearchBarLift
import nl.atlas.gallery.jvmScreenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * BRAND-L7 (#660): the bar's states as JVM frames, light and dark, over plain
 * colour tiles: the real header search, slab and bar with a stand-in keyboard
 * (a grey block and its window inset). Record only; the device journeys prove
 * focus, the keyboard and Back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AtlasBottomSearchFramesJvmTest {
    private val keyboardDp = 290
    private val navigationDp = 24
    private var lastIme = 0

    private fun frame(
        name: String, open: Boolean = true, query: String = "", noMatch: String? = null, tiles: Int = 24,
        keyboard: Boolean = false, fontScale: Float = 1f, recents: List<String> = emptyList()
    ) {
        val pair = jvmScreenshot(name) {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                Screen(open, query, noMatch, tiles, keyboard, recents)
            }
        }
        for (file in listOf(pair.light, pair.dark)) assertTrue("${file.name} written", file.length() > 0)
        // A frame that never got its keyboard would show a bar that looks wrong for no reason.
        assertEquals("the stand-in keyboard reached Compose", keyboard, lastIme > 0)
    }

    @Composable
    private fun Screen(
        open: Boolean, query: String, noMatch: String?, tiles: Int, keyboard: Boolean, recents: List<String>
    ) {
        val view = LocalView.current
        val density = LocalDensity.current
        LaunchedEffect(view) {
            // The scaffold composes while it is measured: only then does Compose listen for insets.
            repeat(2) { withFrameNanos { } }
            fun px(dp: Int) = with(density) { dp.dp.roundToPx() }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px(24), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, px(navigationDp)))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (keyboard) px(keyboardDp) else 0))
                .setVisible(WindowInsetsCompat.Type.ime(), keyboard)
                .build()
            for (target in listOf(view, view.parent as? View)) {
                if (target != null) ViewCompat.dispatchApplyWindowInsets(target, insets)
            }
        }
        val seenIme = WindowInsets.ime.getBottom(density)
        SideEffect { lastIme = seenIme }
        // Reopened as after a rotation: no focus, so the frame holds still.
        val state = remember { AtlasBottomSearchState(reopen = open) }
        BottomSearchEntryActions(state, {}, {}, {})
        val history = recentPictureSearches(recents)
        CompositionLocalProvider(LocalAtlasBottomSearch provides state, LocalSearchHistory provides history) {
            Box(Modifier.fillMaxSize()) {
                Scaffold(containerColor = AtlasPageColor, bottomBar = {
                    AtlasGalleryNavigation(
                        selected = AtlasDestination.PHOTOS, onSelect = {},
                        searchOpen = state.open, searchBar = { AtlasBottomSearchPanel(state) })
                }) { insets ->
                    Column(Modifier.padding(top = insets.calculateTopPadding())) {
                        AtlasGalleryHeader(title = "Pictures", headline = AtlasHeadline.Page, actions = {
                            AtlasSearch(query = query, onQueryChange = {},
                                historyScope = SearchHistoryScope.PHOTOS, barNoMatchText = noMatch)
                        })
                        Tiles(tiles)
                    }
                }
                if (keyboard) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(keyboardDp.dp)
                    .background(Color(0xFF7A7D86)), contentAlignment = Alignment.Center) { Text("keyboard") }
            }
        }
    }

    @Composable
    private fun Tiles(count: Int) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (row in 0 until (count + 3) / 4) key(row) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (cell in 0 until 4) Box(Modifier.weight(1f).aspectRatio(1f).background(
                    if (row * 4 + cell >= count) Color.Transparent
                    else Color.hsv((row * 4 + cell) * 47f % 360f, 0.35f, 0.75f)))
            }
        }
    }

    @Test fun collapsedSlab() = frame("l7-660-jvm-collapsed", open = false)

    @Test fun openWithKeyboard() = frame("l7-660-jvm-keyboard", keyboard = true,
        recents = listOf("beach", "birthday", "red bicycle"))

    @Test fun results() = frame("l7-660-jvm-results", query = "beach", tiles = 7)

    @Test fun noResults() = frame("l7-660-jvm-no-results", query = "qqqzzz",
        noMatch = "No pictures match “qqqzzz”", tiles = 0, keyboard = true)

    @Test fun keyboardAt200PercentFont() = frame("l7-660-jvm-keyboard-font200", keyboard = true, fontScale = 2f,
        recents = listOf("beach", "birthday", "red bicycle"))

    @Test fun noResultsAt200PercentFont() = frame("l7-660-jvm-no-results-font200", query = "qqqzzz",
        noMatch = "No pictures match “qqqzzz”", tiles = 0, keyboard = true, fontScale = 2f)

    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-420dpi")
    @Test fun landscapeKeepsTheBarOnTheKeyboard() = frame("l7-660-jvm-landscape", query = "beach", tiles = 4,
        keyboard = true)

    @Test fun theLiftPutsTheSlabOrTheBarOnTheKeyboard() {
        // Tall window: the slab's own bottom margin ends at the keyboard's top.
        assertEquals(800 - 60, atlasSearchBarLift(imeHeight = 800, navigationHeight = 60, slabHeight = 260, slabRides = true))
        // Short window: the bar's bottom does; the slab waits behind the keyboard.
        assertEquals(800 - 260, atlasSearchBarLift(imeHeight = 800, navigationHeight = 60, slabHeight = 260, slabRides = false))
        // No keyboard, or only its first pixels under the navigation bar: nothing moves.
        assertEquals(0, atlasSearchBarLift(0, 60, 260, slabRides = true))
        assertEquals(0, atlasSearchBarLift(40, 60, 260, slabRides = true))
        assertEquals(0, atlasSearchBarLift(200, 60, 260, slabRides = false))
    }
}

/** Recent Pictures searches, newest first, in memory only. */
@Composable
internal fun recentPictureSearches(texts: List<String>): SearchHistoryController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember {
        var kept = SearchHistoryState()
        for (text in texts.asReversed()) kept = kept.remember(SearchHistoryScope.PHOTOS, SearchHistoryEntry(text))
        SearchHistoryController(searchHistoryStoreFor(context), mutableStateOf(kept), scope,
            SnackbarHostState()) { emptySet() }
    }
}
