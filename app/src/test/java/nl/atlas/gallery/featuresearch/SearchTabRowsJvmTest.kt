package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.DrainMainLooperRule
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #182 (FIND-3): the rows of the Search tab while typing, on its own controls. Invented photos and people. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchTabRowsJvmTest {
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()

    private fun photo(id: Long, date: String, name: String) = MediaRecord(id,
        "content://media/external/images/media/$id", name, "Pictures/June walk/", 1L,
        LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), false)
    private val library = (1L..4L).map { photo(it, "2021-06-0$it", "IMG_2021060${it}_100000.jpg") } +
        (5L..7L).map { photo(it, "2019-06-04", "June_2019_$it.jpg") } + photo(8, "2018-06-01", "Hill.jpg")
    private val juna = SearchPerson("juna", "Juna Vermeer")
    private val album = SearchSuggestionSource(SearchSuggestionKind.ALBUM, "June walk",
        albumRelativePath = "Pictures/June walk/", albumVolume = "external")

    private var filters by mutableStateOf(LocalSearchFacets())
    private var photos by mutableStateOf(library)
    private var access by mutableStateOf<String?>("one")
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var recents by mutableStateOf(listOf(SearchHistoryEntry("june rain"),
        SearchHistoryEntry("beach", listOf("juna")), SearchHistoryEntry("jungle"), SearchHistoryEntry("red bicycle")))
    private val submitted = ArrayList<SearchHistoryEntry>()

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    LocalSearchControls(filters = filters, people = emptyList(), history = EphemeralSearchHistory(),
                        onlyTheseFacesAvailable = false, onFiltersChange = { filters = it }, onSubmittedQuery = {},
                        onSubmittedSearch = { submitted += it }, onClearHistory = {},
                        suggestionSources = if (filters.text.isBlank()) emptyList() else listOf(album),
                        currentPermissionEpoch = access, namedPeople = listOf(juna), recentSearches = recents,
                        personAvatar = { Box(Modifier.fillMaxSize().background(Color(0xFF7FA38C))) },
                        photos = photos, modifier = Modifier.verticalScroll(rememberScrollState()))
                }
            }
        }
    }
    private fun type(words: String) = compose.runOnIdle { filters = filters.copy(text = words) }

    /** Every offered row and chip from the top down, as TalkBack reads it; a person and an album by their words. */
    private fun rows(): List<String> = compose.onAllNodes(hasTestTag("atlas-search-recent-row") or
        hasTestTag("atlas-search-person-suggestion") or hasTestTag("atlas-search-suggestion") or
        hasTestTag("atlas-search-month-row") or hasTestTag("atlas-search-name-row")
    ).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.single()
            ?: node.config[SemanticsProperties.Text].first().text
    }
    private fun awaitRows(vararg expected: String) = try {
        compose.waitUntil("rows", 10_000L) { rows() == expected.toList() }
    } catch (timeout: Throwable) {
        throw AssertionError("rows ${rows()}, not ${expected.toList()}; on screen:\n" +
            compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE), timeout)
    }
    private fun recent(label: String) = "Recent search $label, search again"
    private fun month(label: String) = "Date $label, add as filter"
    private fun tap(description: String) =
        compose.onNode(hasContentDescription(description)).performScrollTo().performClick()

    @Test fun theRowsStandInOneOrder() {
        show()
        awaitRows()
        type("jun")
        awaitRows(recent("june rain"), recent("Juna Vermeer beach"), "Juna Vermeer", "June walk",
            month("June 2021"), month("June 2019"), "File name June_2019, search for this")
        listOf(recent("june rain"), month("June 2021"), "File name June_2019, search for this").forEach {
            compose.onNode(hasContentDescription(it)).assertHeightIsAtLeast(48.dp)
        }
        assertEquals("Date, 4 photos", compose.onNode(hasContentDescription(month("June 2021")))
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        // Nothing of all that begins like this.
        type("zzz")
        awaitRows()
    }

    /** #2553: what an earlier search was narrowed to can be a place too. */
    @Test fun anEarlierSearchComesBackWithItsPlace() {
        val paris = "place:2988507:Paris"
        recents = listOf(SearchHistoryEntry("beach", placeIds = listOf(paris)), SearchHistoryEntry("parrot"))
        show()
        type("par")
        awaitRows(recent("Paris beach"), recent("parrot"))
        tap(recent("Paris beach"))
        compose.waitForIdle()
        assertEquals("beach", filters.text)
        assertEquals(setOf(paris), filters.placeIds)
        // With a place picked an earlier search would take it away.
        type("par")
        awaitRows()
    }

    @Test fun anEarlierSearchComesBackWithItsPeople() {
        show()
        type("bea")
        awaitRows(recent("Juna Vermeer beach"))
        tap(recent("Juna Vermeer beach"))
        compose.waitForIdle()
        assertEquals("beach", filters.text)
        assertEquals(setOf("juna"), filters.nativePersonKeys)
        assertEquals(listOf(SearchHistoryEntry("beach", listOf("juna"))), submitted)
        // With her picked an earlier search would take her away.
        type("jun")
        awaitRows("June walk", month("June 2021"), month("June 2019"), "File name June_2019, search for this")
        assertEquals("the library's number would promise too much beside a person", "Date",
            compose.onNode(hasContentDescription(month("June 2021"))).fetchSemanticsNode()
                .config[SemanticsProperties.StateDescription])
    }

    @Test fun aMonthBecomesTheDateAndAFileNameTheWords() {
        show()
        type("jun")
        compose.waitUntil(10_000L) { month("June 2019") in rows() }
        tap(month("June 2019"))
        compose.waitForIdle()
        assertEquals("", filters.text)
        assertEquals("June 2019", describeSearchDateWindow(checkNotNull(filters.dateWindow)))
        // The photos of the month come right under it: the earlier searches are back once the date is gone.
        compose.onNode(hasTestTag("atlas-search-recents")).assertDoesNotExist()
        val chosen = filters
        compose.runOnIdle { filters = filters.clearDateFilter() }
        compose.onNode(hasTestTag("atlas-search-recents")).assertExists()
        compose.runOnIdle { filters = chosen }
        // One date at a time.
        type("jun")
        compose.waitUntil(10_000L) { "File name June_2019, search for this" in rows() }
        assertTrue(rows().none { it.startsWith("Date ") })
        compose.runOnIdle { filters = LocalSearchFacets(text = "june_") }
        // The rows of "jun" have this one too, lower down: a tap while they go away would miss it.
        awaitRows("File name June_2019, search for this")
        tap("File name June_2019, search for this")
        compose.waitForIdle()
        assertEquals("June_2019", filters.text)
        compose.waitUntil(10_000L) { rows().none { it.startsWith("File name") } }
    }

    /** The Date suggestion says "June 2019" already, and what the tab may not show is offered by nobody. */
    @Test fun noMonthTwiceAndNothingFromAnotherAccess() {
        recents = emptyList()
        show()
        type("june 2019")
        compose.waitUntil(10_000L) { compose.onAllNodes(hasTestTag("atlas-search-date-suggestion")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        assertTrue(rows().toString(), month("June 2019") !in rows())
        type("jun")
        compose.waitUntil(10_000L) { month("June 2021") in rows() }
        // Another library under the same access: its own months.
        compose.runOnIdle { photos = library.filter { it.takenAtMillis < library[4].takenAtMillis } }
        compose.waitUntil(10_000L) { month("June 2018") in rows() && month("June 2021") !in rows() }
        compose.runOnIdle { access = null }
        compose.waitForIdle()
        assertTrue(rows().toString(), rows().none { it.startsWith("Date ") || it.startsWith("File name") })
    }

    private fun save(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "search-tab-rows-182-$name.png")
        file.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.length() > 0)
    }

    @Test fun frames() {
        show()
        type("jun")
        compose.waitUntil(10_000L) { rows().size == 7 }
        save("rows")
        compose.runOnIdle { dark = true }
        save("rows-dark")
        compose.runOnIdle { fontScale = 2f }
        save("rows-dark-200")
        compose.runOnIdle { dark = false; fontScale = 1f }
        type("IMG_2021")
        compose.waitUntil(10_000L) { rows().any { it.startsWith("File name") } }
        save("file-name")
    }
}
