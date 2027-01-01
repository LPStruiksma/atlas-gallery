package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurestories.StoryChoice
import nl.atlas.gallery.featurestories.StoryKind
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
 * STORY-4 (#2555) in the real MainActivity, with the app's own People, host and file of choices: a person, a
 * day and a kind of story are left out, taken back and listed. Invented people; no model runs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class StoryChoicesInTheAppJvmTest : StoriesDriver(pictures(), { id -> facesOn(id) }) {
    private val kept get() = people.choicesFile().read().choices.all
    private fun rows(): List<String> = nodes(hasTestTag(ROW)).map { texts(it) }
    private fun texts(node: SemanticsNode): String = node.children.firstNotNullOf { child ->
        child.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }

    /** A long press on the story of [kind], as TalkBack does it too. */
    private fun press(kind: String) {
        waitFor("the story $kind") { foundTag("atlas-story-$kind") }
        val story = nodes(hasTestTag("atlas-story-$kind")).first()
        assertEquals("Leave out of Stories", story.config[SemanticsActions.OnLongClick].label)
        compose.runOnUiThread { story.config[SemanticsActions.OnLongClick].action!!() }
        waitFor("the sheet") { exists("atlas-story-choice-sheet") }
        settle()
    }
    private fun pick(label: String, sheet: String = "atlas-story-choice") {
        val row = nodes(hasTestTag("$sheet-row")).single { texts(it) == label }
        compose.runOnUiThread { row.config[SemanticsActions.OnClick].action!!() }
        settle()
    }

    @Test fun aPersonIsInNoStoryAndComesBack() {
        openPeople(NAMES)
        openStories()
        waitFor("the pair") { found("Mila and Daan") }
        waitFor("photos of today, with only her on them") { foundTag("atlas-story-on_this_day") }
        press("pair")
        assertEquals(listOf("Daan", "Mila", "Two people together").sorted(), rows().sorted())
        pick("Mila")
        waitFor("no story has a photo of her") {
            !foundTag("atlas-story-pair") && !foundTag("atlas-story-on_this_day") && !foundTag("atlas-story-person_years") && !found("Together")
        }
        waitFor("the others stay") { found("Noor’s first photos") }
        assertEquals(listOf(StoryChoice.Person(mila.value)), kept)
        assertTrue(exists(hasText("Left out of Stories: Mila")))
        click("atlas-story-choice-undo")
        waitFor("she is back") { found("Mila and Daan") && foundTag("atlas-story-on_this_day") }
        assertEquals(emptyList<StoryChoice>(), kept)

        press("pair")
        pick("Mila")
        waitFor("gone again") { !foundTag("atlas-story-pair") }
        turnThePhone()
        waitFor("the page") { found("Noor’s first photos") }
        assertFalse("nor after the page was made again", foundTag("atlas-story-on_this_day"))
        // Two groups of one person are joined: it is still her.
        val daan = people.review().names.entries.single { it.value == "Daan" }.key
        people.edit(PeopleReviewAction.MergePeople(mila, daan))
        assertEquals(listOf(StoryChoice.Person(daan.value)), kept)
        waitFor("the line of what is left out") { foundTag("atlas-stories-left-out") }
        click("atlas-stories-left-out")
        waitFor("the list") { exists("atlas-story-left-out-sheet") }
        settle()
        pick("Daan", "atlas-story-left-out")
        waitFor("the list closes when it is empty") { !exists("atlas-story-left-out-sheet") }
        assertEquals(emptyList<StoryChoice>(), kept)
        waitFor("back") { foundTag("atlas-story-on_this_day") }
    }

    @Test fun aDayFromAnOpenStoryAndAKindOfStory() {
        openPeople(NAMES)
        openStories()
        waitFor("the photos of today") { foundTag("atlas-story-on_this_day") }
        click("atlas-story-on_this_day")
        waitFor("the player") { exists("atlas-story-more") }
        click("atlas-story-more")
        waitFor("the sheet") { exists("atlas-story-choice-sheet") }
        settle()
        val day = rows().first()
        pick(day)
        waitFor("the page again") { !exists("atlas-story-player") }
        assertTrue(exists(hasText("Left out of Stories: $day")))
        val left = (kept.single() as StoryChoice.Day).date
        assertEquals(today.withYear(left.year), left)
        waitFor("the other years") { foundTag("atlas-story-on_this_day") }
        press("somebody_new")
        pick("Somebody’s first photos")
        waitFor("no such story") { !found("Noor’s first photos") }
        assertEquals(listOf(StoryChoice.Day(left), StoryChoice.Kind(StoryKind.SOMEBODY_NEW)), kept)
        waitFor("the line of what is left out") { foundTag("atlas-stories-left-out") }
        assertTrue(exists(hasText("Left out of Stories (2)")))
    }

    private companion object {
        const val ROW = "atlas-story-choice-row"
        val today: LocalDate = LocalDate.now()
        /** Mila, Daan, Sam, Lotte and Noor, by how many photos each of them is on. */
        val NAMES = mapOf(26 to "Mila", 18 to "Daan", 8 to "Sam", 6 to "Lotte", 5 to "Noor")

        fun at(id: Long, date: LocalDate) = ChangingPicture(id, "IMG_2555_$id.png", "Pictures/ATLAS-People/",
            date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + id * 1_000)

        /** 1 to 18: together, over the years. 19 to 26: only Mila, on this day in four years. 27 to 31: Noor, the last weeks. */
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
