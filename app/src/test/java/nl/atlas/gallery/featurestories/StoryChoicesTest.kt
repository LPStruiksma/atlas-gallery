package nl.atlas.gallery.featurestories

import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Invented people, days and groups. */
class StoryChoicesTest {
    @get:Rule val folder = TemporaryFolder()
    private val f = StoryFixture()
    private val day = LocalDate.of(2024, 6, 13)
    private val all = listOf(StoryChoice.Person("mila"), StoryChoice.Day(day), StoryChoice.Kind(StoryKind.BIRTHDAY),
        StoryChoice.Story("theme:dog", "Dogs\tand – cats"))
    private fun card(kind: StoryKind, key: String = "k") = StoryCard(key, "Title", "", kind, f.day(day, 2))

    @Test fun whatIsKeptIsReadBackAndADamagedFileIsAnError() {
        val file = File(folder.root, "stories/left-out.txt")
        assertEquals("nothing yet", StoryChoices(), StoryChoicesFile(file).read())
        StoryChoicesFile(file).write(StoryChoices(all))
        assertEquals(StoryChoices(all), StoryChoicesFile(file).read())
        assertEquals("no other file is left behind", listOf("left-out.txt"), file.parentFile!!.list()!!.toList())
        val lines = file.readLines()
        for (damaged in listOf(lines.dropLast(1), lines.drop(1), lines - lines[2], lines.map { it.replace("BIRTHDAY", "NONE") }, listOf(""))) {
            file.writeText(damaged.joinToString("\n", postfix = "\n"))
            assertThrows(Exception::class.java) { StoryChoicesFile(file).read() }
        }
    }

    @Test fun aFileThatCannotBeReadIsKeptAndNothingCanBeLeftOut() {
        val file = File(folder.root, "left-out.txt").apply { writeText("not this one") }
        val said = ArrayList<Throwable>()
        val holder = StoryChoicesHolder(StoryChoicesFile(file)) { _, error -> said += error }
        assertEquals(StoryChoicesRead.NotYet, holder.state.value)
        holder.load()
        assertTrue(holder.state.value is StoryChoicesRead.Unreadable)
        assertFalse(holder.change { it + all[0] })
        assertEquals("not this one", file.readText())
        assertTrue("the whole reason is told", said.isNotEmpty())
    }

    @Test fun whatFitsAStoryIsOffered() {
        fun offered(kind: StoryKind, vararg about: String, day: LocalDate? = null) = storyChoicesFor(card(kind, "group:1"), about.toSet(), day)
        assertEquals(listOf(StoryChoice.Person("daan"), StoryChoice.Person("mila"), StoryChoice.Kind(StoryKind.PAIR)),
            offered(StoryKind.PAIR, "mila", "daan"))
        assertEquals(listOf(StoryChoice.Day(day), StoryChoice.Kind(StoryKind.BIG_DAY)), offered(StoryKind.BIG_DAY, day = day))
        assertEquals("five names are a list, not a choice", listOf(StoryChoice.Kind(StoryKind.TOGETHER)),
            offered(StoryKind.TOGETHER, "a", "b", "c", "d", "e"))
        assertEquals("a group by its own word", listOf(StoryChoice.Story("group:1", "Title")), offered(StoryKind.GROUP, "a", "b", "c", "d", "e"))
        assertEquals("the owner's own story stays", emptyList<StoryChoice>(), offered(StoryKind.MANUAL, day = day))
        for (kind in StoryKind.entries - setOf(StoryKind.THEME, StoryKind.GROUP, StoryKind.MANUAL)) assertTrue("$kind", kind.choiceName != null)
        assertEquals("13\u00A0June 2024", StoryChoice.Day(day).label { null })
        assertNull("nobody who is not in People", StoryChoice.Person("mila").label { null })
    }

    @Test fun whatIsLeftOutIsNotAllowedAndComesBack() {
        val choices = StoryChoices(all)
        assertFalse(choices.allows(card(StoryKind.BIRTHDAY)))
        assertFalse(choices.allows(card(StoryKind.THEME, "theme:dog")))
        assertTrue(choices.allows(card(StoryKind.THEME, "theme:snow")))
        assertFalse(choices.allows(card(StoryKind.PAIR), setOf("daan", "mila")))
        assertTrue(choices.allows(card(StoryKind.PAIR), setOf("daan", "noor")))
        assertTrue("the owner's own story", choices.allows(card(StoryKind.MANUAL, "theme:dog"), setOf("mila")))
        assertEquals("under another title too", all.dropLast(1), (choices - StoryChoice.Story("theme:dog", "Dogs")).all)
        assertEquals("twice is once", all.drop(1) + all[0], (choices + all[0]).all)
    }

    @Test fun aChoiceFollowsAJoinedPersonAndItsUndo() {
        val holder = StoryChoicesHolder(null)
        fun people() = (holder.state.value as StoryChoicesRead.Ready).choices.people
        holder.change { it + StoryChoice.Person("mila") }
        holder.afterReview(setOf("mila", "milla"), setOf("milla"), "mila", "milla", "undo 1")
        assertEquals(setOf("milla"), people())
        holder.change { it + StoryChoice.Day(day) + StoryChoice.Person("daan") }
        holder.afterReviewUndo("undo 1")
        assertEquals("and what was chosen meanwhile stays", setOf("mila", "daan"), people())
        // Joined the other way round: the one who stays was left out already.
        holder.afterReview(setOf("mila", "milla"), setOf("mila"), "milla", "mila", null)
        assertEquals(setOf("mila", "daan"), people())
        // Somebody whose name was taken away, and a new name under the same key.
        holder.afterReview(setOf("mila", "daan"), setOf("mila"), null, null, null)
        assertEquals(setOf("mila"), people())
        holder.afterReview(setOf("mila"), setOf("mila", "daan"), null, null, null)
        assertEquals(setOf("mila"), people())
    }
}
