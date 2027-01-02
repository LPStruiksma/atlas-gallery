package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import nl.atlas.gallery.featurepeople.groups.PersonGroups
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
 * GROUPS-1C (#2519) in the real MainActivity: a first name, a role or an association in a search is
 * everybody it stands for. Invented people: Lotte de Vries is on photos 1 to 6, Lotte Bakker on 6 to
 * 10, Nora on 11 to 14, Daan on 15 to 17 and nobody on the rest. Even photos are a beach, odd ones a
 * forest; the newest has the highest number.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class GroupSearchInTheAppJvmTest : PersonYearsDriver(PICTURES, ::faces) {
    private fun openWithPeople() = openPeople(mapOf(6 to "Lotte de Vries", 5 to "Lotte Bakker", 4 to "Nora", 3 to "Daan"))

    private fun give(name: String, groups: PersonGroups) {
        val person = people.review().names.entries.single { it.value == name }.key
        val opened = people.groupsFile().read().members[person.value] ?: PersonGroups()
        people.host.setPersonGroups(person, opened, groups)
        assertEquals(groups, people.groupsFile().read().members[person.value] ?: PersonGroups())
    }

    private fun aFamily() {
        give("Nora", PersonGroups("Mother", setOf("Family")))
        give("Daan", PersonGroups("Brother", setOf("Family")))
        give("Lotte de Vries", PersonGroups("Friend", setOf("University")))
    }

    private fun openSearch() {
        click("atlas-nav-search")
        waitFor("the search bar") { exists("atlas-search-scope-library") }
        click("atlas-search-scope-library")
        waitFor("the Search tab") { exists(FIELD) }
        settle()
    }

    private fun search(words: String) {
        compose.onNodeWithTag(FIELD).performTextClearance()
        type(FIELD, words)
        compose.onNodeWithTag(FIELD).performImeAction()
        settle()
    }

    private fun shown(): List<Int> = nodes(SemanticsMatcher("a photo") {
        TILE.matches(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
    }).sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { TILE.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toInt() }

    /** Exactly these from the top; the last ones may be below the screen. */
    private fun awaitPhotos(what: String, expected: List<Int>) =
        waitFor(what, { "expected $expected, shown ${shown()}" }) {
            shown().let { it.size >= minOf(4, expected.size) && it == expected.take(it.size) }
        }

    private fun field(tag: String = FIELD) = node(tag).config.getOrNull(SemanticsProperties.EditableText)?.text

    @Test fun aFirstNameIsEverybodyCalledSoUntilOneIsChosen() {
        openWithPeople()
        openSearch()
        type(FIELD, "lotte")
        waitFor("everyone is offered") { exists(OFFER) }
        assertEquals("Everyone called Lotte Lotte Bakker and Lotte de Vries", text(OFFER))
        search("Lotte in the forest")
        waitFor("the chip") { exists(CHIP) }
        assertEquals("Lotte (2)", text(CHIP))
        assertFalse("her name is no longer looked for in file names", "lotte" in field().orEmpty().lowercase())
        awaitPhotos("both, in the forest", listOf(9, 7, 5, 3, 1))
        turnThePhone()
        waitFor("the chip again") { exists(CHIP) }
        awaitPhotos("the same photos", listOf(9, 7, 5, 3, 1))
        click(CHIP)
        waitFor("who that is") { exists("atlas-search-group-people") }
        click(person("Lotte Bakker", "atlas-search-group-person"))
        waitFor("one person's chip") { !exists(CHIP) && exists("atlas-search-person-chip") }
        awaitPhotos("only that one", listOf(9, 7))
    }

    @Test fun myFamilyIsTheirPhotosOnceAndARecentSearchAsksItAgain() {
        openWithPeople()
        aFamily()
        openSearch()
        waitFor("the associations in use") { exists("atlas-search-start-group") }
        search("my family")
        waitFor("the chip") { exists(CHIP) }
        assertEquals("Family (2)", text(CHIP))
        awaitPhotos("Nora and Daan", (17 downTo 11).toList())
        click("atlas-search-group-remove")
        waitFor("nothing asked, and it is remembered") { !exists(CHIP) && exists("atlas-search-recent") }
        // Somebody joins the family: the same search finds them too.
        give("Lotte Bakker", PersonGroups("Sister", setOf("Family")))
        click("atlas-search-recent")
        waitFor("the chip again") { exists(CHIP) && text(CHIP) == "Family (3)" }
        waitFor("with their photos", { "${shown()}" }) { shown().containsAll((17 downTo 11).toList()) && 10 in shown() }
    }

    @Test fun aWordThatMeansNobodyAnyMoreFindsNothingAndSaysWhy() {
        openWithPeople()
        aFamily()
        openSearch()
        search("my family")
        awaitPhotos("Nora and Daan", (17 downTo 11).toList())
        give("Nora", PersonGroups("Mother"))
        give("Daan", PersonGroups("Brother"))
        waitFor("why") { exists(hasText("Nobody has Family as a role or association any more")) }
        assertEquals(emptyList<Int>(), shown())
        assertTrue("the word stays, or everything would be found", exists(CHIP))
    }

    @Test fun thePicturesBarKnowsThemToo() {
        openWithPeople()
        aFamily()
        click("atlas-nav-photos")
        waitFor("Pictures") { shown().isNotEmpty() }
        click("atlas-nav-search")
        waitFor("the bar") { exists(BAR) }
        type(BAR, "family")
        waitFor("the family is offered") { exists("atlas-scoped-group-suggestion") }
        click("atlas-scoped-group-suggestion")
        awaitPhotos("Nora and Daan", (17 downTo 11).toList())
        assertEquals("", field(BAR))
    }

    @Test fun thePicturesBarReadsASentence() {
        openWithPeople()
        aFamily()
        click("atlas-nav-photos")
        waitFor("Pictures") { shown().isNotEmpty() }
        click("atlas-nav-search")
        waitFor("the bar") { exists(BAR) }
        type(BAR, "my mother on the beach")
        compose.onNodeWithTag(BAR).performImeAction()
        awaitPhotos("Nora on the beach", listOf(14, 12))
    }

    private companion object {
        const val FIELD = "atlas-search-field"
        const val BAR = "atlas-scoped-search-field"
        const val CHIP = "atlas-search-group-chip"
        const val OFFER = "atlas-search-group-suggestion"
        val TILE = Regex("atlas-(?:timeline|grid|ratio)-media-(\\d+)(?:-photo)?")
        val PICTURES = (1L..20L).map { n ->
            ChangingPicture(n, "${if (n % 2 == 0L) "beach" else "forest"}_$n.png", "Pictures/ATLAS-Years/",
                taken(2021, 5, n.toInt()))
        }
        fun faces(photo: Long): List<FakeFace> = listOfNotNull(
            FakeFace(0).takeIf { photo in 1..6 }, FakeFace(1).takeIf { photo in 6..10 },
            FakeFace(2).takeIf { photo in 11..14 }, FakeFace(3).takeIf { photo in 15..17 })
    }
}
