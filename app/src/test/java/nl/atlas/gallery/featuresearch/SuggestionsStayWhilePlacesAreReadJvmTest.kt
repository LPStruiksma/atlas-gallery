package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.util.concurrent.atomic.AtomicReference
import nl.atlas.gallery.DrainMainLooperRule
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.SearchPagesShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #2553: Atlas reads where the photos are from while somebody is already searching, and says so every few
 * seconds. The offered albums and people used to go away for a moment each time, also under a finger.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SuggestionsStayWhilePlacesAreReadJvmTest {
    @get:Rule(order = -1) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()
    private val page: List<MediaRecord> = SearchPagesShell().hills
    private val people = SearchPeople(listOf(SearchPerson("ada", "Ada")))
    private val samePeople = Any()
    private fun reading(read: Int) = people.with(SearchPlaces.unknown(PlacesKnown.Reading(read, 100))).let {
        ScopedNamedPeople(it.named, { emptySet() }, groups = it, who = samePeople)
    }
    private var named by mutableStateOf(reading(0))
    /** What was on offer in every composition, one after the other. */
    private val offered = ArrayList<List<String>>()
    private val last = AtomicReference<List<String>>(emptyList())

    private fun show() {
        compose.setContent {
            val rows by rememberScopedFacetSuggestions(page, emptyList(), LocalSearchFacets(), "hills", named)
            val titles = rows.map { it.source.title }
            SideEffect { offered.add(titles); last.set(titles) }
        }
        compose.waitUntil("the album is offered", 10_000) { last.get().isNotEmpty() }
    }

    @Test fun placesComingInTakeNothingAway() {
        show()
        val before = last.get()
        offered.clear()
        repeat(5) { compose.runOnIdle { named = reading(it + 1) }; compose.waitForIdle() }
        assertTrue("it was composed again", offered.isNotEmpty())
        assertEquals("the same rows all the time", setOf(before), offered.toSet())
    }

    @Test fun otherPeopleStillTakeTheRowsAway() {
        show()
        offered.clear()
        compose.runOnIdle { named = ScopedNamedPeople(listOf(SearchPerson("bo", "Bo")), { emptySet() }) }
        compose.waitForIdle()
        assertTrue("$offered", emptyList<String>() in offered)
    }
}
