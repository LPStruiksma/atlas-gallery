package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.ScopedOwn
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #2364 (FIND-3B2) at Galaxy S24+ size, on the search field, panel, chips and matching the album page
 * uses: typed letters offer a month or a file name of this album, beside its people; the month becomes
 * the date chip, the name goes into the field. Light, dark, 200% text and no match. Invented photos,
 * drawn tiles.
 */
@RunWith(AndroidJUnit4::class)
class ScopedMonthAndNameEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private fun photo(id: Long, date: String, name: String, video: Boolean = false) = MediaRecord(id,
        "content://media/external/${if (video) "video" else "images"}/media/$id", name, ALBUM, 100,
        LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), video)

    private val june2021 = (1L..12L).map {
        val day = "%02d".format(20 - it)
        photo(it, "2021-06-$day", "IMG_202106${day}_10000$it.jpg", video = it == 3L)
    }
    private val june2019 = (21L..28L).map { photo(it, "2019-06-04", "IMG_20190604_1000$it.jpg") }
    private val march2018 = (31L..36L).map { photo(it, "2018-03-1${it - 30}", "Sketch_00$it.jpg") }
    private val album = june2021 + june2019 + march2018
    private val juna = SearchPerson("juna", "Juna Vermeer")
    private val named = ScopedNamedPeople(listOf(juna), { june2021.take(5).mapTo(HashSet()) { it.uri } })

    private val search = ScopedSearchState()
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)

    private fun shown() = compose.runOnIdle {
        scopedMediaMatches(album, album, emptyList(), search.query, facets = search.facets)
    }
    /** [words] instead of what is in the field, with the keyboard up. */
    private fun type(words: String) {
        if (compose.runOnIdle { search.query.isNotEmpty() }) compose.tap(hasTestTag("atlas-search-clear"))
        compose.typeText(FIELD, words, KeyboardAfter.Shown)
    }
    /** The rows scroll above the keyboard, so the last one can lie below their edge. */
    private fun pick(row: SemanticsMatcher) {
        compose.onNode(row).performScrollTo()
        compose.tap(row)
    }
    private fun month(name: String) = hasContentDescription("Date $name, add as filter")
    private fun save(name: String) {
        compose.waitForIdle()
        saveUiEvidence("month-and-name-2364-$name.png")
    }

    @Test fun monthsAndFileNamesOfThisAlbumWhileTyping() {
        compose.setContent {
            val results = remember(search.query, search.facets) {
                scopedMediaMatches(album, album, emptyList(), search.query, facets = search.facets)
            }
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                            // The search as an album's page opens it: in the header, with the page's chip in front.
                            AtlasGalleryHeader(title = "Harbour", actions = {
                                AtlasSearch(query = search.query, onQueryChange = { search.query = it },
                                    chipsActive = search.facets.dateWindow != null,
                                    noMatchText = if (results.isEmpty()) "No pictures match ${search.described}" else null,
                                    onClosed = { search.clear() },
                                    scopeChip = rememberOverviewScopeChip("Harbour", album.first(), Tile),
                                    suggestionsTool = {
                                        OverviewFacetPanel(search, "Harbour", album, emptyList(), named,
                                            ScopedOwn(SearchAlbumLocation("external", ALBUM)), Tile)
                                    })
                            })
                            LazyVerticalGrid(GridCells.Fixed(4), Modifier.padding(top = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(results, key = { it.id }) { Tile(it, Modifier.aspectRatio(1f)) }
                            }
                        }
                    }
                }
            }
        }

        compose.tap(hasTestTag("atlas-search-expand"))
        // A person and two months, the newest first, each with its number of photos here.
        type("jun")
        compose.awaitThat("both Junes") { compose.exists(month("June 2021")) && compose.exists(month("June 2019")) }
        compose.awaitThat("the person above them") {
            compose.exists(hasContentDescription("Person Juna Vermeer, add as filter"))
        }
        compose.awaitThat("its photos and video") { compose.exists(hasText("Date, 11 photos and 1 video")) }
        save("month-rows")
        compose.runOnIdle { dark = true }
        save("month-rows-dark")
        compose.runOnIdle { fontScale = 2f }
        save("month-rows-200")
        compose.runOnIdle { dark = false; fontScale = 1f }

        // The month is a date chip and the field is empty; no second date beside it.
        pick(month("June 2019"))
        compose.awaitThat("the date chip") { compose.exists(hasContentDescription("Date June 2019, remove filter")) }
        assertEquals("", compose.runOnIdle { search.query })
        assertEquals(june2019, shown())
        type("jun")
        compose.waitForIdle()
        compose.onAllNodesWithTag("atlas-scoped-month-suggestion", useUnmergedTree = true).assertCountEquals(0)
        compose.hideKeyboard()
        save("date-chip")
        pick(hasContentDescription("Date June 2019, remove filter"))

        // The beginning of a file name goes into the field, and is not offered for itself.
        type("IMG_2019")
        val name = hasContentDescription("File name IMG_20190604, search for this")
        compose.awaitThat("the file name") { compose.exists(name) }
        save("name-row")
        pick(name)
        compose.awaitThat("the name in the field") { compose.runOnIdle { search.query } == "IMG_20190604" }
        assertEquals(june2019, shown())
        compose.awaitThat("the row is gone") { !compose.exists(name) }

        // Nothing of this album: no row, and the sentence.
        type("zzz")
        compose.awaitThat("nothing matches") { compose.exists(hasText("No pictures match “zzz”")) }
        compose.onAllNodesWithTag("atlas-scoped-month-suggestion", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag("atlas-scoped-name-suggestion", useUnmergedTree = true).assertCountEquals(0)
        save("no-match")
    }

    private companion object {
        const val ALBUM = "Pictures/Harbour/"
        val FIELD = hasTestTag("atlas-scoped-search-field")

        /** An invented picture: a sky and a ground in its own hue. Never a real photo. */
        val Tile: @androidx.compose.runtime.Composable (MediaRecord, Modifier) -> Unit = { photo, modifier ->
            val hue = photo.id * 47f % 360f
            Box(modifier.background(Brush.verticalGradient(0f to Color.hsv(hue, 0.18f, 0.93f),
                0.55f to Color.hsv(hue, 0.35f, 0.78f), 0.56f to Color.hsv((hue + 140f) % 360f, 0.35f, 0.5f),
                1f to Color.hsv((hue + 140f) % 360f, 0.45f, 0.35f))).testTag("photo-${photo.id}"))
        }
    }
}
