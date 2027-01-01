package nl.atlas.gallery

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** TABLE-1 (#2413) in the real MainActivity: five people over eight years, with one empty place. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class TableYearsInTheAppJvmTest : TableYearsDriver(FAMILY) {

    @Test fun everybodyKeepsOneColumnAndBackFindsTheSamePlace() {
        openStories()
        frame("table-years-stories")
        assertTrue("the plain date", "Around 25 December" in text(CARD))
        openTable()
        assertTrue(text("atlas-table").contains("Around 25 December"))
        assertTrue(text("atlas-table").contains("2016 to 2025, eight years"))
        // The most years first, then the name; Rosa came in five of them.
        assertEquals(listOf("Ada", "Mei", "Piet", "Ben", "Rosa"), names())
        assertEquals("nothing where Ben was not", 0, nodes(hasTestTag("atlas-table-2018-3")).size)
        val first = node("atlas-table-2016-0")
        assertEquals("Ada, 2016", said(first))
        assertEquals(Role.Button, first.config.getOrNull(SemanticsProperties.Role))
        assertTrue("48 dp", first.size.height >= 48 * compose.density.density)
        frame("table-years-eight")

        // Both ways: the names and the years stay in sight.
        val years = at("atlas-table-years")
        scroll("atlas-table-names", x = 5_000f)
        scroll("atlas-table-years", y = 130f)
        assertEquals(years, at("atlas-table-years"))
        assertTrue("the last person is in sight", exists("atlas-table-2021-4"))
        frame("table-years-scrolled")
        val before = cells() to at("atlas-table-2021-4")
        click("atlas-table-2021-4")
        waitFor("the photo") { exists("atlas-viewer") }
        waitFor("Rosa's photo of 2021") {
            exists(hasContentDescription("IMG_2413_${photo(2021, 4)}.png", substring = true))
        }
        systemBack()
        waitFor("the page again") { !exists("atlas-viewer") && exists("atlas-table-names") }
        assertEquals(before, cells() to at("atlas-table-2021-4"))

        turnThePhone()
        waitFor("the page after a turn") { exists("atlas-table-2021-4") }
        assertEquals("the same place", before, cells() to at("atlas-table-2021-4"))
        systemBack()
        waitFor("Stories") { exists(CARD) && !exists("atlas-table") }
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
    }

    @Test fun everyLook() {
        openStories()
        openTable()
        for ((name, night, font) in listOf(Triple("dark", true, 1f), Triple("font200", false, 2f))) {
            look(night, font)
            frame("table-years-eight-$name")
        }
        look(landscape = true)
        assertTrue("a year is in sight", cells().isNotEmpty())
        frame("table-years-eight-landscape")
    }

    /** Another app hid or deleted photos: their places are empty at once, and nobody moves. */
    @Test fun whatIsHiddenWhileThePageIsOpenIsGoneAtOnce() {
        openStories()
        openTable()
        val order = names()
        val mei = at("atlas-table-2017-1")
        libraryIs(library.pictures.filterNot { it.id == photo(2016, 2) })
        waitFor("Mei is gone from 2016") { !exists("atlas-table-2016-1") }
        assertEquals(order, names())
        assertEquals("nobody moves", mei, at("atlas-table-2017-1"))
        frame("table-years-empty-place")
        // Two years are left: the page stays until it is closed, and the card is gone.
        libraryIs(library.pictures.filter { it.id >= 20_240L })
        waitFor("only the last years") { cells().isNotEmpty() && cells().all { "2024" in it || "2025" in it } }
        assertEquals(order, names())
        systemBack()
        waitFor("Stories without the gathering") { exists("atlas-stories-back") && !exists("atlas-table") }
        assertFalse(exists(CARD))
        assertEquals("found=0", TableYearsCounts.line(TableYearsCounts.last).substringBefore(' '))
    }

    /** A photo that cannot be read has a small mark on its tile, and still opens. */
    @Test fun aPhotoThatCannotBeReadHasAMark() {
        openStories()
        library.pictures = library.pictures.map { if (it.id == photo(2016, 2)) it.copy(readable = false) else it }
        openTable()
        waitFor("the mark") { nodes(hasTestTag("atlas-table-unreadable")).size == 1 }
        assertEquals("Mei, 2016", said(node("atlas-table-2016-1")))
        frame("table-years-unreadable")
    }

    @Test fun withNothingLeftThePageCloses() {
        openStories()
        openTable()
        libraryIs(library.pictures.filter { it.id >= 100_000L })
        waitFor("Stories") { exists("atlas-stories-back") && !exists("atlas-table") }
        assertFalse(exists(CARD))
    }

    /** Somebody who is ignored is not in it any more, neither on the open page nor on the next one. */
    @Test fun somebodyIgnoredLeavesThePage() {
        openStories()
        openTable()
        people.ignore(key("Rosa"))
        waitFor("four people") { names() == listOf("Ada", "Mei", "Piet", "Ben") }
        systemBack()
        openTable()
        assertEquals(listOf("Ada", "Mei", "Piet", "Ben"), names())
    }

    /** From a search in Stories the page comes without the search bar over it. */
    @Test fun aSearchInStoriesFindsIt() {
        openStories()
        click("atlas-nav-search")
        waitFor("the bar") { exists("atlas-scoped-search-field") }
        type("atlas-scoped-search-field", "around")
        waitFor("one story") { exists(CARD) }
        openTable()
        assertFalse("the bar is away", exists("atlas-scoped-search-field"))
        assertFalse(exists(hasText("No stories match “around”")))
        systemBack()
        waitFor("Stories") { exists(CARD) }
    }

    private companion object {
        /** Ben is not there in 2018; Rosa from 2019 on. */
        val FAMILY = EIGHT.associateWith { year ->
            listOfNotNull(0, 1.takeIf { year != 2018 }, 2, 3, 4.takeIf { year >= 2019 })
        }
    }
}

/** The least that is a gathering: three years, three people. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class TableYearsThreeInTheAppJvmTest : TableYearsDriver(
    listOf(2016, 2017, 2018).associateWith { listOf(0, 1, 2) }) {
    @Test fun threeYears() {
        openStories()
        assertEquals("not a word more", "found=1", TableYearsCounts.line(TableYearsCounts.last).substringBefore(' '))
        openTable()
        assertTrue(text("atlas-table").contains("2016 to 2018, three years"))
        assertEquals(9, cells().size)
        frame("table-years-three")
    }

    /** Leaving Stories closes nothing it cannot find again, and somebody taken out of People ends the gathering. */
    @Test fun withoutTheThirdPersonThereIsNone() {
        openStories()
        people.ignore(key("Mei"))
        waitFor("no gathering") { !exists(CARD) }
        assertTrue("Stories looks as it did", exists("atlas-stories-back"))
    }
}
