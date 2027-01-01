package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * STORY-2 (#2532) in the real MainActivity, with the app's own People store and host: stories about
 * two people, everybody together, somebody new and birthdays. Invented people; no model runs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PeopleStoriesInTheAppJvmTest : PersonYearsDriver(pictures(), { id -> facesOn(id) }) {

    @Test fun storiesHasTheStoriesAboutPeopleAndWhoIsHiddenTakesTheirsAlong() {
        openPeople(NAMES)
        // Her birthday is today, and she was on a photo on that day in earlier years.
        people.host.setPersonBirthDate(mila, today.minusYears(30))
        openStories()
        waitFor("the pair") { found("Mila and Daan") }
        waitFor("everybody") { found("Together") }
        waitFor("somebody new") { found("Noor’s first photos") }
        waitFor("the birthdays") { found("Mila’s birthdays") }
        assertFalse("they were never on one photo", found("Mila and Noor"))
        people.edit(PeopleReviewAction.SetPersonHidden(people.review().names.entries.single { it.value == "Daan" }.key, true))
        waitFor("no story with Daan") { !exists(titled("Mila and Daan")) && !exists(titled("Together")) }
        assertFalse(found("Mila and Daan") || found("Together"))
        waitFor("the others stay") { found("Noor’s first photos") }
    }

    @Test fun aStoryAboutTwoPeopleStaysOpenWhenThePhoneTurnsAndClosesWhenOneIsIgnored() {
        openPeople(NAMES)
        openStories()
        waitFor("the pair") { found("Mila and Daan") }
        click("atlas-story-pair")
        waitFor("the player") { playing("Mila and Daan") }
        turnThePhone()
        waitFor("the same story") { playing("Mila and Daan") }
        people.ignore(people.review().names.entries.single { it.value == "Daan" }.key)
        waitFor("the overview without it") { !playing("Mila and Daan") && !exists(titled("Mila and Daan")) }
        assertEquals("the people are still there", 5, people.review().names.size)
    }

    /** A face that was taken off somebody is in no story about them, also before everything was read again. */
    @Test fun aRejectedFaceIsGoneWhenStoriesOpensAgain() {
        openPeople(NAMES)
        openStories()
        waitFor("somebody new") { found("Noor’s first photos") }
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
        val before = people.home().generation
        people.takeOut(0)
        assertTrue("People moved on", people.home().generation != before)
        settle()
        people.hold()
        compose.runOnUiThread { vm.editNav { it.copy(tab = 1, storiesOpen = true, collectionsLandingOpen = false) } }
        waitFor("Stories asks People") { people.reached }
        assertFalse("nothing of before", found("Noor’s first photos") || found("Mila and Daan"))
        people.follow()
        waitFor("the new one") { found("Noor’s first photos") }
    }

    private fun openStories() {
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
        compose.runOnUiThread { vm.editNav { it.copy(tab = 1, storiesOpen = true, collectionsLandingOpen = false) } }
    }

    private fun titled(title: String) = hasText(title)
    private fun playing(title: String) = exists("atlas-story-pause") && exists(SemanticsMatcher("$title is playing") {
        title in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString() ||
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { word -> title in word.text }
    })

    /** Further down on the page, and further on in a row, counts too: only what is near the screen is built. */
    private fun found(title: String): Boolean {
        for (at in 0..6) {
            if (runCatching { compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(at) }.isFailure) break
            settle()
            if (exists(titled(title))) return true
            for (row in nodes(SemanticsMatcher("a row") { it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-stories-row-") })) {
                val list = row.children.firstOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null } ?: continue
                for (tile in 1..8) {
                    if (runCatching { compose.runOnUiThread { check(list.config[SemanticsActions.ScrollToIndex].action!!(tile)) } }.isFailure) break
                    settle()
                    if (exists(titled(title))) return true
                }
            }
        }
        return false
    }

    private companion object {
        val today: LocalDate = LocalDate.now()
        /** Mila, Daan, Sam, Lotte and Noor, by how many photos each of them is on. */
        val NAMES = mapOf(26 to "Mila", 18 to "Daan", 8 to "Sam", 6 to "Lotte", 5 to "Noor")

        fun at(id: Long, date: LocalDate) = ChangingPicture(id, "IMG_2532_$id.png", "Pictures/ATLAS-People/",
            date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + id * 1_000)

        /**
         * 1 to 6: all four, one day a year. 7 and 8: Mila, Daan and Sam. 9 to 18: Mila and Daan.
         * 19 to 26: Mila on her birthday in four years. 27 to 31: Noor, the last weeks.
         */
        fun pictures(): List<ChangingPicture> =
            (1L..6L).map { at(it, today.minusYears(it).minusDays(60)) } +
                (7L..18L).map { at(it, today.minusYears((it - 5) / 2).minusDays(100 + it * 3)) } +
                (19L..26L).map { at(it, today.minusYears((it - 17) / 2)) } +
                (27L..31L).map { at(it, today.minusDays((32 - it) * 6)) }

        fun facesOn(id: Long): List<FakeFace> = when (id) {
            in 1L..6L -> listOf(0, 1, 2, 3)
            in 7L..8L -> listOf(0, 1, 2)
            in 9L..18L -> listOf(0, 1)
            in 19L..26L -> listOf(0)
            else -> listOf(4)
        }.mapIndexed { at, who -> FakeFace(who, IndexedFaceBox(0.24f * at + 0.01f, 0.2f, 0.24f * at + 0.22f, 0.5f)) }
    }
}
