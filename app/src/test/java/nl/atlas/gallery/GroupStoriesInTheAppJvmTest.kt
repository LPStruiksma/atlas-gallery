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
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeople.groups.PersonGroupsEdit
import nl.atlas.gallery.featurepeople.groups.PersonGroupsRead
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * STORY-5 (#2556) in the real MainActivity, with the app's own People, host and file of roles and
 * associations: the story of a group, and what becomes of it. Invented people; no model runs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class GroupStoriesInTheAppJvmTest : PersonYearsDriver(pictures(), { id -> facesOn(id) }) {

    @Test fun aGroupHasAStoryAsLongAsTheOwnerSaysItIsOne() {
        openPeople(NAMES)
        for (name in listOf("Mila", "Daan", "Sam")) write(name, PersonGroups(null, setOf(WORD)))
        openStories()
        waitFor("the story of the group") { found(WORD) }
        assertFalse("nobody has a family role", found("Family"))
        // An association less, while Stories is open: it is no group any more.
        write("Sam", PersonGroups())
        waitFor("it is gone") { !exists(hasText(WORD)) }
        assertFalse(found(WORD))
        write("Lotte", PersonGroups(null, setOf(WORD)))
        waitFor("three again") { found(WORD) }
        people.edit(PeopleReviewAction.SetPersonHidden(key("Lotte"), true))
        waitFor("nobody hidden has a story") { !exists(hasText(WORD)) }
        assertFalse(found(WORD))
        assertTrue("the word is in no log", ShadowLog.getLogs().none { WORD in it.msg.orEmpty() || WORD in it.throwable?.toString().orEmpty() })
    }

    @Test fun familyRolesAreOneFamily() {
        openPeople(NAMES)
        write("Mila", PersonGroups("Mother"))
        write("Daan", PersonGroups("Son"))
        write("Sam", PersonGroups("Partner"))
        openStories()
        waitFor("the others") { found("Mila and Daan") }
        assertFalse("two of them are no group", found("Family"))
        write("Lotte", PersonGroups("Daughter"))
        waitFor("the family") { found("Family") }
    }

    private fun key(name: String) = people.review().names.entries.single { it.value == name }.key

    /** What the sheet of a person's page saves. */
    private fun write(name: String, labels: PersonGroups) {
        val holder = people.host.personGroups.apply { load() }
        val before = (holder.state.value as PersonGroupsRead.Ready).groups.members[key(name).value] ?: PersonGroups()
        val said = holder.edit(key(name).value, before, labels, people.review().names.keys.mapTo(HashSet()) { it.value })
        check(said is PersonGroupsEdit.Saved) { said }
    }

    private fun openStories() {
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
        compose.runOnUiThread { vm.editNav { it.copy(tab = 1, storiesOpen = true, collectionsLandingOpen = false) } }
    }

    /** Further down on the page, and further on in a row, counts too: only what is near the screen is built. */
    private fun found(title: String): Boolean {
        for (at in 0..6) {
            if (runCatching { compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(at) }.isFailure) break
            settle()
            if (exists(hasText(title))) return true
            for (row in nodes(SemanticsMatcher("a row") { it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-stories-row-") })) {
                val list = row.children.firstOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null } ?: continue
                for (tile in 1..8) {
                    if (runCatching { compose.runOnUiThread { check(list.config[SemanticsActions.ScrollToIndex].action!!(tile)) } }.isFailure) break
                    settle()
                    if (exists(hasText(title))) return true
                }
            }
        }
        return false
    }

    private companion object {
        const val WORD = "Rowing club"
        val today: LocalDate = LocalDate.now()
        /** Mila, Daan, Lotte and Sam, by how many photos each of them is on. */
        val NAMES = mapOf(18 to "Mila", 14 to "Daan", 10 to "Lotte", 8 to "Sam")

        fun at(id: Long, date: LocalDate) = ChangingPicture(id, "IMG_2556_$id.png", "Pictures/ATLAS-People/",
            date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + id * 1_000)

        /** 1 to 8: Mila, Daan and Sam, on two days a year. 9 to 14: Mila, Daan and Lotte. 15 to 18: Mila and Lotte. */
        fun pictures(): List<ChangingPicture> = (1L..18L).map { at(it, today.minusYears((it - 1) / 2 % 4 + 1).minusDays(20 + it * 5)) }

        fun facesOn(id: Long): List<FakeFace> = when (id) {
            in 1L..8L -> listOf(0, 1, 2)
            in 9L..14L -> listOf(0, 1, 3)
            else -> listOf(0, 3)
        }.mapIndexed { at, who -> FakeFace(who, IndexedFaceBox(0.24f * at + 0.01f, 0.2f, 0.24f * at + 0.22f, 0.5f)) }
    }
}
