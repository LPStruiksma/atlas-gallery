package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import nl.atlas.gallery.featuresearch.parseSearchDatePhrase
import nl.atlas.gallery.featuresearch.withPeopleMode
import nl.atlas.gallery.featuresearch.scopedFacetSuggestions
import nl.atlas.gallery.featuresearch.withSuggestion
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-COMBO (#1757): JVM renders (1080 x 2340, light/dark, 100%/200% text) of the
 * in-screen facet panel only (chips + suggestion rows); the full header and
 * keyboard journey is the emulator evidence. Synthetic names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ScopedFacetPanelJvmScreenshotTest {
    private fun photo(id: Long, folder: String) =
        MediaRecord(id, "content://media/external/images/media/$id", "p$id.jpg", folder, 1, 1, false)

    private val screen = listOf(photo(1, "Pictures/Holiday 2024/"), photo(2, "Pictures/Holiday in the mountains with a very long album name/"),
        photo(3, "Pictures/Birthday/"))
    private val people = listOf(PersonEntry(7L, "Mila de Vries", setOf(screen[0].absolutePath)),
        PersonEntry(8L, "Daan Hoekstra", setOf(screen[2].absolutePath)))

    @Test fun render() {
        val shots = mutableListOf<JvmScreenshotPair>()
        for (scale in listOf(1f, 2f)) {
            val pct = (scale * 100).toInt()
            val none = LocalSearchFacets()
            val sug = scopedFacetSuggestions(screen, people, none, "ho")
            val chosen = none.withSuggestion(sug.first { it.source.albumRelativePath == "Pictures/Holiday 2024/" }.source)
                .withSuggestion(scopedFacetSuggestions(screen, people, none, "mila").single().source)
            val states = mapOf(
                "suggestions" to Pair(none, sug),
                "chips-and-suggestion" to Pair(chosen, scopedFacetSuggestions(screen, people, chosen, "dan")),
                "chips-only" to Pair(chosen, emptyList()))
            // FIND-COMBO-2 (#1919): Date row for typed words; date chip + Together/Either switch.
            val dated = chosen.withSuggestion(scopedFacetSuggestions(screen, people, none, "daan").single().source)
                .copy(dateWindow = parseSearchDatePhrase("zomer 2023", 1_765_000_000_000L)!!.window)
            listOf(
                Triple("find-combo-1919-date-row-$pct", none, "Holiday zomer 2023"),
                Triple("find-combo-1919-together-$pct", dated, ""),
                Triple("find-combo-1919-either-$pct", dated.withPeopleMode(SearchPeopleMode.EITHER), "")
            ).forEach { (name, f, typed) ->
                shots += jvmScreenshot(name) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Box(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
                            ScopedFacetPanel(f, people, emptyList(), onFacetsChange = {}, onPick = {},
                                typed = typed, nowMillis = 1_765_000_000_000L)
                        }
                    }
                }
            }
            states.forEach { (name, st) ->
                shots += jvmScreenshot("find-combo-1757-$name-$pct") {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Box(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
                            ScopedFacetPanel(st.first, people, st.second, onFacetsChange = {}, onPick = {})
                        }
                    }
                }
            }
        }
        shots.forEach { assertTrue(it.light.exists() && it.dark.exists()) }
    }
}
