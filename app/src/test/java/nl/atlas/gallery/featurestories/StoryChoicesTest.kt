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
        assertEquals("nothing yet", StoryChoicesKept(), StoryChoicesFile(file).read())
        val kept = StoryChoicesKept(StoryChoices(all), StoryPeopleMove("undo 1", setOf("mila"), emptySet(), setOf("mila"), setOf("milla", "noor")),
            StoryPeopleMove(null, emptySet(), setOf("daan"), setOf("daan"), emptySet()))
        StoryChoicesFile(file).write(kept)
        assertEquals(kept, StoryChoicesFile(file).read())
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

    private fun StoryChoicesHolder.people() = (state.value as StoryChoicesRead.Ready).choices.people
    /** A change in People that is made. */
    private fun StoryChoicesHolder.review(before: Set<String>, after: Set<String>, source: String? = null, target: String? = null, undo: String? = null) {
        beforeReview(before, after, source, target, undo)
        settle(after)
    }

    @Test fun aChoiceFollowsAJoinedPersonAndItsUndo() {
        val holder = StoryChoicesHolder(null)
        holder.change { it + StoryChoice.Person("mila") }
        holder.review(setOf("mila", "milla"), setOf("milla"), "mila", "milla", "undo 1")
        assertEquals(setOf("milla"), holder.people())
        holder.change { it + StoryChoice.Day(day) + StoryChoice.Person("daan") }
        holder.beforeReviewUndo("undo 1", setOf("milla"), setOf("mila", "milla"))
        holder.settle(setOf("mila", "milla"))
        assertEquals("and what was chosen meanwhile stays", setOf("mila", "daan"), holder.people())
        // Joined the other way round: the one who stays was left out already.
        holder.review(setOf("mila", "milla"), setOf("mila"), "milla", "mila")
        assertEquals(setOf("mila", "daan"), holder.people())
        // Somebody whose name was taken away, and a new name under the same key.
        holder.review(setOf("mila", "daan"), setOf("mila"))
        assertEquals(setOf("mila"), holder.people())
        holder.review(setOf("mila"), setOf("mila", "daan"))
        assertEquals(setOf("mila"), holder.people())
    }

    @Test fun nobodyComesBackBecauseAtlasWasClosed() {
        val file = StoryChoicesFile(File(folder.root, "left-out.txt"))
        val both = setOf("mila", "milla")
        StoryChoicesHolder(file).run {
            change { it + StoryChoice.Person("mila") }
            beforeReview(both, setOf("milla"), "mila", "milla", "undo 1")
        }
        // The names were joined, and Atlas was closed before this followed.
        StoryChoicesHolder(file).run { settle(setOf("milla")); assertEquals(setOf("milla"), people()) }
        // And closed again before the Undo, and right after it.
        StoryChoicesHolder(file).run { load(); beforeReviewUndo("undo 1", setOf("milla"), both) }
        StoryChoicesHolder(file).run { settle(both); assertEquals(setOf("mila"), people()) }
        // A change that was not made after all changes nothing.
        StoryChoicesHolder(file).beforeReview(both, setOf("milla"), "mila", "milla", "undo 2")
        StoryChoicesHolder(file).run { settle(both); assertEquals(setOf("mila"), people()) }
        assertEquals(StoryChoicesKept(StoryChoices(listOf(StoryChoice.Person("mila")))), file.read())
    }

    @Test fun aFullDiskStopsNoChangeInPeopleAndIsWrittenLater() {
        val stories = File(folder.root, "stories")
        val said = ArrayList<Throwable>()
        val holder = StoryChoicesHolder(StoryChoicesFile(File(stories, "left-out.txt"))) { _, error -> said += error }
        holder.change { it + StoryChoice.Person("mila") }
        val away = File(folder.root, "away")
        assertTrue(stories.renameTo(away) && stories.createNewFile())
        holder.review(setOf("mila", "milla"), setOf("milla"), "mila", "milla")
        assertEquals("it follows in Atlas", setOf("milla"), holder.people())
        assertEquals("and both failures are told", 2, said.size)
        assertTrue(stories.delete() && away.renameTo(stories))
        holder.settle(setOf("milla"))
        assertEquals(setOf("milla"), StoryChoicesFile(File(stories, "left-out.txt")).read().choices.people)
    }
}
